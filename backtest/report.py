"""把 results/raw.pkl 整理成：
  results/summary.md       全體合併的各方法比較表
  results/by_stock.csv     每檔 × 每方法的統計
  results/report.json      給報告頁用的資料（含每檔推薦方法）
推薦規則（避免挑到運氣好的方法）：
  1. 該股該方法至少 MIN_N（預設 10）筆交易
  2. 期望值往「同產業同方法、再到全體同方法」的平均收斂：score = (n×個股平均 + 10×先驗) / (n + 10)
     先驗 = 同產業平均與全體平均依產業樣本數加權（產業 ≥30 筆才用）
  3. 前段（SPLIT 之前）與後段平均報酬都要 > 0（該段有 3 筆以上才檢查）
  4. score 最高者為推薦；都不符合就寫「沒有穩定有效的方法」
"""
import json, os
import numpy as np, pandas as pd
from universe import UNIVERSE

HERE = os.path.dirname(os.path.abspath(__file__))
SET = os.environ.get("BT_SET", "tw50")
RESULTS = "results_all" if SET == "all" else "results"
if SET == "all":
    UNIVERSE = {k: v[0] for k, v in json.load(open(os.path.join(HERE, "all_stocks.json"), encoding="utf-8")).items()}
K = 10
MIN_N = int(os.environ.get("BT_MIN_N", "10"))   # 個股至少幾筆交易才推薦
SPLIT = os.environ.get("BT_SPLIT", "2021-01-01")
INFO = json.load(open(os.path.join(HERE, "all_stocks.json"), encoding="utf-8")) if os.path.exists(os.path.join(HERE, "all_stocks.json")) else {}


# 只納入目前仍上市櫃、且已發行股數 ≥ 5 萬張（5,000 萬股）的股票；已下市或轉興櫃的不在名單裡
MIN_SHARES = int(os.environ.get("BT_MIN_SHARES", "50000000"))
SHARES = json.load(open(os.path.join(HERE, "shares.json"))) if os.path.exists(os.path.join(HERE, "shares.json")) else {}


def industry(code):
    v = INFO.get(code)
    return v[2].rstrip("類") if v else ""


