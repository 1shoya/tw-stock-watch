# 台股觀測站

自己用的台股 Android App：自選股、盤中報價、日 K 線與均線。原創程式碼，不含任何廣告或追蹤 SDK。

## 下載

到 [Releases](../../releases/latest) 下載 `TwStockWatch.apk`，在手機上允許「安裝不明來源的 App」後安裝。

## 目前功能（第一階段）

- 自選股清單，盤中（週一到週五 09:00–13:30）每 15 秒自動更新，紅漲綠跌
- 用代號或名稱搜尋所有上市、上櫃股票與 ETF
- 個股頁：3 個月／6 個月／1 年日 K 線，MA5／MA20／MA60、成交量，點擊或拖曳查看單日數字
- 區間摘要：區間高低點、均線排列、量能倍數
- FinMind token（選填）用 Android Keystore 的 AES-256-GCM 加密保存，不進任何備份

## 資料來源

| 用途 | 來源 |
| --- | --- |
| 股票清單 | 臺灣證券交易所 OpenAPI、證券櫃檯買賣中心 OpenAPI |
| 盤中報價 | 證交所基本市況報導（MIS） |
| 日 K 線 | FinMind；上市股票備援用證交所個股日成交資訊 |

## 安全設計

- 只要求網路權限
- `allowBackup=false`，資料擷取規則排除所有雲端備份與裝置轉移
- 只允許 HTTPS
- 每個主機的請求有間隔限制並退避重試，避免被公開 API 封鎖

## 建置

推送到 `main` 時 GitHub Actions 會自動編譯並發布到 Releases。若設定下列 repository secrets，就會用正式金鑰簽章，否則用測試簽章：
`SIGNING_KEYSTORE_BASE64`、`SIGNING_STORE_PASSWORD`、`SIGNING_KEY_ALIAS`、`SIGNING_KEY_PASSWORD`。

## 接下來

1. 條件式警示通知（價格、漲跌幅、爆量、均線交叉），只在開盤時段檢查
2. 基本面與籌碼：本益比、月營收、三大法人、集保股權分散
3. AI 盤後摘要（使用自己的 Gemini 或 Claude 金鑰）

本 App 只整理公開資訊，不構成投資建議。
