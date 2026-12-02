"""把回測結果壓成 App 內建資料：app/src/main/assets/playbook.json
用法：python backtest/export_app.py（先跑 run_backtest.py 與 report.py）"""
import json, os

HERE = os.path.dirname(os.path.abspath(__file__))
SET = os.environ.get("BT_SET", "tw50")
RESULTS = "results_all" if SET == "all" else "results"
OUT = os.path.join(HERE, "..", "app", "src", "main", "assets", "playbook.json")
FIELDS = ["n", "win", "avg", "pf", "days", "mdd", "cagr", "is_n", "is_avg", "oos_n", "oos_avg", "score", "stop_pct", "target_pct",
          "ind_n", "ind_win", "ind_avg"]


def r(x, k=3):
    return None if x is None else round(float(x), k)


def split_exit(s):
    out = {"stop": "", "target": "", "exit": "", "max": ""}
    for part in s.split("；"):
        for key, head in (("stop", "停損："), ("target", "停利："), ("exit", "出場：")):
            if part.startswith(head):
                out[key] = part[len(head):]
        if part.startswith("最長"):
            out["max"] = part
    return out


INFO = json.load(open(os.path.join(HERE, "all_stocks.json"), encoding="utf-8")) if os.path.exists(os.path.join(HERE, "all_stocks.json")) else {}


def main():
    d = json.load(open(os.path.join(HERE, RESULTS, "report.json"), encoding="utf-8"))
    methods = []
    for k, m in d["meta"].items():
        p = d["pooled"][k]
        methods.append(dict(key=k, name=m["name"], group=m["group"], entry=m["entry"], **split_exit(m["exit"]),
                            pooled={x: r(p[x]) for x in ("n", "win", "avg", "pf", "days", "is_avg", "oos_avg", "cagr_med", "mdd_med")}))
    stocks = []
    for code, s in d["stocks"].items():
        ms = {}
        for m in s["methods"]:
            row = [r(m.get(f)) if f not in ("n", "is_n", "oos_n", "ind_n") else m.get(f) for f in FIELDS]
            row.append(1 if m["eligible"] else 0)
            ms[m["key"]] = row
        sig = {m["key"]: m["recent"][-1] for m in s["methods"] if m.get("recent")}
        extra = INFO.get(code, ["", "twse" if SET != "all" else "", ""])
        stocks.append(dict(code=code, name=s["name"], mk=extra[1], ind=s.get("industry") or extra[2], ind_k=s.get("ind_stocks", 0), tv=r(s.get("turnover", 0) / 1e8, 2), lots=(s.get("shares") or 0) // 1000,
                           start=s.get("start", d["period"]["start"]), bh=[r(s["bh"]["cagr"]), r(s["bh"]["mdd"])],
                           r20=[r(s["rand20"]["win"]), r(s["rand20"]["avg"])], best=s["best"], m=ms, sig=sig))
    out = dict(version=2, min_n=d.get("min_n", 5), split=d.get("split", "2021-01-01"), universe=("上市櫃普通股（股本 ≥ 5 萬張）" if SET == "all" else "台灣50新舊成分股"), period=d["period"], fields=FIELDS + ["eligible"], rand20=d["rand20"], bh=d["bh"],
               methods=methods, stocks=stocks)
    os.makedirs(os.path.dirname(OUT), exist_ok=True)
    json.dump(out, open(OUT, "w", encoding="utf-8"), ensure_ascii=False, separators=(",", ":"))
    print(OUT, os.path.getsize(OUT))


if __name__ == "__main__":
    main()
