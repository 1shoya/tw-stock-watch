"""明日勝率：把每檔每天的日 K 線形轉成一組「訊號」（離散分類），給 nextday_build.py 統計與 nextday_today.py 每日推估共用。

全部只用當天（含）以前的資料。每個訊號都是一個類別，例如「站上月線與季線」「爆量（≥ 3 倍均量）」。
模型就是「過去出現同樣訊號時，隔天收盤漲／跌的比例」，再用多項式邏輯斯迴歸把多個訊號合在一起（樣本外驗證見 nextday_build.py）。
"""
import numpy as np
import pandas as pd

from indicators import sma, kd, rsi

# 每個訊號：(欄位, 顯示名稱, {類別代碼: 說明})。代碼 0 一律是「沒特別訊號」的基準類別
FEATURES = [
    ("ma", "均線位置", {0: "站上月線與季線", 1: "站上月線、仍在季線下", 2: "跌破月線、仍在季線上", 3: "跌破月線與季線"}),
    ("cross", "均線交叉", {0: "無交叉", 1: "5 日線上穿月線（黃金交叉）", 2: "5 日線下穿月線（死亡交叉）"}),
    ("hl", "55 日高低點", {0: "在區間內", 1: "收盤創 55 日新高", 2: "收盤創 55 日新低"}),
    ("vol", "成交量", {0: "量正常（0.6～1.5 倍均量）", 1: "量縮（< 0.6 倍均量）", 2: "量增（1.5～3 倍均量）", 3: "爆量（≥ 3 倍均量）"}),
    ("ret", "今日漲跌", {0: "小漲小跌（±3% 內）", 1: "漲停", 2: "大漲（+3% 以上未漲停）", 3: "大跌（-3% 以下未跌停）", 4: "跌停"}),
    ("candle", "收盤位置", {0: "收在當日中段", 1: "收在當日高點附近", 2: "收在當日低點附近（上影線長）"}),
    ("gap", "跳空", {0: "沒有跳空", 1: "開盤跳空上漲 > 2%", 2: "開盤跳空下跌 > 2%"}),
    ("streak", "連續漲跌", {0: "無連續", 1: "連漲 3 天以上", 2: "連跌 3 天以上"}),
    ("rsi", "RSI(14)", {0: "RSI 30～70", 1: "RSI > 70 過熱", 2: "RSI < 30 超賣"}),
    ("kd", "KD(9)", {0: "K 在 20～80", 1: "K > 80 高檔", 2: "K < 20 低檔"}),
    ("kdx", "KD 交叉", {0: "KD 無交叉", 1: "KD 黃金交叉", 2: "KD 死亡交叉"}),
    ("bias", "月線乖離", {0: "乖離 ±10% 內", 1: "正乖離 > 10%", 2: "負乖離 < -10%"}),
    ("mkt", "大盤今日", {0: "大盤 ±1% 內", 1: "大盤漲 > 1%", 2: "大盤跌 > 1%"}),
    ("mktma", "大盤趨勢", {0: "大盤站上月線", 1: "大盤跌破月線"}),
    ("px", "股價區間", {0: "50～200 元", 1: "10 元以下", 2: "10～50 元", 3: "200 元以上"}),
]
FEATURE_KEYS = [f[0] for f in FEATURES]
LABEL = {k: (name, levels) for k, name, levels in FEATURES}
# 「相同線形」對照：只用這 5 個最直觀的訊號找過去完全相同的組合
CORE = ["ma", "hl", "vol", "ret", "rsi"]
FLAT_EPS = 0.0005  # 收盤變動小於 0.05% 視為平盤


def market_frame(idx_df):
    """大盤（加權指數）每日：漲跌與是否站上月線。idx_df 欄位 date, close"""
    d = idx_df.sort_values("date").reset_index(drop=True)
    c = d["close"].to_numpy(float)
    r = np.r_[np.nan, c[1:] / c[:-1] - 1]
    m20 = sma(c, 20)
    mkt = np.where(r > 0.01, 1, np.where(r < -0.01, 2, 0))
    mktma = np.where(c >= m20, 0, 1)
    return pd.DataFrame({"date": d["date"], "mkt": mkt, "mktma": mktma})


