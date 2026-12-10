"""各種型態與技術分析方法的「完整交易規則」。

每個方法回傳一個 Plan：
  entry[t]   第 t 天收盤後確認訊號 → 第 t+1 天開盤買進
  stop[t]    該筆交易的停損價（盤中最低價碰到就出場；開盤跳空跌破則以開盤價出場）
  target[t]  該筆交易的停利價（盤中最高價碰到就出場；開盤跳空越過則以開盤價出場），NaN 表示不設
  exit_sig[t] 第 t 天收盤出現出場訊號 → 第 t+1 天開盤賣出
  max_hold   最多持有幾個交易日，到期隔天開盤賣出
所有判斷只用到第 t 天（含）以前的資料。
W 底、杯柄、三角收斂直接移植自 App 的 Patterns.kt（O'Neil／Bulkowski 參數）。
"""
from dataclasses import dataclass, field
import numpy as np
from indicators import sma, ema, kd, macd, rsi, boll, swings

NAN = np.nan


@dataclass
class Plan:
    key: str
    name: str
    entry_rule: str
    exit_rule: str
    entry: np.ndarray
    stop: np.ndarray
    target: np.ndarray
    exit_sig: np.ndarray
    max_hold: int
    group: str = "型態"
    pivot: np.ndarray = None  # 關鍵價（頸線／右杯緣／壓力線），型態驗證用（pattern_check.py）


def _blank(n):
    return np.zeros(n, bool), np.full(n, NAN), np.full(n, NAN), np.zeros(n, bool)


# ---------------- 型態（移植 App） ----------------

def double_bottom(o, h, l, c, v, sw):
    n = len(c)
    entry, stop, target, ex = _blank(n)
    piv = np.full(n, NAN)
    sl_idx = np.flatnonzero(sw["sl5"])
    for t in range(60, n):
        # 第 t 天能確認的擺動低點：i <= t-5，且在近 130 根內
        lo_i = np.searchsorted(sl_idx, max(5, t + 1 - 130))
        hi_i = np.searchsorted(sl_idx, t - 5, side="right")
        pts = sl_idx[lo_i:hi_i]
        found = None
        for b in pts[::-1][:3]:
            for a in pts[pts < b][::-1]:
                gap = b - a
                if gap < 10:
                    continue
                if gap > 60:
                    break
                pa, pb = l[a], l[b]
                if abs(pa - pb) / min(pa, pb) > 0.04:
                    continue
                ext = min(pa, pb)
                if l[a:b + 1].min() < ext * 0.995:
                    continue
                neck = h[a:b + 1].max()
                height = neck - ext
                if height / ext < 0.10:
                    continue
                if b + 1 <= t and l[b + 1:t + 1].min() < ext * 0.97:
                    continue
                after = np.flatnonzero(c[b + 1:t + 1] > neck)
                if len(after) and b + 1 + after[0] == t:
                    found = (neck, ext, height)
                    break
            if found:
                break
        if found:
            neck, ext, height = found
            piv[t] = neck
            entry[t] = True
            stop[t] = ext * 0.99
            target[t] = neck + height
    return Plan("wbottom", "W底突破頸線",
                "兩個底相距 10～60 日、高低差 4% 內、中間反彈 ≥10%，收盤站上頸線（兩底間最高價）當天確認，隔天開盤買",
                "停損：跌破較低的那個底再 1%；停利：頸線＋型態高度（等幅目標）；最長持有 60 日",
                entry, stop, target, ex, 60, pivot=piv)


