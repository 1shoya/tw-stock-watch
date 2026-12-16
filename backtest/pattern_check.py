"""型態雷達驗證：關鍵價、目標價、停損、停利、有效期是否站得住。

對 App 型態雷達的 W底、杯柄、三角收斂（做多）與 M頭（做空，僅統計）在每次「收盤第一次突破關鍵價」時：
  1. 目標價達成率、達成所需交易日（決定型態的有效期）
  2. 停損／停利／最長持有的組合，2007～2016 挑規則、2017 起樣本外驗證（勝率＋平均每筆報酬）
  3. 目標已達成後才進場（App 舊版還顯示「向上突破」的那段）的後續表現
用法：BT_SET=all python backtest/pattern_check.py  → results_patterns/summary.md、rows.pkl
成本同 run_backtest.py；訊號收盤確認、隔天開盤進場；同一天碰停損與停利算停損。
"""
import json, os, sys
from concurrent.futures import ProcessPoolExecutor
import numpy as np
import pandas as pd

HERE = os.path.dirname(os.path.abspath(__file__))
sys.path.insert(0, HERE)
from strategies import double_bottom, cup_handle, triangle
from indicators import swings
from run_backtest import load, clean, FEE, TAX

START = "2007-01-01"
SPLIT = "2017-01-01"
LOOK = 250
TP = [0.3, 0.5, 0.72, 1.0, None]      # 停利：關鍵價＋型態高度 × f；None＝不設停利
SL = ["pattern", "pivot3", "pct8", "pct15"]  # 停損：型態停損／關鍵價 -3%／進場 -8%／進場 -15%
HOLD = [10, 20, 40, 60, 120]
VARIANTS = [(f, s, hd) for f in TP for s in SL for hd in HOLD]


def mirror_signals(o, h, l, c, v):
    """M頭：把價格取倒數後套用 W 底判斷（頭變成底），再換回原價格"""
    io, ih, il, ic = 1 / o, 1 / l, 1 / h, 1 / c
    sw = {}
    sw["sh5"], sw["sl5"] = swings(ih, il, 5)
    p = double_bottom(io, ih, il, ic, v, sw)
    out = []
    for t in np.flatnonzero(p.entry):
        neck = 1 / p.pivot[t]
        top = 1 / (p.stop[t] / 0.99)
        out.append((t, neck, 2 * neck - top, top * 1.01))
    return out


def sim(o, h, l, c, t, piv, tgt, stp, short, f, s, hd):
    """回傳 (淨報酬, 出場原因)；進場日開盤 = o[t+1]"""
    n = len(c)
    j0 = t + 1
    e = o[j0]
    hgt = tgt - piv
    sg = -1 if short else 1
    tp = None if f is None else piv + hgt * f
    if s == "pattern":
        sp = stp
    elif s == "pivot3":
        sp = piv * (1.03 if short else 0.97)
    elif s == "pct8":
        sp = e * (1.08 if short else 0.92)
    else:
        sp = e * (1.15 if short else 0.85)
    last = min(n - 1, t + hd)
    for j in range(j0, last + 1):
        first = j == j0
        if (not short and l[j] <= sp) or (short and h[j] >= sp):
            x = sp if first else (min(o[j], sp) if not short else max(o[j], sp))
            why = "stop"
            break
        if tp is not None and ((not short and h[j] >= tp) or (short and l[j] <= tp)):
            x = tp if first else (max(o[j], tp) if not short else min(o[j], tp))
            why = "tp"
            break
    else:
        x = c[last]
        why = "time"
    if short:
        r = (e * (1 - FEE - TAX)) / (x * (1 + FEE)) - 1
    else:
        r = x * (1 - FEE - TAX) / (e * (1 + FEE)) - 1
    return r, why


