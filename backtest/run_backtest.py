"""跑所有方法 × 所有股票的回測，輸出 results/。

用法：python backtest/run_backtest.py
成本：買進手續費 0.1425%、賣出手續費 0.1425% + 證交稅 0.3%（來回約 0.585%），未計折扣與滑價。
價格：Yahoo 還原權息後的 OHLC（除權息不會被誤判成跌破、配息算進報酬）。
"""
import json, os, sys
from concurrent.futures import ProcessPoolExecutor
import numpy as np
import pandas as pd

HERE = os.path.dirname(os.path.abspath(__file__))
sys.path.insert(0, HERE)
from strategies import build
from universe import UNIVERSE

# BT_SET=all：全部上市櫃（data/prices_all.csv.gz、results_all/）；預設為台灣50新舊成分股
SET = os.environ.get("BT_SET", "tw50")
PRICES = "prices_all.csv.gz" if SET == "all" else "prices.csv.gz"
RESULTS = "results_all" if SET == "all" else "results"
if SET == "all":
    UNIVERSE = {k: v[0] for k, v in json.load(open(os.path.join(HERE, "all_stocks.json"), encoding="utf-8")).items()}

FEE, TAX = 0.001425, 0.003
START = os.environ.get("BT_START", "2016-01-01")  # 之前的資料只拿來暖機算指標
SPLIT = os.environ.get("BT_SPLIT", "2021-01-01")  # 前段／後段分開檢查，結果要兩段都穩定
SHRINK_K = 10             # 個股樣本少時，往全體平均收斂的強度


def load():
    d = pd.read_csv(os.path.join(HERE, "data", PRICES), dtype={"stock_id": str})
    f = d["adj_close"] / d["close"]
    for col in ("open", "high", "low"):
        d[col] = d[col] * f
    d["close"] = d["adj_close"]
    return d


def simulate(plan, dates, o, h, l, c, start_idx):
    n = len(c)
    trades = []
    eq = np.ones(n)
    cur = 1.0
    pos = None
    t = start_idx
    while t < n:
        if pos is None:
            eq[t] = cur
            if plan.entry[t] and t + 1 < n:
                j = t + 1
                px = o[j]
                st, tg = plan.stop[t], plan.target[t]
                limit_up = px >= c[t] * 1.095
                bad = (not np.isnan(st) and px <= st) or (not np.isnan(tg) and px >= tg)
                if not limit_up and not bad:
                    pos = dict(i=j, px=px, st=st, tg=tg, sig=t)
                    cur_before = cur
                    cur = cur / (1 + FEE)
                    prev = px
                    t = j
                    # 進場當天也要檢查停損停利
                    exit_px, why = _intraday(pos, o[j], h[j], l[j], first=True)
                    if exit_px is not None:
                        cur *= exit_px / prev * (1 - FEE - TAX)
                        trades.append(_trade(pos, dates, j, exit_px, why))
                        pos = None
                        eq[t] = cur
                        t += 1
                        continue
                    cur *= c[j] / prev
                    eq[t] = cur
                    t += 1
                    continue
            t += 1
            continue
        # 持有中，第 t 天
        j = t
        prev = c[j - 1]
        held = j - pos["i"]
        # 前一天收盤出現出場訊號或持有到期 → 今天開盤賣
        if plan.exit_sig[j - 1] or held >= plan.max_hold:
            cur *= o[j] / prev * (1 - FEE - TAX)
            trades.append(_trade(pos, dates, j, o[j], "訊號出場" if plan.exit_sig[j - 1] else "持有到期"))
            pos = None
            eq[j] = cur
            # 同一天不再進場，下一輪從 j 判斷新訊號
            if plan.entry[j] and j + 1 < n:
                t = j
                eq[j] = cur
                # 讓下一輪以 pos is None 分支處理 j 的訊號
                continue
            t += 1
            continue
        exit_px, why = _intraday(pos, o[j], h[j], l[j])
        if exit_px is not None:
            cur *= exit_px / prev * (1 - FEE - TAX)
            trades.append(_trade(pos, dates, j, exit_px, why))
            pos = None
        else:
            cur *= c[j] / prev
        eq[j] = cur
        t += 1
    if pos is not None:  # 期末未平倉，以最後收盤計
        trades.append(_trade(pos, dates, n - 1, c[n - 1], "期末未平倉"))
    return trades, eq[start_idx:]


def _intraday(pos, o, h, l, first=False):
    st, tg = pos["st"], pos["tg"]
    if not np.isnan(st) and l <= st:
        return (min(o, st) if not first else st), "停損"
    if not np.isnan(tg) and h >= tg:
        return (max(o, tg) if not first else tg), "停利"
    return None, None


def _trade(pos, dates, j, px, why):
    net = px * (1 - FEE - TAX) / (pos["px"] * (1 + FEE)) - 1
    return dict(entry_date=dates[pos["i"]], exit_date=dates[j], entry=pos["px"], exit=px,
                ret=net, days=j - pos["i"], why=why, signal_date=dates[pos["sig"]])


