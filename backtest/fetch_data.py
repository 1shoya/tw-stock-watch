"""下載日 K（Yahoo Finance，含還原權息收盤），存成 backtest/data/prices.csv.gz。

用法：python backtest/fetch_data.py [起始日，預設 2015-01-01]
欄位：stock_id,date,open,high,low,close,adj_close,volume
當天盤中尚未收盤的 K 棒會被丟掉，避免用到不完整的資料。
"""
import datetime as dt, os, sys, time
import pandas as pd
import yfinance as yf

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
from universe import UNIVERSE, BENCH

HERE = os.path.dirname(os.path.abspath(__file__))
START = sys.argv[1] if len(sys.argv) > 1 else "2015-01-01"
TW_NOW = dt.datetime.utcnow() + dt.timedelta(hours=8)


def one(code):
    tickers = [code] if code.startswith("^") or code == "0050" and False else [code + ".TW", code + ".TWO"]
    if code.startswith("^"):
        tickers = [code]
    for t in tickers:
        d = yf.download(t, start=START, auto_adjust=False, progress=False)
        if len(d):
            if isinstance(d.columns, pd.MultiIndex):
                d.columns = d.columns.get_level_values(0)
            d = d.reset_index()
            d.columns = [c.lower().replace(" ", "_") for c in d.columns]
            d["date"] = pd.to_datetime(d["date"]).dt.strftime("%Y-%m-%d")
            # 盤中（台北 13:35 前）的今天 K 棒不完整，丟掉
            if TW_NOW.hour * 60 + TW_NOW.minute < 14 * 60:
                d = d[d["date"] < TW_NOW.strftime("%Y-%m-%d")]
            d = d[(d["volume"] > 0) & (d["close"] > 0)]
            d["stock_id"] = code
            return t, d[["stock_id", "date", "open", "high", "low", "close", "adj_close", "volume"]]
    return None, None


def main():
    frames, log = [], []
    for code in list(UNIVERSE) + list(BENCH):
        t, d = one(code)
        if d is None:
            log.append(f"{code} 無資料（可能已下市）")
        else:
            frames.append(d)
            log.append(f"{code} {t} {len(d)} 筆 {d['date'].min()}～{d['date'].max()}")
        print(log[-1], flush=True)
        time.sleep(0.3)
    os.makedirs(os.path.join(HERE, "data"), exist_ok=True)
    pd.concat(frames).to_csv(os.path.join(HERE, "data", "prices.csv.gz"), index=False, compression="gzip")
    open(os.path.join(HERE, "data", "fetch_log.txt"), "w", encoding="utf-8").write("\n".join(log) + "\n")


if __name__ == "__main__":
    main()
