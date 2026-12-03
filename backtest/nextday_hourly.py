"""明日勝率的 60 分 K 加分項：只看「最近 2 天」的 60 分 K。

Yahoo 免費的 60 分 K 只回溯約 730 天（約 3 年），比日 K 的 2007 起短很多，所以：
  1. 日 K 模型照舊當主體
  2. 60 分 K 的 4 個訊號另外估，當作日 K 模型的修正（stacking：日 K 模型的機率當起點，只估 60 分訊號的額外影響）
  3. 前段訓練、後段樣本外測試；只有在樣本外確實比「只看日 K」準，才拿來算排行榜，否則只當參考顯示

用法：python backtest/nextday_hourly.py   （需要先有 nextday/model.json 與 data/prices_all.csv.gz）
輸出：data/hourly_60m.csv.gz、results_nextday/hourly.md，並把結果寫進 nextday/model.json 的 "hourly"
"""
import datetime as dt, json, os, sys, time
import numpy as np
import pandas as pd

HERE = os.path.dirname(os.path.abspath(__file__))
sys.path.insert(0, HERE)

HOURLY = [
    ("h_last", "60 分 K：今天最後一小時", {0: "尾盤平穩（±1% 內）", 1: "尾盤拉高 > 1%", 2: "尾盤殺低 > 1%"}),
    ("h_pos", "60 分 K：2 天區間位置", {0: "收在 2 天區間中段", 1: "收在 2 天高點附近（前 20%）", 2: "收在 2 天低點附近（後 20%）"}),
    ("h_trend", "60 分 K：10 根均線", {0: "在 10 根均線附近", 1: "站上 10 根均線且均線上彎", 2: "跌破 10 根均線且均線下彎"}),
    ("h_vol", "60 分 K：尾盤量", {0: "尾盤量正常", 1: "尾盤量放大（> 2 天平均每小時量 1.5 倍）"}),
]
HKEYS = [h[0] for h in HOURLY]


def tw_date(ts):
    return (pd.to_datetime(ts, utc=True) + pd.Timedelta(hours=8)).strftime("%Y-%m-%d")


def hourly_features(h):
    """h：單一股票 60 分 K（datetime 台北時間字串 dt、open/high/low/close/volume），依時間排序。
    每個交易日用「當天 + 前一天」共約 10 根算訊號。回傳 DataFrame(date, h_last, h_pos, h_trend, h_vol)。"""
    h = h.sort_values("dt").reset_index(drop=True)
    h["date"] = h["dt"].str[:10]
    days = h["date"].unique()
    c = h["close"].to_numpy(float)
    ma10 = pd.Series(c).rolling(10).mean().to_numpy()
    rows = []
    by = {d: g.index.to_numpy() for d, g in h.groupby("date")}
    for i in range(1, len(days)):
        d0, d1 = days[i - 1], days[i]
        idx0, idx1 = by[d0], by[d1]
        if len(idx1) < 4 or len(idx0) < 4:
            continue
        last = idx1[-1]
        pc = c[last - 1]
        r_last = c[last] / pc - 1 if pc > 0 else 0
        both = np.r_[idx0, idx1]
        hi, lo = h["high"].to_numpy(float)[both].max(), h["low"].to_numpy(float)[both].min()
        pos = (c[last] - lo) / (hi - lo) if hi > lo else 0.5
        m, mp = ma10[last], ma10[last - 1]
        v = h["volume"].to_numpy(float)
        vavg = v[both].mean()
        rows.append(dict(date=d1,
                         h_last=1 if r_last > 0.01 else (2 if r_last < -0.01 else 0),
                         h_pos=1 if pos >= 0.8 else (2 if pos <= 0.2 else 0),
                         h_trend=0 if np.isnan(mp) else (1 if c[last] > m and m > mp else (2 if c[last] < m and m < mp else 0)),
                         h_vol=1 if vavg > 0 and v[last] > 1.5 * vavg else 0))
    return pd.DataFrame(rows)


def fetch_60m(codes, info, period="730d"):
    import yfinance as yf
    tick = {c: c + (".TW" if info[c][1] == "twse" else ".TWO") for c in codes}
    frames = []
    cl = list(tick)
    for b in range(0, len(cl), 50):
        batch = cl[b:b + 50]
        d = None
        for a in range(4):
            try:
                d = yf.download([tick[c] for c in batch], period=period, interval="60m", auto_adjust=False, progress=False, group_by="ticker", threads=True)
                break
            except Exception as e:
                print("retry", e, flush=True); time.sleep(15 * (a + 1))
        if d is None:
            continue
        for c in batch:
            try:
                x = d[tick[c]].dropna(how="all")
            except KeyError:
                continue
            if not len(x):
                continue
            x = x.reset_index()
            x.columns = [str(k).lower().replace(" ", "_") for k in x.columns]
            tcol = "datetime" if "datetime" in x.columns else x.columns[0]
            x["dt"] = (pd.to_datetime(x[tcol], utc=True) + pd.Timedelta(hours=8)).dt.strftime("%Y-%m-%d %H:%M")
            x = x[(x["close"] > 0)].dropna(subset=["open", "high", "low", "close"])
            x["stock_id"] = c
            frames.append(x[["stock_id", "dt", "open", "high", "low", "close", "volume"]])
        print(f"60m {b + len(batch)}/{len(cl)}", flush=True)
        time.sleep(3)
    return pd.concat(frames, ignore_index=True)


