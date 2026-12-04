"""明日勝率模型：用 2007 起全部上市櫃日 K 統計「出現某些訊號時，隔天收盤漲／平／跌的比例」，並做樣本外驗證。

用法（先跑 fetch_all.py、fetch_retry.py，並抓大盤 data/twii.csv）：
    python backtest/nextday_build.py
輸出：
    backtest/results_nextday/summary.md   驗證報告
    backtest/nextday/model.json           每日推估用的模型（係數、各訊號歷史統計、相同線形對照表、驗證結果）

方法：
  1. 每檔每天把線形轉成 15 種訊號（nextday_features.py）
  2. 多項式邏輯斯迴歸（漲／平／跌）＝把各訊號的條件機率合起來，再加幾組常見的訊號交互作用
  3. 2007～2018 訓練、2019 起當樣本外測試，跟「基本機率」（不看線形，只用過去平均）比
  4. 正式版用全部資料重新估計
"""
import json, os, sys, time
from concurrent.futures import ProcessPoolExecutor
import numpy as np
import pandas as pd
from scipy import sparse
from sklearn.linear_model import LogisticRegression

HERE = os.path.dirname(os.path.abspath(__file__))
sys.path.insert(0, HERE)
from nextday_features import FEATURES, FEATURE_KEYS, LABEL, CORE, stock_features, market_frame
from run_backtest import clean

START = os.environ.get("ND_START", "2007-01-01")
SPLIT = os.environ.get("ND_SPLIT", "2019-01-01")
MIN_N = int(os.environ.get("ND_MIN_N", "300"))      # 「相同線形」對照至少要這麼多次才顯示
MIN_SHARES = 50_000_000
INTERACTIONS = [("ret", "vol"), ("ret", "candle"), ("ma", "hl"), ("ret", "mkt"), ("hl", "vol"), ("rsi", "ret")]
MIN_TV = float(os.environ.get("ND_MIN_TV", "3e7"))   # 排行榜只放近 20 日平均成交值 ≥ 3,000 萬
FEE, DT_TAX = 0.001425, 0.0015   # 手續費、現股當沖證交稅（減半至 2027 年底）
OUT_DIR = os.path.join(HERE, "results_nextday")
MODEL = os.path.join(HERE, "nextday", "model.json")


def universe():
    info = json.load(open(os.path.join(HERE, "all_stocks.json"), encoding="utf-8"))
    shares = json.load(open(os.path.join(HERE, "shares.json")))
    return {k: v for k, v in info.items() if v[2] != "存託憑證" and k in shares and shares[k][1] >= MIN_SHARES}


def prep(df):
    """Yahoo 原始欄位 → 還原權息 OHLC（保留原始收盤做股價區間）→ 斷點修正"""
    df = df.sort_values("date").reset_index(drop=True).copy()
    f = df["adj_close"] / df["close"]
    df["raw_close"] = df["close"]
    for col in ("open", "high", "low"):
        df[col] = df[col] * f
    df["close"] = df["adj_close"]
    return clean(df)


def _one(args):
    code, g = args
    if len(g) < 120:
        return None
    x = stock_features(prep(g))
    x.insert(0, "code", code)
    return x


def load_panel(price_file, twii_file, codes, workers=4):
    d = pd.read_csv(price_file, dtype={"stock_id": str})
    d = d[d["stock_id"].isin(codes)]
    jobs = [(c, g) for c, g in d.groupby("stock_id")]
    with ProcessPoolExecutor(workers) as ex:
        parts = [x for x in ex.map(_one, jobs, chunksize=20) if x is not None]
    p = pd.concat(parts, ignore_index=True)
    mk = market_frame(pd.read_csv(twii_file))
    p = p.merge(mk, on="date", how="left")
    p["mkt"] = p["mkt"].fillna(0).astype(int); p["mktma"] = p["mktma"].fillna(0).astype(int)
    for k in FEATURE_KEYS:
        p[k] = p[k].astype(np.int8)
    return p


# ---------- 設計矩陣（one-hot，基準類別 0 不放）----------
def columns():
    cols = []
    for k, _, lv in FEATURES:
        cols += [(k, i) for i in lv if i != 0]
    for a, b in INTERACTIONS:
        for i in LABEL[a][1]:
            for j in LABEL[b][1]:
                if i != 0 and j != 0:
                    cols.append(((a, b), (i, j)))
    return cols


