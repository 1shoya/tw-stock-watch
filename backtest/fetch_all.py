"""下載全部上市櫃普通股的日 K（Yahoo，批次）。股票清單在 all_stocks.json（來源：FinMind TaiwanStockInfo）。
輸出 data/prices_all.csv.gz，欄位同 fetch_data.py。用法：python backtest/fetch_all.py"""
import datetime as dt, json, os, time
import pandas as pd
import yfinance as yf

HERE = os.path.dirname(os.path.abspath(__file__))
START = os.environ.get("BT_FETCH_START", "2015-01-01")


def main():
    info = json.load(open(os.path.join(HERE, "all_stocks.json"), encoding="utf-8"))
    info = {k: v for k, v in info.items() if v[2] != "存託憑證"}
    tick = {k: k + (".TW" if v[1] == "twse" else ".TWO") for k, v in info.items()}
    tw_now = dt.datetime.utcnow() + dt.timedelta(hours=8)
    today = tw_now.strftime("%Y-%m-%d")
    frames, missing = [], []
    codes = list(tick)
    for b in range(0, len(codes), 50):
        batch = codes[b:b + 50]
        for attempt in range(3):
            try:
                d = yf.download([tick[c] for c in batch], start=START, auto_adjust=False, progress=False,
                                group_by="ticker", threads=True)
                break
            except Exception as e:
                print("retry", e); time.sleep(10)
        for c in batch:
            t = tick[c]
            try:
                x = d[t].dropna(how="all").reset_index()
            except KeyError:
                missing.append(c); continue
            if not len(x):
                missing.append(c); continue
            x.columns = [str(col).lower().replace(" ", "_") for col in x.columns]
            x["date"] = pd.to_datetime(x["date"]).dt.strftime("%Y-%m-%d")
            if tw_now.hour * 60 + tw_now.minute < 14 * 60:
                x = x[x["date"] < today]
            x = x[(x["volume"] > 0) & (x["close"] > 0)].dropna(subset=["open", "high", "low", "close", "adj_close"])
            if len(x) < 260:
                missing.append(c); continue
            x["stock_id"] = c
            frames.append(x[["stock_id", "date", "open", "high", "low", "close", "adj_close", "volume"]])
        time.sleep(4)
        print(f"{b + len(batch)}/{len(codes)} ok={len(frames)} missing={len(missing)}", flush=True)
    os.makedirs(os.path.join(HERE, "data"), exist_ok=True)
    pd.concat(frames).to_csv(os.path.join(HERE, "data", "prices_all.csv.gz"), index=False, compression="gzip")
    open(os.path.join(HERE, "data", "fetch_all_missing.txt"), "w").write("\n".join(missing))


if __name__ == "__main__":
    main()