def run_stock(args):
    code, df = args
    df = clean(df.sort_values("date").reset_index(drop=True))
    dates = df["date"].to_numpy()
    o, h, l, c, v = (df[k].to_numpy(float) for k in ("open", "high", "low", "close", "volume"))
    if len(c) < 300:
        return []
    sw = {}
    sw["sh5"], sw["sl5"] = swings(h, l, 5)
    sw["sh3"], sw["sl3"] = swings(h, l, 3)
    sigs = []
    for key, fn in (("wbottom", double_bottom), ("cup", cup_handle), ("triangle", triangle)):
        p = fn(o, h, l, c, v, sw)
        for t in np.flatnonzero(p.entry):
            sigs.append((key, t, p.pivot[t], p.target[t], p.stop[t], False))
    for t, piv, tgt, stp in mirror_signals(o, h, l, c, v):
        sigs.append(("mtop", t, piv, tgt, stp, True))
    rows = []
    for key, t, piv, tgt, stp, short in sigs:
        if dates[t] < START or t + 2 >= len(c):
            continue
        e = o[t + 1]
        # 開盤就漲停（跌停）買不到，或開盤已越過停損／目標，不進場
        if (not short and e >= c[t] * 1.095) or (short and e <= c[t] * 0.905):
            continue
        if (not short and (e <= stp or e >= tgt)) or (short and (e >= stp or e <= tgt)):
            continue
        end = min(len(c) - 1, t + LOOK)
        seg = slice(t + 1, end + 1)
        hit_t = np.flatnonzero(l[seg] <= tgt if short else h[seg] >= tgt)
        hit_s = np.flatnonzero(h[seg] >= stp if short else l[seg] <= stp)
        dt = int(hit_t[0]) + 1 if len(hit_t) else None   # 第幾個交易日碰到目標（進場日＝1）
        ds = int(hit_s[0]) + 1 if len(hit_s) else None
        res = np.array([sim(o, h, l, c, t, piv, tgt, stp, short, *vv)[0] for vv in VARIANTS])
        # 目標達成後隔天開盤才買，持有 20 日（App 舊版仍顯示「向上突破」的情況）
        late = None
        if dt is not None and t + dt + 1 + 20 < len(c) and dt <= 25:
            j = t + dt + 1
            late = (c[j + 19] * (1 - FEE - TAX)) / (o[j] * (1 + FEE)) - 1
            if short:
                late = (o[j] * (1 - FEE - TAX)) / (c[j + 19] * (1 + FEE)) - 1
        # 突破後回測關鍵價（throwback / pullback）：20 日內碰到關鍵價
        w = slice(t + 1, min(len(c), t + 21))
        tb = bool((h[w] >= piv).any() if short else (l[w] <= piv).any())
        # 目標達成後接下來：20／60 日內再多走 10%（延續）、回落到關鍵價（回測）、20 日後收盤相對目標
        post = None
        if dt is not None and t + dt + 60 < len(c):
            j = t + dt
            a20, a60 = slice(j + 1, j + 21), slice(j + 1, j + 61)
            sg = -1 if short else 1
            ext = lambda sl: float(((l[sl].min() if short else h[sl].max()) / tgt - 1) * sg)
            back = lambda sl: bool((h[sl] >= piv).any() if short else (l[sl] <= piv).any())
            post = dict(ext20=ext(a20), ext60=ext(a60), back20=back(a20), back60=back(a60),
                        r20=float((c[j + 20] / tgt - 1) * sg), r60=float((c[j + 60] / tgt - 1) * sg))
        fresh20 = sim(o, h, l, c, t, piv, tgt, stp, short, None, "pct15", 20)[0]
        rows.append(dict(code=code, pat=key, date=dates[t], short=short, entry=e, pivot=piv, target=tgt, stop=stp,
                         t2tgt=dt, t2stop=ds, full=(end - t) >= LOOK, res=res, late=late, fresh20=fresh20, tb=tb, post=post,
                         risk=abs(e - stp) / e, reward=abs(tgt - e) / e))
    return rows


def main():
    d = load()
    if os.environ.get("BT_SET") == "all":
        uni = set(json.load(open(os.path.join(HERE, "all_stocks.json"), encoding="utf-8")))
        d = d[d["stock_id"].isin(uni)]
    jobs = [(code, g) for code, g in d.groupby("stock_id")]
    rows = []
    with ProcessPoolExecutor(os.cpu_count() or 4) as ex:
        for i, r in enumerate(ex.map(run_stock, jobs, chunksize=8)):
            rows.extend(r)
            if i % 200 == 0:
                print(i, len(jobs), len(rows), flush=True)
    out = os.path.join(HERE, "results_patterns")
    os.makedirs(out, exist_ok=True)
    pd.to_pickle(dict(rows=rows, variants=VARIANTS), os.path.join(out, "rows.pkl"))


if __name__ == "__main__":
    main()