def design(df, cols):
    rows, cs = [], []
    n = len(df)
    idx = np.arange(n)
    for ci, (k, lv) in enumerate(cols):
        if isinstance(k, tuple):
            m = (df[k[0]].to_numpy() == lv[0]) & (df[k[1]].to_numpy() == lv[1])
        else:
            m = df[k].to_numpy() == lv
        rows.append(idx[m]); cs.append(np.full(m.sum(), ci))
    r = np.concatenate(rows); c = np.concatenate(cs)
    return sparse.csr_matrix((np.ones(len(r), np.float32), (r, c)), shape=(n, len(cols)))


def fit(X, y):
    m = LogisticRegression(C=1.0, max_iter=400, tol=1e-5)
    m.fit(X, y)
    return m


def logloss(P, y):
    return float(-np.mean(np.log(np.clip(P[np.arange(len(y)), y], 1e-9, 1))))


def auc(score, pos):
    """Mann-Whitney AUC"""
    order = np.argsort(score, kind="mergesort")
    ranks = np.empty(len(score)); ranks[order] = np.arange(1, len(score) + 1)
    # 同分取平均名次
    s_sorted = score[order]
    _, first, counts = np.unique(s_sorted, return_index=True, return_counts=True)
    for f, cnt in zip(first, counts):
        if cnt > 1:
            ranks[order[f:f + cnt]] = f + (cnt + 1) / 2
    npos = pos.sum(); nneg = len(pos) - npos
    return float((ranks[pos].sum() - npos * (npos + 1) / 2) / (npos * nneg))


def evaluate(te, P, base):
    """樣本外：校準、AUC、每日前 15 名實際結果"""
    y = te["y"].to_numpy()
    Pb = np.tile(base, (len(y), 1))
    res = dict(n=int(len(y)), days=int(te["date"].nunique()),
               logloss=logloss(P, y), logloss_base=logloss(Pb, y),
               brier_up=float(np.mean((P[:, 0] - (y == 0)) ** 2)), brier_up_base=float(np.mean((base[0] - (y == 0)) ** 2)),
               auc_up=auc(P[:, 0], y == 0), auc_down=auc(P[:, 2], y == 2),
               base_up=float((y == 0).mean()), base_down=float((y == 2).mean()))
    # 校準：依預測漲機率分 10 組
    cal = []
    for side, col, cls in (("up", 0, 0), ("down", 2, 2)):
        q = pd.qcut(P[:, col], 10, labels=False, duplicates="drop")
        for g in range(int(q.max()) + 1):
            m = q == g
            cal.append(dict(side=side, bin=g + 1, n=int(m.sum()), pred=float(P[m, col].mean()), actual=float((y[m] == cls).mean())))
    res["calibration"] = cal
    # 每天挑前 15 名
    t = te[["date", "y", "r1", "oc1", "gap1", "ret", "tv"]].copy()
    t["pu"] = P[:, 0]; t["pd"] = P[:, 2]
    t["day_up"] = t.groupby("date")["y"].transform(lambda s: (s == 0).mean())
    t["day_dn"] = t.groupby("date")["y"].transform(lambda s: (s == 2).mean())
    t["day_r1"] = t.groupby("date")["r1"].transform("mean")
    out = {}
    liquid = t[t["tv"] >= MIN_TV]
    # long／short：排行榜預設版本，排除今天漲停（盤後多半買不到）／跌停（平盤下不能空、常借不到券）
    # long_all／short_all：不排除
    for side, col, cls in (("long", "pu", 0), ("short", "pd", 2), ("long_all", "pu", 0), ("short_all", "pd", 2)):
        pool = liquid if side.endswith("_all") else liquid[liquid["ret"] != (1 if side.startswith("long") else 4)]
        top = pool.sort_values(col, ascending=False).groupby("date").head(15)
        sign = 1 if side.startswith("long") else -1
        # 隔天開盤進場、收盤出場（當沖），扣手續費×2 與當沖證交稅
        net_oc = sign * top["oc1"] - (2 * FEE + DT_TAX)
        bottom = pool.sort_values(col, ascending=True).groupby("date").head(15)
        by_year = top.assign(yr=top["date"].str[:4]).groupby("yr").apply(
            lambda g: pd.Series(dict(n=len(g), hit=float((g["y"] == cls).mean()), base=float((g["day_up"] if cls == 0 else g["day_dn"]).mean()),
                                     r1=float(sign * g["r1"].mean()))), include_groups=False)
        out[side] = dict(n=int(len(top)), hit=float((top["y"] == cls).mean()),
                         base=float((top["day_up"] if cls == 0 else top["day_dn"]).mean()),
                         pred=float(top[col].mean()),
                         r1=float(sign * top["r1"].mean()), r1_market=float(sign * top["day_r1"].mean()),
                         oc_net=float(net_oc.mean()), oc_win=float((net_oc > 0).mean()),
                         gap1=float(top["gap1"].mean()),
                         limit_today=float((top["ret"] == (1 if sign > 0 else 4)).mean()),
                         bottom_hit=float((bottom["y"] == cls).mean()),
                         by_year={k: {kk: (int(vv) if kk == "n" else float(vv)) for kk, vv in v.items()} for k, v in by_year.to_dict("index").items()})
    res["top15"] = out
    return res


