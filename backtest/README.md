# 技術型態回測

比較 19 種常見型態／技術指標方法在台股（台灣50 新舊成分股，71 檔）的勝率、平均報酬、回撤，並替每檔個股挑出最適合的方法。

```bash
pip install pandas numpy yfinance
python backtest/fetch_data.py      # 下載 2015 起的還原權息日 K → backtest/data/prices.csv.gz
python backtest/run_backtest.py    # 跑回測 → backtest/results/raw.pkl
python backtest/report.py          # 整理 → results/summary.md、by_stock.csv、report.json
```

- 方法定義與進出場、停損停利規則：`strategies.py`（W底、杯柄、三角收斂移植自 App 的 `Patterns.kt`）
- 成本：手續費 0.1425%×2、證交稅 0.3%；訊號收盤確認、隔天開盤進場；開盤漲停視為買不到；同日碰停損停利視為停損
- 個股推薦：至少 5 筆、期望值往全體同方法平均收斂（樣本少時避免挑到運氣好的方法），且 2016～2020 與 2021～ 兩段平均都 > 0
- 限制：股票池為人工整理、已下市股票 Yahoo 無資料，仍有部分存活者偏差；未計滑價與跌停賣不掉

## 全部上市櫃（App 內建資料用這組）

```bash
python backtest/fetch_all.py && python backtest/fetch_retry.py   # 股票清單 all_stocks.json，BT_FETCH_START=2005-01-01
BT_SET=all BT_START=2007-01-01 BT_SPLIT=2017-01-01 python backtest/run_backtest.py
BT_SET=all BT_START=2007-01-01 BT_SPLIT=2017-01-01 python backtest/report.py
BT_SET=all python backtest/export_app.py                             # → app/src/main/assets/playbook.json
```

- `python backtest/fetch_shares.py` 抓目前上市櫃公司的已發行股數（shares.json）；只納入**仍上市櫃且已發行股數 ≥ 5 萬張**的 1,563 檔（已下市、轉興櫃、小型股排除）
- 2007 起約 19 年；較晚上市的從上市後第 6 個交易日起
- 資料斷點修正：單日還原收盤變動超過漲跌停 +1% 視為減資或資料錯誤，把之前的價格等比例接起來
- 推薦門檻 10 筆；期望值先往同產業同方法、再往全體同方法收斂
- 排除已下市股票代表結果有存活者偏差，會偏樂觀

全體結果見 [results_all/summary.md](results_all/summary.md)（台灣50 版本在 [results/summary.md](results/summary.md)）。僅供研究，不構成投資建議。
