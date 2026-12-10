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

## 明日勝率（App「怎麼玩 → 明日勝率」）

```bash
python backtest/nextday_build.py    # 2007 起日 K → nextday/model.json、results_nextday/summary.md（約 7 分鐘）
python backtest/nextday_hourly.py   # 近 3 年 60 分 K（最近 2 天）加分項驗證 → results_nextday/hourly.md
python backtest/nextday_today.py    # 抓近一年日 K 與近 5 天 60 分 K，輸出今天的 nextday/nextday.json
```

- 每檔每天的線形轉成 15 種訊號（`nextday_features.py`），統計隔天收盤漲／平／跌的比例，用多項式邏輯斯迴歸合起來；2007～2018 訓練、2019 起樣本外驗證，見 [results_nextday/summary.md](results_nextday/summary.md)
- 「漲」＝隔天還原權息收盤 > 今天收盤；排行榜只放近 20 日均成交值 ≥ 3,000 萬，預設排除今天漲停（看空排除跌停）
- 60 分 K 只有近 3 年，驗證沒有穩定改善就只當參考，見 [results_nextday/hourly.md](results_nextday/hourly.md)
- `.github/workflows/nextday.yml` 平日 16:30、19:30（台北）跑 `nextday_today.py`，結果放在 Release `nextday-data`，App 直接下載；每月 1 日重估模型

## 型態雷達驗證（關鍵價、目標價、停損停利、有效期）

```bash
BT_SET=all python backtest/pattern_check.py   # 約 15 分鐘（4 核）→ results_patterns/rows.pkl
python backtest/pattern_report.py             # → results_patterns/summary.md、app.json
```

- W底、杯柄、三角收斂（向上）、M頭（做空，價格取倒數套用 W 底判斷）在收盤第一次突破關鍵價時的：目標價達成率、達成天數、突破後回測關鍵價、達標後的續漲／回落
- 停利（高度×0.3／0.5／0.72／1／不設）× 停損（型態／關鍵價-3%／-8%／-15%）× 最長持有（10～120 日）共 100 組，2007～2016 挑、2017 起樣本外驗證
- App `Patterns.kt` 的 `PATTERN_STATS`（有效期＝前段達標天數的 90% 分位）與「接下來」說明取自 app.json
- 結果見 [results_patterns/summary.md](results_patterns/summary.md)