def signal_stats(df):
    """每個訊號類別的歷史統計：次數、分布在幾個交易日、隔天漲／平／跌比例"""
    out = {}
    for k, name, lv in FEATURES:
        g = df.groupby(k)
        cnt = g.size(); days = g["date"].nunique()
        up = g["y"].apply(lambda s: (s == 0).mean()); dn = g["y"].apply(lambda s: (s == 2).mean())
        out[k] = {str(i): dict(n=int(cnt.get(i, 0)), days=int(days.get(i, 0)), up=float(up.get(i, np.nan)), down=float(dn.get(i, np.nan)))
                  for i in lv}
    return out


def core_table(df):
    key = df[CORE].astype(str).agg("".join, axis=1)
    g = df.assign(key=key).groupby("key")
    t = pd.DataFrame(dict(n=g.size(), days=g["date"].nunique(), up=g["y"].apply(lambda s: (s == 0).mean()),
                          down=g["y"].apply(lambda s: (s == 2).mean())))
    return {k: [int(r.n), int(r.days), round(float(r.up), 4), round(float(r.down), 4)] for k, r in t.iterrows()}


def main():
    t0 = time.time()
    uni = universe()
    p = load_panel(os.path.join(HERE, "data", "prices_all.csv.gz"), os.path.join(HERE, "data", "twii.csv"), set(uni))
    p = p[(p["date"] >= START) & (p["y"] >= 0)].reset_index(drop=True)
    print("樣本", len(p), "檔數", p["code"].nunique(), "期間", p["date"].min(), p["date"].max(), f"{time.time()-t0:.0f}s", flush=True)
    cols = columns()
    tr, te = p[p["date"] < SPLIT], p[p["date"] >= SPLIT]
    base_tr = np.bincount(tr["y"], minlength=3) / len(tr)

    # 只用主要訊號（不加交互作用）當對照，確認交互作用在樣本外有幫助
    main_cols = [c for c in cols if not isinstance(c[0], tuple)]
    variants = {}
    for name, cs in (("main", main_cols), ("full", cols)):
        m = fit(design(tr, cs), tr["y"].to_numpy())
        P = m.predict_proba(design(te, cs))
        variants[name] = (cs, m, P, logloss(P, te["y"].to_numpy()))
        print(name, "OOS logloss", variants[name][3], f"{time.time()-t0:.0f}s", flush=True)
    # 交互作用要明顯改善（log loss 少 0.0005 以上）才採用，否則用較簡單的主要訊號版
    best = "full" if variants["main"][3] - variants["full"][3] > 0.0005 else "main"
    cs, m_tr, P, _ = variants[best]
    ev = evaluate(te, P, base_tr)
    ev["variant"] = best
    ev["logloss_main"] = variants["main"][3]; ev["logloss_full"] = variants["full"][3]
    print(json.dumps({k: v for k, v in ev.items() if k not in ("calibration",)}, ensure_ascii=False, indent=1, default=float)[:3000], flush=True)

    # 正式版：全部資料
    m = fit(design(p, cs), p["y"].to_numpy())
    base_all = np.bincount(p["y"], minlength=3) / len(p)
    coef = {}
    for ci, (k, lv) in enumerate(cs):
        key = f"{k[0]}={lv[0]}&{k[1]}={lv[1]}" if isinstance(k, tuple) else f"{k}={lv}"
        coef[key] = [round(float(x), 5) for x in m.coef_[:, ci]]
    model = dict(version=1, built=time.strftime("%Y-%m-%d"), start=START, split=SPLIT, end=p["date"].max(),
                 n=int(len(p)), days=int(p["date"].nunique()), stocks=int(p["code"].nunique()), min_n=MIN_N,
                 classes=["up", "flat", "down"], intercept=[round(float(x), 5) for x in m.intercept_], coef=coef,
                 base=[round(float(x), 4) for x in base_all], base_train=[round(float(x), 4) for x in base_tr],
                 features=[dict(key=k, name=name, levels={str(i): s for i, s in lv.items()}) for k, name, lv in FEATURES],
                 core=CORE, signals=signal_stats(p), core_table=core_table(p), validation=ev,
                 costs=dict(fee=FEE, day_trade_tax=DT_TAX))
    os.makedirs(os.path.dirname(MODEL), exist_ok=True)
    json.dump(model, open(MODEL, "w", encoding="utf-8"), ensure_ascii=False, separators=(",", ":"), default=float)
    write_summary(model)
    print("done", f"{time.time()-t0:.0f}s", os.path.getsize(MODEL))


