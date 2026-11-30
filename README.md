# 台股觀測站

自己用的台股 Android App：自選股、盤中報價、日 K 線與均線。原創程式碼，不含任何廣告或追蹤 SDK。

## 下載

到 [Releases](../../releases/latest) 下載 `TwStockWatch.apk`，在手機上允許「安裝不明來源的 App」後安裝。

## 目前功能

- 📰 情報：證交所／櫃買重大訊息與新聞，AI 標重要度、利多利空、查證標籤，重複報導自動合併；每日 AI 簡報
- ⭐ 自選股：盤中每 15 秒更新，每檔附評分、支撐與壓力
- 個股頁：K 線與 MA、KD／MACD／RSI、🌡️ 溫度、綜合評分、AI「適不適合買」、價格提醒、籌碼、財報與 EPS 推估、問 AI
- 📐 型態雷達：杯柄、上升／下降／對稱三角、W 底、M 頭（含關鍵價、目標價與圖上輔助線）、RS 百分位、Minervini 趨勢樣板 8 項、帶量突破、量縮拉回、波動收斂；強勢股清單與族群 RS 排名
- 💼 持股：損益、集中度、停利停損、定期定額紀錄與提醒、「定期定額 vs 等跌再買」回測、紀律筆記
- 🎯 選股：AI 依類股與長中短期挑股，以及型態雷達掃描
- 背景提醒：鬧鐘音效與語音、收盤後型態通知；加密備份與還原；簡易／完整模式
- 金鑰（FinMind、Gemini、Claude）用 Android Keystore 的 AES-256-GCM 加密保存，不進任何備份

## 資料來源

| 用途 | 來源 |
| --- | --- |
| 股票清單 | 臺灣證券交易所 OpenAPI、證券櫃檯買賣中心 OpenAPI |
| 盤中報價 | 證交所基本市況報導（MIS） |
| 日 K 線 | FinMind；上市股票備援用證交所個股日成交資訊 |
| 借券、資產負債表、現金流量表 | FinMind 免費資料 |
| 集保千張大戶 | 集保結算所開放資料（每週累積） |
| 指數與期貨 | 證交所 MIS、期交所 MIS |
| RS 歷史收盤 | 證交所每日收盤行情（MI_INDEX）、櫃買中心上櫃股票行情 |

## 安全設計

- 只要求網路權限
- `allowBackup=false`，資料擷取規則排除所有雲端備份與裝置轉移
- 只允許 HTTPS
- 每個主機的請求有間隔限制並退避重試，避免被公開 API 封鎖

## 建置

推送到 `main` 時 GitHub Actions 會自動編譯並發布到 Releases。若設定下列 repository secrets，就會用正式金鑰簽章，否則用測試簽章：
`SIGNING_KEYSTORE_BASE64`、`SIGNING_STORE_PASSWORD`、`SIGNING_KEY_ALIAS`、`SIGNING_KEY_PASSWORD`。

本 App 只整理公開資訊，不構成投資建議。
