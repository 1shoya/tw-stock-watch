"""每日收盤後跑：抓近一年日 K，算出每檔今天的訊號，用 model.json 推估明天收盤漲／跌的機率，輸出 App 讀的 nextday.json。

用法：python backtest/nextday_today.py [model.json 路徑] [輸出路徑]
預設 model：backtest/nextday/model.json；輸出：backtest/nextday/nextday.json
"""
import datetime as dt, json, os, sys, time
import numpy as np
import pandas as pd
import yfinance as yf

HERE = os.path.dirname(os.path.abspath(__file__))
sys.path.insert(0, HERE)
from nextday_features import FEATURES, FEATURE_KEYS, LABEL, CORE, stock_features, market_frame
from nextday_build import universe, prep

MODEL = sys.argv[1] if len(sys.argv) > 1 else os.path.join(HERE, "nextday", "model.json")
OUT = sys.argv[2] if len(sys.argv) > 2 else os.path.join(HERE, "nextday", "nextday.json")
TOP = 15
from nextday_hourly import HKEYS as HKEYS_ALL
MIN_TV = float(os.environ.get("ND_MIN_TV", "3e7"))   # 排行榜只放近 20 日平均成交值 ≥ 3,000 萬的股票
TW_NOW = dt.datetime.now(dt.timezone.utc).replace(tzinfo=None) + dt.timedelta(hours=8)


def _clean_frame(x, today_ok):
    x = x.dropna(how="all").reset_index()
    x.columns = [str(c).lower().replace(" ", "_") for c in x.columns]
    x["date"] = pd.to_datetime(x["date"]).dt.strftime("%Y-%m-%d")
    if not today_ok:
        x = x[x["date"] < TW_NOW.strftime("%Y-%m-%d")]
    return x


def fetch_recent(uni):
    today_ok = TW_NOW.hour * 60 + TW_NOW.minute >= 14 * 60
    tick = {c: c + (".TW" if v[1] == "twse" else ".TWO") for c, v in uni.items()}
    frames, codes = [], list(tick)
    for b in range(0, len(codes), 100):
        batch = codes[b:b + 100]
        d = None
        for attempt in range(4):
            try:
                d = yf.download([tick[c] for c in batch], period="400d", auto_adjust=False, progress=False, group_by="ticker", threads=True)
                break
            except Exception as e:
                print("retry", e, flush=True); time.sleep(15 * (attempt + 1))
        if d is None:
            continue
        for c in batch:
            try:
                x = _clean_frame(d[tick[c]], today_ok)
            except KeyError:
                continue
            x = x[(x["volume"] > 0) & (x["close"] > 0)].dropna(subset=["open", "high", "low", "close", "adj_close"])
            if len(x) < 120:
                continue
            x["stock_id"] = c
            frames.append(x[["stock_id", "date", "open", "high", "low", "close", "adj_close", "volume"]])
        print(f"{b + len(batch)}/{len(codes)}", flush=True)
        time.sleep(2)
    t = yf.download("^TWII", period="400d", auto_adjust=False, progress=False)
    if isinstance(t.columns, pd.MultiIndex):
        t.columns = t.columns.get_level_values(0)
    t = _clean_frame(t, today_ok)[["date", "close"]]
    return pd.concat(frames, ignore_index=True), t


def score(rows, model):
    """rows：DataFrame（每檔一列，含各訊號欄位）→ (P[n,3], 每檔各訊號的貢獻)"""
    coef = model["coef"]
    n = len(rows)
    z = np.tile(np.array(model["intercept"], float), (n, 1))
    contrib = [dict() for _ in range(n)]
    vals = {k: rows[k].to_numpy() for k in FEATURE_KEYS}
    for key, w in coef.items():
        w = np.array(w)
        parts = [p.split("=") for p in key.split("&")]
        m = np.ones(n, bool)
        for f, lv in parts:
            m &= vals[f] == int(lv)
        if not m.any():
            continue
        z[m] += w
        # 漲對跌的對數勝算貢獻，交互作用平均分給兩個訊號
        share = (w[0] - w[2]) / len(parts)
        for i in np.flatnonzero(m):
            for f, _ in parts:
                contrib[i][f] = contrib[i].get(f, 0.0) + share
    z -= z.max(axis=1, keepdims=True)
    P = np.exp(z); P /= P.sum(axis=1, keepdims=True)
    return P, contrib