def cup_handle(o, h, l, c, v, sw):
    n = len(c)
    entry, stop, target, ex = _blank(n)
    piv = np.full(n, NAN)
    sh_idx = np.flatnonzero(sw["sh5"])
    for t in range(60, n):
        nn = t + 1
        lo_i = np.searchsorted(sh_idx, max(5, nn - 200))
        hi_i = np.searchsorted(sh_idx, min(t - 5, nn - 25), side="right")
        for i in sh_idx[lo_i:hi_i][::-1]:
            hi = h[i]
            if i + 1 > t - 1:
                continue
            b = i + 1 + int(np.argmin(l[i + 1:t]))
            lb = l[b]
            depth = (hi - lb) / hi
            if not (0.12 <= depth <= 0.50) or b - i < 7:
                continue
            if i == 0 or hi < l[max(0, i - 120):i].min() * 1.30:
                continue
            if b + 1 > t - 1:
                continue
            r = b + 1 + int(np.argmax(h[b + 1:t]))
            hr = h[r]
            if hr < hi * 0.92 or hr > hi * 1.10 or r - b < 7:
                continue
            if not (30 <= r - i <= 130):
                continue
            hlen = t - r
            if not (5 <= hlen <= 25):
                continue
            hl = l[r + 1:t + 1].min()
            drop = (hr - hl) / hr
            if not (0.02 <= drop <= 0.12) or hr - hl > (hr - lb) / 3 or hl < lb + (hr - lb) * 0.5:
                continue
            # App 回傳第一個符合的杯子；這裡只取「今天第一次收盤突破右杯緣」
            if c[t] > hr and c[t - 1] <= hr:
                entry[t] = True
                piv[t] = hr
                stop[t] = hl * 0.99
                target[t] = hr + (hr - lb)
            break
    return Plan("cup", "杯柄突破",
                "O'Neil 杯柄：杯深 12～50%、杯長 30～130 日、柄部 5～25 日回檔 2～12%，收盤第一次站上右杯緣當天確認，隔天開盤買",
                "停損：跌破柄部最低點再 1%；停利：突破價＋杯深（等幅目標）；最長持有 60 日",
                entry, stop, target, ex, 60, pivot=piv)


def _fit(xs, ys):
    xs = np.asarray(xs, float); ys = np.asarray(ys, float)
    mx, my = xs.mean(), ys.mean()
    den = ((xs - mx) ** 2).sum()
    s = 0.0 if den == 0 else ((xs - mx) * (ys - my)).sum() / den
    return s, my - s * mx


def triangle(o, h, l, c, v, sw):
    n = len(c)
    entry, stop, target, ex = _blank(n)
    piv = np.full(n, NAN)
    sh_idx = np.flatnonzero(sw["sh3"]); sl_idx = np.flatnonzero(sw["sl3"])
    for t in range(70, n):
        nn = t + 1
        for w in (60, 45):
            s = nn - w
            hs = sh_idx[(sh_idx >= max(3, s)) & (sh_idx <= t - 3)]
            ls = sl_idx[(sl_idx >= max(3, s)) & (sl_idx <= t - 3)]
            if len(hs) < 2 or len(ls) < 2:
                continue
            su, bu = _fit(hs, h[hs]); sl_, bl = _fit(ls, l[ls])
            m = c[s:nn].mean()
            tu = int((np.abs(h[hs] - (su * hs + bu)) <= m * 0.015).sum())
            tl = int((np.abs(l[ls] - (sl_ * ls + bl)) <= m * 0.015).sum())
            if max(tu, tl) < 3 or min(tu, tl) < 2:
                continue
            u0, u1 = su * s + bu, su * t + bu
            l0, l1 = sl_ * s + bl, sl_ * t + bl
            if u1 <= l1 or u0 <= l0 or u1 - l1 > (u0 - l0) * 0.65:
                continue
            ii = np.arange(s, nn - 5)
            inside = ((c[ii] <= (su * ii + bu) * 1.02) & (c[ii] >= (sl_ * ii + bl) * 0.98)).sum()
            if inside < (w - 5) * 0.85:
                continue
            pu, pl = su / m * 100, sl_ / m * 100
            flat = 0.06
            if abs(pu) <= flat and pl > flat:
                typ = "asc"
            elif abs(pl) <= flat and pu < -flat:
                typ = "desc"
            elif pu < -flat and pl > flat:
                typ = "sym"
            else:
                continue
            hgt = h[hs].max() - l[ls].min()
            if c[t] > u1 and c[t - 1] <= su * (t - 1) + bu:
                entry[t] = True
                piv[t] = u1
                stop[t] = l1 * 0.99
                target[t] = u1 + hgt
            break
    return Plan("triangle", "三角收斂向上突破",
                "近 45～60 日上升／對稱／下降三角（App 型態雷達定義），收盤第一次站上壓力線當天確認，隔天開盤買",
                "停損：跌破支撐線再 1%；停利：突破點＋型態高度；最長持有 60 日",
                entry, stop, target, ex, 60, pivot=piv)


