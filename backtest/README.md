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

全體結果見 [results/summary.md](results/summary.md)。僅供研究，不構成投資建議。
