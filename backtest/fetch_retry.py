"""補抓 fetch_all.py 沒抓到的股票（多半是被 Yahoo 限流），合併回 prices_all.csv.gz"""
import json, os, time
import pandas as pd
import yfinance as yf
HERE = os.path.dirname(os.path.abspath(__file__))
info = json.load(open(os.path.join(HERE, "all_stocks.json"), encoding="utf-8"))
miss = [c for c in open(os.path.join(HERE, "data", "fetch_all_missing.txt")).read().split() if c]
path = os.path.join(HERE, "data", "prices_all.csv.gz")
old = pd.read_csv(path, dtype={"stock_id": str})
frames, still = [old], []
for c in miss:
    t = c + (".TW" if info[c][1] == "twse" else ".TWO")
    x = None
    for a in range(3):
        try:
            x = yf.download(t, start=os.environ.get("BT_FETCH_START", "2015-01-01"), auto_adjust=False, progress=False); break
        except Exception:
            time.sleep(15)
    if x is None or not len(x):
        still.append(c); continue
    if isinstance(x.columns, pd.MultiIndex):
        x.columns = x.columns.get_level_values(0)
    x = x.reset_index(); x.columns = [str(k).lower().replace(" ", "_") for k in x.columns]
    x["date"] = pd.to_datetime(x["date"]).dt.strftime("%Y-%m-%d")
    x = x[(x["volume"] > 0) & (x["close"] > 0)].dropna(subset=["open", "high", "low", "close", "adj_close"])
    x = x[x["date"] <= old["date"].max()]
    if len(x) < 260:
        still.append(c); continue
    x["stock_id"] = c
    frames.append(x[old.columns])
    time.sleep(1)
pd.concat(frames).to_csv(path, index=False, compression="gzip")
open(os.path.join(HERE, "data", "fetch_all_missing.txt"), "w").write("\n".join(still))
print("added", len(frames) - 1, "still missing", len(still))