def fibonacci(o, h, l, c, v, sw):
    """斐波那契回撤：一段 ≥20% 的上漲後，回檔到 0.5～0.618，出現止跌紅K（收盤高於前一日最高）"""
    n = len(c)
    entry, stop, target, ex = _blank(n)
    sh_idx = np.flatnonzero(sw["sh5"])
    used = set()
    for t in range(130, n):
        cand = sh_idx[(sh_idx <= t - 5) & (sh_idx >= t - 60)]
        if not len(cand):
            continue
        H = cand[-1]
        if H in used:
            continue
        hi = h[H]
        L = max(0, H - 120) + int(np.argmin(l[max(0, H - 120):H]))
        lo = l[L]
        if hi < lo * 1.20 or H - L < 10:
            continue
        rng = hi - lo
        if h[H + 1:t + 1].max() > hi:
            continue  # 已經創新高，不是回檔
        low_since = l[H + 1:t + 1].min()
        lvl50, lvl618, lvl786 = hi - 0.5 * rng, hi - 0.618 * rng, hi - 0.786 * rng
        if low_since < lvl786:
            used.add(H)  # 跌破 0.786，型態失效
            continue
        touched = l[max(H + 1, t - 3):t + 1].min() <= lvl50
        reversal = c[t] > o[t] and c[t] > h[t - 1]
        if touched and reversal and low_since <= lvl50:
            entry[t] = True
            stop[t] = lvl786 * 0.99
            target[t] = hi
            used.add(H)
    return Plan("fib", "斐波那契 0.5～0.618 回撤買進",
                "前一段漲幅 ≥20%（擺動低點→擺動高點），回檔到 0.5～0.618 區間且未破 0.786，近 3 日內碰到 0.5 以下並收出「收盤高於前一日最高」的紅K，隔天開盤買",
                "停損：跌破 0.786 回撤位再 1%；停利：回到前波高點（0 回撤位）；最長持有 40 日",
                entry, stop, target, ex, 40)


# ---------------- 均線、指標 ----------------

def ma_cross(o, h, l, c, v, sw, fast=5, slow=20):
    n = len(c)
    entry, stop, target, ex = _blank(n)
    f, s = sma(c, fast), sma(c, slow)
    up = (f > s) & (np.roll(f, 1) <= np.roll(s, 1)); up[:slow + 1] = False
    dn = (f < s) & (np.roll(f, 1) >= np.roll(s, 1)); dn[:slow + 1] = False
    entry[:] = up & (s > np.roll(s, 1))  # 慢線要上彎，過濾盤整假交叉
    stop[entry] = c[entry] * 0.92
    ex[:] = dn
    return Plan(f"ma{fast}_{slow}", f"均線 {fast}/{slow} 黃金交叉",
                f"{fast} 日均線由下往上穿過 {slow} 日均線、且 {slow} 日均線上彎，隔天開盤買",
                f"出場：{fast} 日均線跌破 {slow} 日均線（死亡交叉）隔天開盤賣；停損：訊號日收盤 -8%；最長 120 日",
                entry, stop, target, ex, 120, "均線")