def main():
    model = json.load(open(MODEL, encoding="utf-8"))
    uni = universe()
    prices, twii = fetch_recent(uni)
    # 最新交易日以個股為準（Yahoo 的加權指數偶爾會缺一天，例如 2026-12-03）
    last_day = prices.groupby("stock_id")["date"].max().mode().iloc[0]
    feats = []
    for code, g in prices.groupby("stock_id"):
        x = stock_features(prep(g))
        if not len(x) or x["date"].iloc[-1] != last_day:
            continue  # 今天沒交易（停牌）或資料還沒更新
        row = x.iloc[-1].copy()
        row["code"] = code
        feats.append(row)
    df = pd.DataFrame(feats).reset_index(drop=True)
    if len(df) < 500:
        sys.exit(f"只有 {len(df)} 檔有 {last_day} 的資料，可能資料源異常，不發布")
    twii = twii[twii["date"] <= last_day]
    if last_day not in set(twii["date"]):
        # 指數缺這天：用全部股票依市值（收盤 × 已發行股數）加權的平均漲跌當大盤近似，和加權指數的算法一致
        shares = json.load(open(os.path.join(HERE, "shares.json")))
        w = np.array([float(c) * shares.get(k, [None, 0])[1] for k, c in zip(df["code"], df["close"])])
        proxy = float(np.average(df["r0"].to_numpy(), weights=w)) if w.sum() > 0 else float(df["r0"].median())
        twii = pd.concat([twii, pd.DataFrame({"date": [last_day], "close": [twii["close"].iloc[-1] * (1 + proxy)]})], ignore_index=True)
        print(f"加權指數缺 {last_day}，用市值加權平均 {proxy:+.4f} 代替", flush=True)
    mk = market_frame(twii)
    m = mk[mk["date"] == last_day]
    df["mkt"] = int(m["mkt"].iloc[0]) if len(m) else 0
    df["mktma"] = int(m["mktma"].iloc[0]) if len(m) else 0
    for k in FEATURE_KEYS:
        df[k] = df[k].astype(int)
    P, contrib = score(df, model)
    Pd = P.copy()
    hs = [[] for _ in range(len(df))]
    hm = model.get("hourly")
    if hm:
        from nextday_hourly import fetch_60m, hourly_features, HKEYS
        try:
            h = fetch_60m(list(df["code"]), uni, period="5d")
            h = h[h["dt"].str[:10] <= last_day]  # 盤中還沒收盤的 60 分 K 不要
            hf = []
            for code, g in h.groupby("stock_id"):
                x = hourly_features(g)
                if not len(x):
                    continue
                x = x[x["date"] == last_day]
                if len(x):
                    r = x.iloc[-1].to_dict(); r["code"] = code; hf.append(r)
            hf = pd.DataFrame(hf).set_index("code") if hf else pd.DataFrame(columns=HKEYS)
            L = np.log(np.clip(Pd, 1e-9, 1))
            z = L @ np.array(hm["w_daily"]).T + np.array(hm["intercept"])
            has = np.zeros(len(df), bool)
            for i, code in enumerate(df["code"]):
                if code not in hf.index:
                    continue
                has[i] = True
                for k in HKEYS:
                    lv = int(hf.loc[code, k])
                    hs[i].append([k, lv])
                    w = hm["coef"].get(f"{k}={lv}")
                    if w:
                        z[i] += np.array(w)
            z -= z.max(axis=1, keepdims=True)
            Ph = np.exp(z); Ph /= Ph.sum(axis=1, keepdims=True)
            if hm["validation"]["use"]:
                P = np.where(has[:, None], Ph, Pd)
            print("60m 訊號", int(has.sum()), "檔", flush=True)
        except Exception as e:  # 60 分 K 失敗不影響日 K 結果
            print("60m 失敗", e, flush=True)
    core_tab = model["core_table"]
    stocks = []
    for i, r in df.iterrows():
        sig = "".join(str(int(r[k])) for k in FEATURE_KEYS)  # 依 sig_keys 順序，每個字元是類別代碼
        ck = "".join(str(int(r[k])) for k in CORE)
        core = core_tab.get(ck, [0, 0, None, None])
        c = contrib[i]
        stocks.append(dict(code=r["code"], name=uni[r["code"]][0], mk=uni[r["code"]][1], close=round(float(r["close"]), 2),
                           chg=round(float(r["r0"]), 4), tv=round(r["tv"] / 1e8, 2),
                           p=[round(float(x), 4) for x in P[i]], sig=sig,
                           w={k: round(v, 3) for k, v in c.items() if abs(v) >= 0.005}, core=core, hs="".join(str(lv) for _, lv in hs[i]),
                           **({"pd": [round(float(x), 4) for x in Pd[i]]} if hm and hm["validation"]["use"] and hs[i] else {})))
    ok = [s for s in stocks if s["tv"] * 1e8 >= MIN_TV]
    ri = FEATURE_KEYS.index("ret")
    lv = {s["code"]: {"ret": int(s["sig"][ri])} for s in stocks}
    rank_l = sorted(ok, key=lambda s: -s["p"][0]); rank_s = sorted(ok, key=lambda s: -s["p"][2])
    # 預設排除今天漲停（盤後多半買不到）／跌停（平盤下不能空、常借不到券）
    top_long = [s["code"] for s in rank_l if lv[s["code"]]["ret"] != 1][:TOP]
    top_short = [s["code"] for s in rank_s if lv[s["code"]]["ret"] != 4][:TOP]
    top_long_all = [s["code"] for s in rank_l[:TOP]]
    top_short_all = [s["code"] for s in rank_s[:TOP]]
    v = model["validation"]
    out = dict(version=1, date=last_day, generated=TW_NOW.strftime("%Y-%m-%d %H:%M"),
               model=dict(built=model["built"], start=model["start"], end=model["end"], split=model["split"], n=model["n"], days=model["days"],
                          stocks=model["stocks"], min_n=model["min_n"], base=model["base"],
                          features=model["features"], signals=model["signals"],
                          val=dict(days=v["days"], n=v["n"], base_up=v["base_up"], base_down=v["base_down"], auc_up=v["auc_up"], auc_down=v["auc_down"],
                                   logloss=v["logloss"], logloss_base=v["logloss_base"],
                                   **{side: {k: v["top15"][side][k] for k in ("hit", "base", "pred", "r1", "oc_net", "oc_win", "gap1", "bottom_hit", "limit_today")}
                                      for side in ("long", "short", "long_all", "short_all")}),
                          **({"hourly": dict(start=hm["start"], end=hm["end"], n=hm["n"], days=hm["days"], features=hm["features"], signals=hm["signals"],
                                             val=hm["validation"])} if hm else {})),
               min_tv=MIN_TV / 1e8, sig_keys=FEATURE_KEYS, hs_keys=HKEYS_ALL, top_long=top_long, top_short=top_short, top_long_all=top_long_all, top_short_all=top_short_all, stocks=stocks)
    os.makedirs(os.path.dirname(os.path.abspath(OUT)), exist_ok=True)
    json.dump(out, open(OUT, "w", encoding="utf-8"), ensure_ascii=False, separators=(",", ":"), default=float)
    print(OUT, last_day, len(stocks), "檔", os.path.getsize(OUT), "bytes")
    for c in top_long[:5]:
        s = next(x for x in stocks if x["code"] == c); print("多", c, s["name"], s["p"])
    for c in top_short[:5]:
        s = next(x for x in stocks if x["code"] == c); print("空", c, s["name"], s["p"])


if __name__ == "__main__":
    main()