def stats(trades, eq, years):
    r = np.array([t["ret"] for t in trades]) if trades else np.array([])
    out = dict(n=len(r))
    if len(r):
        wins, losses = r[r > 0], r[r <= 0]
        out.update(win=float((r > 0).mean()), avg=float(r.mean()), med=float(np.median(r)),
                   avg_win=float(wins.mean()) if len(wins) else None,
                   avg_loss=float(losses.mean()) if len(losses) else None,
                   pf=float(wins.sum() / -losses.sum()) if len(losses) and losses.sum() < 0 else None,
                   days=float(np.mean([t["days"] for t in trades])),
                   stop_pct=float(np.mean([t["why"] == "停損" for t in trades])),
                   target_pct=float(np.mean([t["why"] == "停利" for t in trades])))
    peak = np.maximum.accumulate(eq)
    out["mdd"] = float((eq / peak - 1).min())
    out["total"] = float(eq[-1] - 1)
    out["cagr"] = float(eq[-1] ** (1 / years) - 1) if eq[-1] > 0 else -1.0
    return out


def _f(x):
    return None if np.isnan(x) else round(float(x), 2)


def clean(df):
    """修正資料斷點：台股有漲跌停（2015-06 前 7%、之後 10%），單日還原收盤變動超過限制 +1%
    幾乎都是減資、除權還原誤差或資料錯誤，不是真的漲跌。把斷點之前的價格整段乘上比例，讓斷點消失，
    避免被誤判成跳空、突破或停損。上市前 5 個交易日（無漲跌幅限制）直接捨棄。"""
    df = df.iloc[5:].reset_index(drop=True)
    c = df["close"].to_numpy(float)
    lim = np.where(df["date"].to_numpy() < "2015-06-01", 0.075, 0.105) + 0.01
    r = np.r_[0, c[1:] / c[:-1] - 1]
    bad = np.flatnonzero(np.abs(r) > lim)
    if len(bad):
        f = np.ones(len(c))
        for t in bad:
            f[:t] *= c[t] / c[t - 1]
        for col in ("open", "high", "low", "close"):
            df[col] = df[col].to_numpy(float) * f
    return df


def run_stock(args):
    code, df = args
    df = df.sort_values("date").reset_index(drop=True)
    df = clean(df)
    dates = df["date"].tolist()
    o, h, l, c, v = (df[k].to_numpy(float) for k in ("open", "high", "low", "close", "volume"))
    s0 = int(np.searchsorted(np.array(dates), START))
    if len(c) - s0 < 250:
        return code, None
    years = (len(c) - s0) / 245
    plans = build(o, h, l, c, v)
    res = {}
    for p in plans:
        trades, eq = simulate(p, dates, o, h, l, c, s0)
        st = stats(trades, eq, years)
        st["is"] = stats([t for t in trades if t["entry_date"] < SPLIT], np.ones(2), 1)
        st["oos"] = stats([t for t in trades if t["entry_date"] >= SPLIT], np.ones(2), 1)
        res[p.key] = dict(stats=st, trades=trades)
    # 買進持有
    bh = c[s0:] / c[s0]
    res["_bh"] = dict(stats=dict(total=float(bh[-1] - 1), cagr=float(bh[-1] ** (1 / years) - 1),
                                 mdd=float((bh / np.maximum.accumulate(bh) - 1).min())))
    # 隨便買：每天都買、持有 20 日的勝率（基準）
    rr = c[s0 + 21:] / o[s0 + 1:len(c) - 20] if len(c) - s0 > 30 else np.array([])
    rr = (o[s0 + 21:] * (1 - FEE - TAX)) / (o[s0 + 1:len(o) - 20] * (1 + FEE)) - 1
    res["_rand20"] = dict(stats=dict(n=len(rr), win=float((rr > 0).mean()), avg=float(rr.mean())))
    tv = (df["close"] * df["volume"]).iloc[-60:].mean()  # 近 60 日平均成交值（元）
    res["_last"] = dict(date=dates[-1], close=float(df["close"].iloc[-1]), turnover=float(tv), start=dates[s0],
                        signals={p.key: [dict(date=dates[i], close=float(c[i]), stop=_f(p.stop[i]), target=_f(p.target[i]))
                                         for i in np.flatnonzero(p.entry[-10:]) + len(c) - 10] for p in plans})
    return code, res


def main():
    d = load()
    meta = {p.key: dict(name=p.name, entry=p.entry_rule, exit=p.exit_rule, group=p.group)
            for p in build(*(np.random.rand(300) + 10 for _ in range(5)))}
    jobs = [(code, g) for code, g in d.groupby("stock_id") if code in UNIVERSE]
    out = {}
    with ProcessPoolExecutor(4) as ex:
        for code, res in ex.map(run_stock, jobs):
            if res:
                out[code] = res
                print(code, "ok", flush=True) if SET != "all" else None
    os.makedirs(os.path.join(HERE, RESULTS), exist_ok=True)
    pd.to_pickle(dict(meta=meta, res=out), os.path.join(HERE, RESULTS, "raw.pkl"))


if __name__ == "__main__":
    main()