def ma20_break(o, h, l, c, v, sw):
    n = len(c)
    entry, stop, target, ex = _blank(n)
    m = sma(c, 20); m60 = sma(c, 60)
    entry[:] = (c > m) & (np.roll(c, 1) <= np.roll(m, 1)) & (c > m60)
    entry[:61] = False
    stop[entry] = c[entry] * 0.92
    ex[:] = c < m
    return Plan("ma20", "站上月線（且在季線上）",
                "收盤由下往上站上 20 日均線，且收盤在 60 日均線之上，隔天開盤買",
                "出場：收盤跌破 20 日均線隔天開盤賣；停損：-8%；最長 120 日",
                entry, stop, target, ex, 120, "均線")


def kd_cross(o, h, l, c, v, sw):
    n = len(c)
    entry, stop, target, ex = _blank(n)
    k, d = kd(h, l, c)
    pk, pd_ = np.roll(k, 1), np.roll(d, 1)
    entry[:] = (pk <= pd_) & (k > d) & (k < 30)
    ex[:] = (pk >= pd_) & (k < d) & (k > 70)
    entry[:10] = ex[:10] = False
    stop[entry] = c[entry] * 0.92
    return Plan("kd", "KD 低檔黃金交叉",
                "K 值在 30 以下由下往上穿過 D 值，隔天開盤買",
                "出場：K 在 70 以上往下穿過 D 隔天開盤賣；停損：-8%；最長 40 日",
                entry, stop, target, ex, 40, "指標")


def macd_cross(o, h, l, c, v, sw):
    n = len(c)
    entry, stop, target, ex = _blank(n)
    dif, dea = macd(c)
    pdif, pdea = np.roll(dif, 1), np.roll(dea, 1)
    entry[:] = (pdif <= pdea) & (dif > dea)
    ex[:] = (pdif >= pdea) & (dif < dea)
    entry[:35] = ex[:35] = False
    stop[entry] = c[entry] * 0.92
    return Plan("macd", "MACD 黃金交叉",
                "DIF 由下往上穿過 MACD 訊號線（12,26,9），隔天開盤買",
                "出場：DIF 跌破訊號線隔天開盤賣；停損：-8%；最長 60 日",
                entry, stop, target, ex, 60, "指標")


def rsi_rebound(o, h, l, c, v, sw):
    n = len(c)
    entry, stop, target, ex = _blank(n)
    r = rsi(c)
    entry[:] = (np.roll(r, 1) < 30) & (r >= 30)
    ex[:] = r > 70
    entry[:20] = ex[:20] = False
    stop[entry] = c[entry] * 0.92
    return Plan("rsi", "RSI 超賣回升",
                "RSI(14) 從 30 以下回升到 30 以上，隔天開盤買",
                "出場：RSI(14) 高於 70 隔天開盤賣；停損：-8%；最長 40 日",
                entry, stop, target, ex, 40, "指標")


def boll_rebound(o, h, l, c, v, sw):
    n = len(c)
    entry, stop, target, ex = _blank(n)
    lo, mid, up = boll(c)
    entry[:] = (np.roll(c, 1) < np.roll(lo, 1)) & (c > lo) & (c > o)
    entry[:21] = False
    for t in np.flatnonzero(entry):
        stop[t] = l[t - 2:t + 1].min() * 0.99
        target[t] = mid[t]
    return Plan("boll_low", "布林下軌反彈",
                "前一天收盤跌破布林下軌（20 日，2 倍標準差），今天收紅K 站回下軌之上，隔天開盤買",
                "停損：近 3 日最低點再 1%；停利：碰到訊號日的布林中軌（20 日均線）；最長 20 日",
                entry, stop, target, ex, 20, "指標")


def boll_breakout(o, h, l, c, v, sw):
    n = len(c)
    entry, stop, target, ex = _blank(n)
    lo, mid, up = boll(c)
    width = (up - lo) / mid
    import pandas as pd
    # 只拿過去 250 日的寬度算分位數，避免偷看未來
    q30 = pd.Series(width).shift(1).rolling(250, min_periods=120).quantile(0.3).to_numpy()
    prev_narrow = np.roll(width < q30, 1)
    entry[:] = (c > up) & prev_narrow
    entry[:121] = False
    stop[entry] = c[entry] * 0.92
    ex[:] = c < mid
    return Plan("boll_up", "布林壓縮後突破上軌",
                "前一天布林通道寬度落在過去 250 日最窄的 30%（壓縮），今天，收盤突破上軌，隔天開盤買",
                "出場：收盤跌破中軌（20 日均線）隔天開盤賣；停損：-8%；最長 60 日",
                entry, stop, target, ex, 60, "指標")