def main():
    from nextday_build import universe, load_panel, design, columns, logloss, auc
    from nextday_today import score
    from sklearn.linear_model import LogisticRegression
    from scipy import sparse
    model_path = os.path.join(HERE, "nextday", "model.json")
    model = json.load(open(model_path, encoding="utf-8"))
    uni = universe()
    path = os.path.join(HERE, "data", "hourly_60m.csv.gz")
    if not os.path.exists(path):
        fetch_60m(list(uni), uni).to_csv(path, index=False, compression="gzip")
    h = pd.read_csv(path, dtype={"stock_id": str})
    # 今天還沒收盤的不要
    now = dt.datetime.now(dt.timezone.utc).replace(tzinfo=None) + dt.timedelta(hours=8)
    if now.hour * 60 + now.minute < 14 * 60:
        h = h[h["dt"].str[:10] < now.strftime("%Y-%m-%d")]
    hf = []
    for code, g in h.groupby("stock_id"):
        x = hourly_features(g)
        if len(x):
            x.insert(0, "code", code); hf.append(x)
    hf = pd.concat(hf, ignore_index=True)
    print("60m 特徵", len(hf), hf["date"].min(), hf["date"].max(), flush=True)

    p = load_panel(os.path.join(HERE, "data", "prices_all.csv.gz"), os.path.join(HERE, "data", "twii.csv"), set(uni))
    p = p[(p["date"] >= hf["date"].min()) & (p["y"] >= 0)]
    p = p.merge(hf, on=["code", "date"], how="inner").reset_index(drop=True)
    days = np.sort(p["date"].unique())
    split = days[int(len(days) * 0.55)]
    tr, te = p[p["date"] < split].reset_index(drop=True), p[p["date"] >= split].reset_index(drop=True)
    print("合併", len(p), "訓練", len(tr), "測試", len(te), "切點", split, flush=True)

    # 日 K 模型只用訓練期之前的資料重估，避免日 K 部分偷看測試期
    from nextday_build import fit
    full = load_panel(os.path.join(HERE, "data", "prices_all.csv.gz"), os.path.join(HERE, "data", "twii.csv"), set(uni))
    full = full[(full["date"] >= model["start"]) & (full["date"] < split) & (full["y"] >= 0)]
    cols = columns() if model["validation"].get("variant") == "full" else [c for c in columns() if not isinstance(c[0], tuple)]
    md = fit(design(full, cols), full["y"].to_numpy())

    def daily_logp(df):
        return np.log(np.clip(md.predict_proba(design(df, cols)), 1e-9, 1))

    hcols = [(k, i) for k, _, lv in HOURLY for i in lv if i != 0]

    def hdesign(df):
        r, c = [], []
        for ci, (k, lv) in enumerate(hcols):
            m = np.flatnonzero(df[k].to_numpy() == lv); r.append(m); c.append(np.full(len(m), ci))
        r = np.concatenate(r); c = np.concatenate(c)
        return sparse.csr_matrix((np.ones(len(r)), (r, c)), shape=(len(df), len(hcols))).toarray()

    # stacking：特徵＝日 K 模型的 log 機率（係數固定為 1 由 offset 近似：直接當特徵讓模型學）+ 60 分 K 訊號
    Ltr, Lte = daily_logp(tr), daily_logp(te)
    Xtr = np.hstack([Ltr, hdesign(tr)]); Xte = np.hstack([Lte, hdesign(te)])
    ytr, yte = tr["y"].to_numpy(), te["y"].to_numpy()
    st = LogisticRegression(C=1.0, max_iter=500).fit(Xtr, ytr)
    base_only = LogisticRegression(C=1.0, max_iter=500).fit(Ltr, ytr)  # 同樣的重新校準，只是不加 60 分訊號，公平比較
    P_d, P_h = base_only.predict_proba(Lte), st.predict_proba(Xte)
    base = np.bincount(ytr, minlength=3) / len(ytr)
    res = dict(train=[str(tr["date"].min()), str(tr["date"].max())], test=[str(te["date"].min()), str(te["date"].max())],
               n_train=int(len(tr)), n_test=int(len(te)), days_test=int(te["date"].nunique()),
               logloss_base=logloss(np.tile(base, (len(yte), 1)), yte), logloss_daily=logloss(P_d, yte), logloss_hourly=logloss(P_h, yte),
               auc_up_daily=auc(P_d[:, 0], yte == 0), auc_up_hourly=auc(P_h[:, 0], yte == 0),
               auc_down_daily=auc(P_d[:, 2], yte == 2), auc_down_hourly=auc(P_h[:, 2], yte == 2))
    # 前 15 名命中率比較
    t = te[["date", "y"]].copy()
    for name, P in (("daily", P_d), ("hourly", P_h)):
        for side, col, cls in (("long", 0, 0), ("short", 2, 2)):
            t["s"] = P[:, col]
            top = t.sort_values("s", ascending=False).groupby("date").head(15)
            res[f"top15_{side}_{name}"] = float((top["y"] == cls).mean())
    improve = res["logloss_daily"] - res["logloss_hourly"]
    res["improve"] = improve
    res["use"] = bool(improve > 0.0005 and res["auc_up_hourly"] > res["auc_up_daily"] and res["auc_down_hourly"] > res["auc_down_daily"])
    # 各 60 分訊號的歷史統計（全部 3 年）
    sig = {}
    for k, name, lv in HOURLY:
        g = p.groupby(k)
        sig[k] = {str(i): dict(n=int((p[k] == i).sum()), days=int(p.loc[p[k] == i, "date"].nunique()),
                               up=float((p.loc[p[k] == i, "y"] == 0).mean()) if (p[k] == i).any() else None,
                               down=float((p.loc[p[k] == i, "y"] == 2).mean()) if (p[k] == i).any() else None) for i in lv}
    # 正式版：全部 3 年重估 60 分訊號（日 K 部分用正式模型的機率）
    dP, _ = score(p, model)
    Lall = np.log(np.clip(dP, 1e-9, 1))
    fin = LogisticRegression(C=1.0, max_iter=500).fit(np.hstack([Lall, hdesign(p)]), p["y"].to_numpy())
    hourly = dict(features=[dict(key=k, name=n, levels={str(i): s for i, s in lv.items()}) for k, n, lv in HOURLY],
                  intercept=[round(float(x), 5) for x in fin.intercept_],
                  w_daily=[[round(float(x), 5) for x in row[:3]] for row in fin.coef_],
                  coef={f"{k}={lv}": [round(float(x), 5) for x in fin.coef_[:, 3 + ci]] for ci, (k, lv) in enumerate(hcols)},
                  signals=sig, validation=res, n=int(len(p)), days=int(p["date"].nunique()), start=str(p["date"].min()), end=str(p["date"].max()))
    model["hourly"] = hourly
    json.dump(model, open(model_path, "w", encoding="utf-8"), ensure_ascii=False, separators=(",", ":"), default=float)
    pc = lambda x: f"{x*100:.1f}%"
    L = ["# 60 分 K（最近 2 天）加分項：樣本外驗證", "",
         f"60 分 K 資料 {hourly['start']}～{hourly['end']}（Yahoo 免費資料只有約 3 年），{hourly['n']:,} 筆「股票×交易日」、{hourly['days']} 個交易日。",
         f"訓練 {res['train'][0]}～{res['train'][1]}，測試 {res['test'][0]}～{res['test'][1]}（{res['days_test']} 個交易日）。", "",
         "| 指標 | 基本機率 | 只看日 K | 日 K + 60 分 K |", "|---|---:|---:|---:|",
         f"| Log loss（越低越好） | {res['logloss_base']:.4f} | {res['logloss_daily']:.4f} | {res['logloss_hourly']:.4f} |",
         f"| AUC 漲 | 0.500 | {res['auc_up_daily']:.3f} | {res['auc_up_hourly']:.3f} |",
         f"| AUC 跌 | 0.500 | {res['auc_down_daily']:.3f} | {res['auc_down_hourly']:.3f} |",
         f"| 看漲前 15 名隔天真的漲 | — | {pc(res['top15_long_daily'])} | {pc(res['top15_long_hourly'])} |",
         f"| 看空前 15 名隔天真的跌 | — | {pc(res['top15_short_daily'])} | {pc(res['top15_short_hourly'])} |", "",
         f"結論：{'60 分 K 在樣本外有幫助，排行榜採用「日 K + 60 分 K」。' if res['use'] else '60 分 K 在樣本外沒有穩定改善，排行榜只用日 K；60 分 K 訊號只當參考顯示。'}", "",
         "## 各 60 分 K 訊號（3 年合計）", "", "| 訊號 | 次數 | 交易日 | 隔天漲 | 隔天跌 |", "|---|---:|---:|---:|---:|"]
    for k, name, lv in HOURLY:
        for i, s in lv.items():
            x = sig[k][str(i)]
            L.append(f"| {s} | {x['n']:,} | {x['days']} | {pc(x['up'] or 0)} | {pc(x['down'] or 0)} |")
    open(os.path.join(HERE, "results_nextday", "hourly.md"), "w", encoding="utf-8").write("\n".join(L) + "\n")
    print("\n".join(L))


if __name__ == "__main__":
    main()