def stock_features(df):
    """df：單一股票、已清理（還原權息、斷點修正）、依日期排序。欄位 date, open, high, low, close, volume, raw_close
    回傳每天的訊號與隔天結果（最後一天沒有隔天，結果為 NaN）。"""
    o, h, l, c, v = (df[k].to_numpy(float) for k in ("open", "high", "low", "close", "volume"))
    raw = df["raw_close"].to_numpy(float) if "raw_close" in df else c
    dates = df["date"].to_numpy()
    n = len(c)
    prev = np.r_[np.nan, c[:-1]]
    r = c / prev - 1
    m5, m20, m60 = sma(c, 5), sma(c, 20), sma(c, 60)

    ma = np.where(c >= m20, np.where(c >= m60, 0, 1), np.where(c >= m60, 2, 3))
    d5 = m5 - m20
    d5p = np.r_[np.nan, d5[:-1]]
    cross = np.where((d5 > 0) & (d5p <= 0), 1, np.where((d5 < 0) & (d5p >= 0), 2, 0))

    s = pd.Series(c)
    hi55 = s.shift(1).rolling(55).max().to_numpy()
    lo55 = s.shift(1).rolling(55).min().to_numpy()
    hl = np.where(c > hi55, 1, np.where(c < lo55, 2, 0))

    va = pd.Series(v).shift(1).rolling(20).mean().to_numpy()
    vr = v / np.where(va > 0, va, np.nan)
    vol = np.where(vr < 0.6, 1, np.where(vr >= 3, 3, np.where(vr >= 1.5, 2, 0)))

    lim = np.where(dates < "2015-06-01", 0.07, 0.10)
    ret = np.where(r >= lim - 0.006, 1, np.where(r <= -lim + 0.006, 4, np.where(r >= 0.03, 2, np.where(r <= -0.03, 3, 0))))

    rng = h - l
    pos = np.where(rng > 0, (c - l) / np.where(rng > 0, rng, 1), 0.5)
    candle = np.where(pos >= 0.75, 1, np.where(pos <= 0.25, 2, 0))
    candle = np.where(rng > 0, candle, 0)

    g = o / prev - 1
    gap = np.where(g > 0.02, 1, np.where(g < -0.02, 2, 0))

    up = (r > FLAT_EPS).astype(int); dn = (r < -FLAT_EPS).astype(int)
    upc = pd.Series(up).groupby((up == 0).cumsum()).cumsum().to_numpy()
    dnc = pd.Series(dn).groupby((dn == 0).cumsum()).cumsum().to_numpy()
    streak = np.where(upc >= 3, 1, np.where(dnc >= 3, 2, 0))

    rs = rsi(c, 14)
    rsi_ = np.where(rs > 70, 1, np.where(rs < 30, 2, 0))
    k, d = kd(h, l, c, 9)
    kd_ = np.where(k > 80, 1, np.where(k < 20, 2, 0))
    kdd = k - d; kddp = np.r_[np.nan, kdd[:-1]]
    kdx = np.where((kdd > 0) & (kddp <= 0), 1, np.where((kdd < 0) & (kddp >= 0), 2, 0))

    b = c / m20 - 1
    bias = np.where(b > 0.10, 1, np.where(b < -0.10, 2, 0))
    px = np.where(raw < 10, 1, np.where(raw < 50, 2, np.where(raw >= 200, 3, 0)))

    # 隔天結果
    c1 = np.r_[c[1:], np.nan]; o1 = np.r_[o[1:], np.nan]
    r1 = c1 / c - 1
    y = np.where(np.isnan(r1), -1, np.where(r1 > FLAT_EPS, 0, np.where(r1 < -FLAT_EPS, 2, 1)))  # 0 漲 1 平 2 跌
    oc1 = c1 / o1 - 1  # 隔天開盤到收盤
    gap1 = o1 / c - 1

    tv = pd.Series(raw * v).rolling(20).mean().to_numpy()  # 近 20 日平均成交值（元）

    out = pd.DataFrame(dict(date=dates, ma=ma, cross=cross, hl=hl, vol=vol, ret=ret, candle=candle, gap=gap, streak=streak,
                            rsi=rsi_, kd=kd_, kdx=kdx, bias=bias, px=px, y=y, r1=r1, oc1=oc1, gap1=gap1, r0=r, close=raw, tv=tv))
    valid = ~np.isnan(m60) & ~np.isnan(hi55) & ~np.isnan(va) & ~np.isnan(rs) & ~np.isnan(k) & ~np.isnan(prev) & (va > 0)
    return out[valid].reset_index(drop=True)