# ---------------- 突破 ----------------

def vol_breakout(o, h, l, c, v, sw):
    """App 的 isBreakout：收盤站上前 40 日最高，量 ≥ 前 50 日均量 1.5 倍"""
    n = len(c)
    entry, stop, target, ex = _blank(n)
    import pandas as pd
    ph = pd.Series(h).shift(1).rolling(40).max().to_numpy()
    av = pd.Series(v).shift(1).rolling(50).mean().to_numpy()
    entry[:] = (c > ph) & (v >= av * 1.5)
    entry[:51] = False
    stop[entry] = c[entry] * 0.92
    m = sma(c, 20)
    ex[:] = c < m
    return Plan("vol_bo", "帶量突破 40 日高",
                "收盤站上前 40 日最高價，且成交量 ≥ 前 50 日均量 1.5 倍（App 型態雷達的帶量突破），隔天開盤買",
                "出場：收盤跌破 20 日均線隔天開盤賣；停損：-8%；最長 120 日",
                entry, stop, target, ex, 120, "突破")


def donchian(o, h, l, c, v, sw):
    n = len(c)
    entry, stop, target, ex = _blank(n)
    import pandas as pd
    ph = pd.Series(h).shift(1).rolling(55).max().to_numpy()
    pl = pd.Series(l).shift(1).rolling(20).min().to_numpy()
    entry[:] = c > ph
    entry[:56] = False
    stop[entry] = c[entry] * 0.90
    ex[:] = c < pl
    return Plan("donchian", "創 55 日新高（海龜）",
                "收盤創 55 日新高，隔天開盤買",
                "出場：收盤跌破 20 日新低隔天開盤賣；停損：-10%；最長 250 日",
                entry, stop, target, ex, 250, "突破")


def gap_up(o, h, l, c, v, sw):
    n = len(c)
    entry, stop, target, ex = _blank(n)
    import pandas as pd
    av = pd.Series(v).shift(1).rolling(20).mean().to_numpy()
    ph = np.roll(h, 1)
    entry[:] = (l > ph * 1.01) & (v > av * 1.5) & (c > o)
    entry[:21] = False
    stop[entry] = ph[entry] * 0.99  # 回補缺口就停損
    m = sma(c, 10)
    ex[:] = c < m
    return Plan("gap", "帶量向上跳空缺口",
                "今天最低價高於昨天最高價 1% 以上（跳空缺口）、收紅K、量 ≥ 20 日均量 1.5 倍，隔天開盤買",
                "停損：回補缺口（跌破昨天最高價再 1%）；出場：收盤跌破 10 日均線；最長 60 日",
                entry, stop, target, ex, 60, "突破")


# ---------------- K 線型態 ----------------

def _downtrend(c):
    m = sma(c, 20)
    return (c < m) & (c < np.roll(c, 5))


def engulfing(o, h, l, c, v, sw):
    n = len(c)
    entry, stop, target, ex = _blank(n)
    po, pc = np.roll(o, 1), np.roll(c, 1)
    dt = np.roll(_downtrend(c), 1)
    entry[:] = (pc < po) & (c > o) & (o <= pc) & (c >= po) & ((c - o) >= (po - pc) * 1.0) & dt & ((c - o) / o >= 0.015)
    entry[:22] = False
    for t in np.flatnonzero(entry):
        stop[t] = min(l[t], l[t - 1]) * 0.99
        target[t] = c[t] + 2 * (c[t] - stop[t])
    return Plan("engulf", "長紅吞噬（多頭吞噬）",
                "下跌趨勢中（收盤在 20 日均線下且低於 5 日前），前一天收黑、今天紅K 實體完全包住前一天實體、漲幅 ≥1.5%，隔天開盤買",
                "停損：兩根 K 棒最低點再 1%；停利：風險的 2 倍（2R）；最長 20 日",
                entry, stop, target, ex, 20, "K線")


