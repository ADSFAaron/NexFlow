# NexFlow 外部生成契約

影片、截圖或操作紀錄可以轉成待校正的 Flow v2。生成工具須讀取同版本的 [Flow v2 契約](FLOW_SCHEMA_V2.md)、[JSON Schema](flow-schema-v2.json) 和 [Flow catalog](../flow-catalog.json)，並核對受測 App 版本與 flavor。交付檔須由 NexFlow CLI 驗證，再在手機上由使用者校正與試跑。

## 生成步驟

1. 記錄操作的 Android package、目標畫面、起訖時間與預期結果。影片未顯示的分支、錯誤畫面、權限和登入狀態列為待確認。
2. 為每個步驟使用穩定的 action ID。記錄實際看到的文字、圖片或裝置回傳的節點資訊。只有裝置證據提供 resource ID 時才填寫。
3. 優先使用 catalog 中語意相同的直接動作。需要畫面定位時，使用具同一 package 與視窗的正、備選定位器。缺少足夠的定位資訊時，將該步驟標為 `origin.binding_status: NEEDS_BINDING`。需要補設定的欄位交由手機編輯器校正。
4. 在 `execution.allowed_packages` 列出流程會使用的目標 App。對 UI 動作提供具體前置條件，並以結果畫面或狀態作為後置條件。影片中的代表性延遲應轉成等待條件；時間只能作為上限。
5. 輸出 schema 2、停用的 Flow、明確的執行需求與變數型別。沒有指定自動觸發時採 `MANUAL`。憑證與現場變數透過使用者設定提供。
6. 沒有素材時交付獨立 `.flow`。有素材時交付 `.flowpack`，素材須有穩定 ID、相對路徑、MIME、SHA-256 及尺寸。
7. 由使用者匯入並檢閱待校正步驟。派送完成與畫面結果驗證在日誌中分開呈現。取消或結果未知時先確認畫面，再決定後續操作。

## 驗證及打包

在 NexFlow repo 執行。將版本、flavor、輸入與輸出改為本次的實際值。

```sh
./gradlew -q :core:flow-store-tools:run --args="validate-v2 --flow draft.flow --flavor github --app-version 1.8.0"
./gradlew -q :core:flow-store-tools:run --args="pack-v2 --flow draft.flow --assets-root . --out draft.flowpack"
./gradlew -q :core:flow-store-tools:run --args="verify-pack --pack draft.flowpack"
```

`validate-v2` 驗證型別、版本、flavor 及跨欄位語意。檢查失敗會以 JSON Pointer 回報欄位。打包及驗證也檢查素材內容與 manifest。測試中的手機功能以 [實作進度](IMPLEMENTATION_STATUS.md) 記錄的已驗收範圍為準。

## 修復步驟

讀取使用者主動提供的診斷資料，比對當次 run 的已凍結 Flow、目標 action ID、結果與可見證據。將修改限制在需要修正的欄位。保留其餘 action ID、來源和原本的執行條件。修復產物須再次通過驗證；由使用者在匯入時檢閱、試跑及決定是否啟用。