def main():
    R = pd.read_pickle(os.path.join(HERE, RESULTS, "raw.pkl"))
    meta, res = R["meta"], R["res"]
    if SET == "all" and SHARES:
        res = {c: v for c, v in res.items() if c in SHARES and SHARES[c][1] >= MIN_SHARES}
        print("納入", len(res), "檔")
    pooled = {}
    for k in meta:
        tr = [t for c in res for t in res[c][k]["trades"]]
        r = np.array([t["ret"] for t in tr])
        isr = np.array([t["ret"] for t in tr if t["entry_date"] < SPLIT])
        oos = np.array([t["ret"] for t in tr if t["entry_date"] >= SPLIT])
        pooled[k] = dict(n=len(r), win=float((r > 0).mean()), avg=float(r.mean()), med=float(np.median(r)),
                         pf=float(r[r > 0].sum() / -r[r <= 0].sum()), days=float(np.mean([t["days"] for t in tr])),
                         is_avg=float(isr.mean()), oos_avg=float(oos.mean()), is_win=float((isr > 0).mean()), oos_win=float((oos > 0).mean()),
                         stop_pct=float(np.mean([t["why"] == "停損" for t in tr])),
                         target_pct=float(np.mean([t["why"] == "停利" for t in tr])),
                         mdd_med=float(np.median([res[c][k]["stats"]["mdd"] for c in res])),
                         cagr_med=float(np.median([res[c][k]["stats"]["cagr"] for c in res])),
                         stocks_pos=float(np.mean([res[c][k]["stats"].get("avg", 0) > 0 for c in res if res[c][k]["stats"]["n"] >= 5])))
    # 同產業 × 同方法合併（個股樣本少時，用同產業的結果補強）
    ind_pool = {}
    for c in res:
        g = industry(c)
        for k in meta:
            ind_pool.setdefault((g, k), []).extend(t["ret"] for t in res[c][k]["trades"])
    ind_stats = {}
    for (g, k), rr in ind_pool.items():
        a = np.array(rr)
        ind_stats[(g, k)] = dict(n=len(a), win=float((a > 0).mean()) if len(a) else None, avg=float(a.mean()) if len(a) else None,
                                 stocks=sum(1 for c in res if industry(c) == g))
    rnd = dict(win=float(np.mean([res[c]["_rand20"]["stats"]["win"] for c in res])),
               avg=float(np.mean([res[c]["_rand20"]["stats"]["avg"] for c in res])))
    bh = dict(cagr_med=float(np.median([res[c]["_bh"]["stats"]["cagr"] for c in res])),
              mdd_med=float(np.median([res[c]["_bh"]["stats"]["mdd"] for c in res])))

    stocks, rows = {}, []
    for code in sorted(res):
        r = res[code]
        ms = []
        for k in meta:
            s = r[k]["stats"]
            n = s["n"]
            avg = s.get("avg", 0.0) if n else 0.0
            ist = ind_stats.get((industry(code), k))
            # 先往「同產業同方法」收斂（產業樣本夠時），再往全體收斂
            prior = pooled[k]["avg"]
            if ist and ist["n"] >= 30:
                w = ist["n"] / (ist["n"] + 100)
                prior = w * ist["avg"] + (1 - w) * pooled[k]["avg"]
            score = (n * avg + K * prior) / (n + K)
            ok = n >= MIN_N and score > 0
            for seg in ("is", "oos"):
                if s[seg]["n"] >= 3 and s[seg]["avg"] <= 0:
                    ok = False
            m = dict(key=k, n=n, win=s.get("win"), avg=s.get("avg"), med=s.get("med"), pf=s.get("pf"),
                     days=s.get("days"), mdd=s["mdd"], cagr=s["cagr"], total=s["total"],
                     stop_pct=s.get("stop_pct"), target_pct=s.get("target_pct"),
                     is_n=s["is"]["n"], is_avg=s["is"].get("avg"), oos_n=s["oos"]["n"], oos_avg=s["oos"].get("avg"),
                     score=score, eligible=ok,
                     ind_n=ist["n"] if ist else 0, ind_win=ist["win"] if ist else None, ind_avg=ist["avg"] if ist else None,
                     trades=[dict(s=t["signal_date"], i=t["entry_date"], o=t["exit_date"], r=round(t["ret"], 4), d=t["days"], w=t["why"])
                             for t in r[k]["trades"]][-12:],
                     recent=r["_last"]["signals"].get(k, []))
            ms.append(m)
            rows.append(dict(stock_id=code, name=UNIVERSE[code], method=meta[k]["name"], **{x: m[x] for x in
                        ("n", "win", "avg", "med", "pf", "days", "mdd", "cagr", "is_n", "is_avg", "oos_n", "oos_avg", "score", "eligible")}))
        el = sorted([m for m in ms if m["eligible"]], key=lambda m: -m["score"])
        stocks[code] = dict(name=UNIVERSE[code], industry=industry(code), shares=SHARES.get(code, [None, None])[1],
                            ind_stocks=ind_stats.get((industry(code), next(iter(meta))), {}).get("stocks", 0), last=r["_last"]["date"], close=r["_last"]["close"],
                            turnover=r["_last"]["turnover"], start=r["_last"]["start"],
                            bh=r["_bh"]["stats"], rand20=r["_rand20"]["stats"], methods=ms,
                            best=[m["key"] for m in el[:3]])
    out = dict(min_n=MIN_N, split=SPLIT, meta=meta, pooled=pooled, rand20=rnd, bh=bh, stocks=stocks,
               period=dict(start=os.environ.get("BT_START", "2016-01-01"), end=max(s["last"] for s in stocks.values())))
    os.makedirs(os.path.join(HERE, RESULTS), exist_ok=True)
    json.dump(out, open(os.path.join(HERE, RESULTS, "report.json"), "w", encoding="utf-8"), ensure_ascii=False, default=float)
    pd.DataFrame(rows).to_csv(os.path.join(HERE, RESULTS, "by_stock.csv"), index=False, encoding="utf-8-sig")

    p = lambda x: "—" if x is None else f"{x*100:+.1f}%"
    q = lambda x: "—" if x is None else f"{x*100:.0f}%"
    lines = ["# 技術型態回測：全體合併結果", "",
             f"期間 {out['period']['start']} ～ {out['period']['end']}，{len(stocks)} 檔（{'上市櫃普通股，已發行股數 ≥ 5 萬張，不含已下市' if SET == 'all' else '台灣50 新舊成分股'}），還原權息日K，含手續費 0.1425%×2 與證交稅 0.3%。", "",
             f"基準：任意一天買進持有 20 日，勝率 {q(rnd['win'])}、平均 {p(rnd['avg'])}；買進持有到底，年化中位數 {p(bh['cagr_med'])}、最大回撤中位數 {p(bh['mdd_med'])}。", "",
             "| 方法 | 交易數 | 勝率 | 平均每筆 | 獲利因子 | 平均持有日 | 前段平均 | 後段平均 | 個股年化中位數 | 個股最大回撤中位數 |",
             "|---|---:|---:|---:|---:|---:|---:|---:|---:|---:|"]
    for k, s in sorted(pooled.items(), key=lambda x: -x[1]["avg"]):
        lines.append(f"| {meta[k]['name']} | {s['n']} | {q(s['win'])} | {p(s['avg'])} | {s['pf']:.2f} | {s['days']:.0f} | {p(s['is_avg'])} | {p(s['oos_avg'])} | {p(s['cagr_med'])} | {p(s['mdd_med'])} |")
    lines += ["", "## 各方法規則", ""]
    for k, m in meta.items():
        lines += [f"- **{m['name']}**：進場 {m['entry']}；{m['exit']}"]
    open(os.path.join(HERE, RESULTS, "summary.md"), "w", encoding="utf-8").write("\n".join(lines) + "\n")
    print("\n".join(lines[:30]))


if __name__ == "__main__":
    main()