def morning_star(o, h, l, c, v, sw):
    n = len(c)
    entry, stop, target, ex = _blank(n)
    dt = _downtrend(c)
    for t in range(25, n):
        a, b = t - 2, t - 1
        body1 = o[a] - c[a]
        if not (body1 > 0 and body1 / o[a] >= 0.02 and dt[a]):
            continue
        body2 = abs(c[b] - o[b])
        if body2 > body1 * 0.3 or max(o[b], c[b]) > c[a] + body1 * 0.1:
            continue
        if not (c[t] > o[t] and c[t] >= (o[a] + c[a]) / 2):
            continue
        entry[t] = True
        stop[t] = l[a:t + 1].min() * 0.99
        target[t] = c[t] + 2 * (c[t] - stop[t])
    return Plan("mstar", "晨星",
                "下跌中出現：長黑K（跌 ≥2%）→ 小實體星線（實體 ≤ 長黑 30%、位置偏低）→ 紅K 收過長黑實體一半，隔天開盤買",
                "停損：三根 K 棒最低點再 1%；停利：2R；最長 20 日",
                entry, stop, target, ex, 20, "K線")


def hammer(o, h, l, c, v, sw):
    n = len(c)
    entry, stop, target, ex = _blank(n)
    import pandas as pd
    body = np.abs(c - o); lower = np.minimum(o, c) - l; upper = h - np.maximum(o, c)
    low20 = pd.Series(l).rolling(20).min().to_numpy()
    entry[:] = (lower >= 2 * body) & (upper <= body * 0.5 + 1e-9) & (body > 0) & (l <= low20) & ((h - l) / c >= 0.02)
    entry[:21] = False
    stop[entry] = l[entry] * 0.99
    target[entry] = c[entry] + 2 * (c[entry] - stop[entry])
    return Plan("hammer", "錘子線（20 日低點）",
                "創 20 日新低當天收出下影線 ≥ 實體 2 倍、上影線很短的錘子線，隔天開盤買",
                "停損：錘子線最低點再 1%；停利：2R；最長 20 日",
                entry, stop, target, ex, 20, "K線")


def three_soldiers(o, h, l, c, v, sw):
    n = len(c)
    entry, stop, target, ex = _blank(n)
    m60 = sma(c, 60)
    for t in range(62, n):
        ok = all(c[i] > o[i] and (c[i] - o[i]) / o[i] >= 0.01 and c[i] > c[i - 1] and o[i] >= o[i - 1] for i in (t - 2, t - 1, t))
        if ok and c[t - 3] < m60[t - 3] * 1.05:
            entry[t] = True
            stop[t] = l[t - 2] * 0.99
            target[t] = c[t] + 2 * (c[t] - stop[t])
    return Plan("soldiers", "紅三兵",
                "連續 3 根紅K、每根漲 ≥1%、收盤一根比一根高，且起漲前不在季線上方太遠，隔天開盤買",
                "停損：第一根紅K 最低點再 1%；停利：2R；最長 20 日",
                entry, stop, target, ex, 20, "K線")


ALL = [double_bottom, cup_handle, triangle, fibonacci, ma_cross,
       lambda *a: ma_cross(*a, fast=20, slow=60), ma20_break, kd_cross, macd_cross, rsi_rebound,
       boll_rebound, boll_breakout, vol_breakout, donchian, gap_up, engulfing, morning_star, hammer, three_soldiers]


def build(o, h, l, c, v):
    sw = {}
    sw["sh5"], sw["sl5"] = swings(h, l, 5)
    sw["sh3"], sw["sl3"] = swings(h, l, 3)
    return [f(o, h, l, c, v, sw) for f in ALL]