def write_summary(md):
    ev = md["validation"]
    pc = lambda x: f"{x*100:.1f}%"
    sp = lambda x: f"{x*100:+.2f}%"
    L = ["# 明日勝率：樣本外驗證", "",
         f"資料 {md['start']}～{md['end']}，{md['stocks']} 檔上市櫃（已發行 ≥ 5 萬張、仍上市櫃），{md['n']:,} 個「股票×交易日」樣本、{md['days']:,} 個交易日。",
         f"排行榜只放近 20 日平均成交值 ≥ {MIN_TV/1e8:.1f} 億的股票。",
         f"訓練 {md['start']}～{md['split'][:4]} 年前，測試 {md['split']} 起（{ev['days']:,} 個交易日、{ev['n']:,} 筆，模型沒看過）。",
         "", "「漲」＝隔天收盤 > 今天收盤（還原權息），「跌」＝隔天收盤 < 今天收盤，其餘為平盤。", "",
         "## 整體預測力", "",
         f"- 基本機率（測試期實際）：漲 {pc(ev['base_up'])}、跌 {pc(ev['base_down'])}",
         f"- Log loss：模型 {ev['logloss']:.4f}，只用基本機率 {ev['logloss_base']:.4f}（越低越好；只有主要訊號 {ev['logloss_main']:.4f}、加交互作用 {ev['logloss_full']:.4f}，採用 {ev['variant']}）",
         f"- 漲的 Brier：模型 {ev['brier_up']:.4f}，基本機率 {ev['brier_up_base']:.4f}",
         f"- AUC（分辨隔天漲 vs 不漲）{ev['auc_up']:.3f}；分辨隔天跌 {ev['auc_down']:.3f}（0.5 = 擲銅板）",
         "", "## 校準（預測機率分 10 組，看實際發生比例）", "", "| 方向 | 組 | 筆數 | 預測 | 實際 |", "|---|---:|---:|---:|---:|"]
    for c in ev["calibration"]:
        L.append(f"| {'漲' if c['side']=='up' else '跌'} | {c['bin']} | {c['n']:,} | {pc(c['pred'])} | {pc(c['actual'])} |")
    for side, title in (("long", "每天看漲前 15 名（排除今天漲停）"), ("long_all", "每天看漲前 15 名（含今天漲停）"),
                        ("short", "每天看空前 15 名（排除今天跌停）"), ("short_all", "每天看空前 15 名（含今天跌停）")):
        t = ev["top15"][side]
        word = "漲" if side.startswith("long") else "跌"
        side = side.split("_")[0]
        L += ["", f"## {title}（樣本外）", "",
              f"- 實際隔天收盤{word}的比例 {pc(t['hit'])}（模型預測平均 {pc(t['pred'])}；同一天全體股票 {pc(t['base'])}；最不看好的 15 名只有 {pc(t['bottom_hit'])}）",
              f"- 隔天收盤對收盤平均報酬（{'做多' if side=='long' else '做空'}方向）{sp(t['r1'])}，同日全體平均 {sp(t['r1_market'])}",
              f"- 隔天平均開盤跳空 {sp(t['gap1'])}；若隔天開盤才{'買' if side=='long' else '空'}、收盤出場（扣手續費與當沖稅），平均 {sp(t['oc_net'])}、賺錢比例 {pc(t['oc_win'])}",
              f"- 名單中今天{'漲停' if side=='long' else '跌停'}的比例 {pc(t['limit_today'])}（{'盤後可能買不到' if side=='long' else '可能借券或融券受限'}）",
              "", "| 年 | 筆數 | 命中 | 同日全體 | 收盤對收盤 |", "|---|---:|---:|---:|---:|"]
        for y, v in t["by_year"].items():
            L.append(f"| {y} | {v['n']} | {pc(v['hit'])} | {pc(v['base'])} | {sp(v['r1'])} |")
    L += ["", "## 限制", "",
          "- 同一天所有股票一起受大盤影響，樣本數看起來很大，但真正獨立的是「交易日數」；App 會同時顯示次數與交易日數。",
          "- 已下市股票不在資料裡（存活者偏差），結果偏樂觀。",
          "- 歷史統計不是預測；遇到重大消息、除權息、處置股時會失準。"]
    os.makedirs(OUT_DIR, exist_ok=True)
    open(os.path.join(OUT_DIR, "summary.md"), "w", encoding="utf-8").write("\n".join(L) + "\n")


if __name__ == "__main__":
    main()
