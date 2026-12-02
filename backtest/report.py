"""把 results/raw.pkl 整理成：
  results/summary.md       全體 71 檔合併的各方法比較表
  results/by_stock.csv     每檔 × 每方法的統計
  results/report.json      給報告頁用的資料（含每檔推薦方法）
推薦規則（避免挑到運氣好的方法）：
  1. 該股該方法至少 5 筆交易
  2. 期望值往「全體同方法平均」收斂：score = (n×個股平均 + 10×全體平均) / (n + 10)
  3. 前段（2016～2020）與後段（2021～）平均報酬都要 > 0（該段有 3 筆以上才檢查）
  4. score 最高者為推薦；都不符合就寫「沒有穩定有效的方法」
"""
import json, os
import numpy as np, pandas as pd
from universe import UNIVERSE

HERE = os.path.dirname(os.path.abspath(__file__))
K = 10


def main():
    R = pd.read_pickle(os.path.join(HERE, "results", "raw.pkl"))
    meta, res = R["meta"], R["res"]
    pooled = {}
    for k in meta:
        tr = [t for c in res for t in res[c][k]["trades"]]
        r = np.array([t["ret"] for t in tr])
        isr = np.array([t["ret"] for t in tr if t["entry_date"] < "2021-01-01"])
        oos = np.array([t["ret"] for t in tr if t["entry_date"] >= "2021-01-01"])
        pooled[k] = dict(n=len(r), win=float((r > 0).mean()), avg=float(r.mean()), med=float(np.median(r)),
                         pf=float(r[r > 0].sum() / -r[r <= 0].sum()), days=float(np.mean([t["days"] for t in tr])),
                         is_avg=float(isr.mean()), oos_avg=float(oos.mean()), is_win=float((isr > 0).mean()), oos_win=float((oos > 0).mean()),
                         stop_pct=float(np.mean([t["why"] == "停損" for t in tr])),
                         target_pct=float(np.mean([t["why"] == "停利" for t in tr])),
                         mdd_med=float(np.median([res[c][k]["stats"]["mdd"] for c in res])),
                         cagr_med=float(np.median([res[c][k]["stats"]["cagr"] for c in res])),
                         stocks_pos=float(np.mean([res[c][k]["stats"].get("avg", 0) > 0 for c in res if res[c][k]["stats"]["n"] >= 5])))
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
            score = (n * avg + K * pooled[k]["avg"]) / (n + K)
            ok = n >= 5 and score > 0
            for seg in ("is", "oos"):
                if s[seg]["n"] >= 3 and s[seg]["avg"] <= 0:
                    ok = False
            m = dict(key=k, n=n, win=s.get("win"), avg=s.get("avg"), med=s.get("med"), pf=s.get("pf"),
                     days=s.get("days"), mdd=s["mdd"], cagr=s["cagr"], total=s["total"],
                     stop_pct=s.get("stop_pct"), target_pct=s.get("target_pct"),
                     is_n=s["is"]["n"], is_avg=s["is"].get("avg"), oos_n=s["oos"]["n"], oos_avg=s["oos"].get("avg"),
                     score=score, eligible=ok,
                     trades=[dict(s=t["signal_date"], i=t["entry_date"], o=t["exit_date"], r=round(t["ret"], 4), d=t["days"], w=t["why"])
                             for t in r[k]["trades"]][-12:],
                     recent=r["_last"]["signals"].get(k, []))
            ms.append(m)
            rows.append(dict(stock_id=code, name=UNIVERSE[code], method=meta[k]["name"], **{x: m[x] for x in
                        ("n", "win", "avg", "med", "pf", "days", "mdd", "cagr", "is_n", "is_avg", "oos_n", "oos_avg", "score", "eligible")}))
        el = sorted([m for m in ms if m["eligible"]], key=lambda m: -m["score"])
        stocks[code] = dict(name=UNIVERSE[code], last=r["_last"]["date"], close=r["_last"]["close"],
                            bh=r["_bh"]["stats"], rand20=r["_rand20"]["stats"], methods=ms,
                            best=[m["key"] for m in el[:3]])
    out = dict(meta=meta, pooled=pooled, rand20=rnd, bh=bh, stocks=stocks,
               period=dict(start="2016-01-01", end=max(s["last"] for s in stocks.values())))
    os.makedirs(os.path.join(HERE, "results"), exist_ok=True)
    json.dump(out, open(os.path.join(HERE, "results", "report.json"), "w", encoding="utf-8"), ensure_ascii=False, default=float)
    pd.DataFrame(rows).to_csv(os.path.join(HERE, "results", "by_stock.csv"), index=False, encoding="utf-8-sig")

    p = lambda x: "—" if x is None else f"{x*100:+.1f}%"
    q = lambda x: "—" if x is None else f"{x*100:.0f}%"
    lines = ["# 技術型態回測：全體合併結果", "",
             f"期間 {out['period']['start']} ～ {out['period']['end']}，{len(stocks)} 檔（台灣50 新舊成分股），還原權息日K，含手續費 0.1425%×2 與證交稅 0.3%。", "",
             f"基準：任意一天買進持有 20 日，勝率 {q(rnd['win'])}、平均 {p(rnd['avg'])}；買進持有到底，年化中位數 {p(bh['cagr_med'])}、最大回撤中位數 {p(bh['mdd_med'])}。", "",
             "| 方法 | 交易數 | 勝率 | 平均每筆 | 獲利因子 | 平均持有日 | 前段平均 | 後段平均 | 個股年化中位數 | 個股最大回撤中位數 |",
             "|---|---:|---:|---:|---:|---:|---:|---:|---:|---:|"]
    for k, s in sorted(pooled.items(), key=lambda x: -x[1]["avg"]):
        lines.append(f"| {meta[k]['name']} | {s['n']} | {q(s['win'])} | {p(s['avg'])} | {s['pf']:.2f} | {s['days']:.0f} | {p(s['is_avg'])} | {p(s['oos_avg'])} | {p(s['cagr_med'])} | {p(s['mdd_med'])} |")
    lines += ["", "## 各方法規則", ""]
    for k, m in meta.items():
        lines += [f"- **{m['name']}**：進場 {m['entry']}；{m['exit']}"]
    open(os.path.join(HERE, "results", "summary.md"), "w", encoding="utf-8").write("\n".join(lines) + "\n")
    print("\n".join(lines[:30]))


if __name__ == "__main__":
    main()
