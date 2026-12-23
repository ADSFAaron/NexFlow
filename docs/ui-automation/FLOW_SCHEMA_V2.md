# Flow schema v2

這份文件對應 Flow v2（`schema_version: 2`，錄製出來的畫面操作步驟）的契約。流程只有一種檔案：`.flow`（JSON），由檔案裡的 `schema_version` 決定是 v1 還是 v2。GitHub 版能儲存、匯入並執行 v2；Play 版沒有畫面操作的執行器，遇到 v2 檔會明說不支援。公開 Flow Store 仍只收 v1。JVM 工具可產生 v2 JSON Schema，欄位型別與動作參數由同一組 Kotlin 序列化定義和 catalog 產生。

- [JSON Schema](flow-schema-v2.json)
- [欄位與行為規格](NexFlow_Android_Agent_Implementation_Plan.md#4-單一-flow-v2-契約與格式切換)
- [實作和驗收紀錄](IMPLEMENTATION_STATUS.md)
- [已綁定的 UI_TAP 範例](../../core/flow-schema/src/test/resources/flows/v2-ui-tap.flow)
- [待綁定的 UI_TAP 範例](../../core/flow-schema/src/test/resources/flows/v2-ui-tap-needs-binding.flow)

## 產生及驗證 JSON Schema

在 NexFlow repo 執行下列指令，CLI 會將 JSON Schema 輸出到 stdout。不同 catalog 可用 `--catalog FILE` 指定。

```sh
./gradlew -q :core:flow-store-tools:run --args=schema-v2
```

Schema 使用 JSON Schema Draft 2020-12。結構檢查涵蓋根欄位、設定型別、動作名稱及定位器和 predicate 的 `kind`。跨欄位規則由 NexFlow 的 JVM 驗證器檢查，包括允許的 package、座標範圍、待綁定狀態和各步驟所需的能力。

## 封裝與版本

- `schema_version` 為整數 `2`。每條 Flow 都有 `requirements`、`execution`。`source` 可提供來源。
- `requirements` 記錄最低 App 版本、可執行的 flavor 和能力。最低版本由格式及使用的步驟推導。需要新 UI 能力的流程只支援 `github`。
- `execution.ui_session` 為 `AUTO`。佇列預設等候 30 秒，單次執行預設 300 秒，人工暫停預設 30 分鐘後到期。這些只用於含「需要找畫面元件」步驟的流程；其他流程直接執行，沒有佇列、逾時與暫停控制。所有觸及的目標 package 都須列在 `allowed_packages`。
- 圖片比對（`IMAGE` locator）與隨流程攜帶圖片素材的 `.flowpack` 已移除，不再有 `assets` 欄位。舊匯出檔裡的 `"assets": []` 仍可讀；非空的 `assets` 會被拒絕。

## 診斷包（只匯出）

`.nexdiag.zip` 是給外部 AI 讀的執行診斷，App 只寫出、不匯入。內有一份 `manifest.json`：`format` 為 `nexflow`，`version` 為整數 `1`，`kind` 為 `nexdiag`。`files` 列出其餘每個檔案的 `path`、位元組 `size`、小寫十六進位 `sha256` 與 `mime`。

| 必備檔案 | 可附加檔案 |
| --- | --- |
| `flow.json`、`run.json`、`steps.jsonl` | `screenshots/` 圖片、`nodes/` JSON |

`flow_path` 為 `"flow.json"`（凍結當下的流程，依其 `schema_version` 解讀）。JSONL 的 MIME 為 `application/x-ndjson`，每筆資料是 JSON object。ZIP 最多 200 個檔案且解壓總量最多 50 MiB。檢查指令：

```sh
./gradlew -q :core:flow-store-tools:run --args="verify-evidence --archive run.nexdiag.zip"
```

## 步驟與定位

- `config` 保存動作參數。Boolean、整數與陣列使用 JSON 原生型別。`policy` 保存前後條件、步驟逾時、穩定時間、重試及證據規則。省略 `UI_ASSERT` 的穩定時間時使用 0。
- 目標包含 `primary` 和依序查詢的 `alternatives`。locator 的 `kind` 為 `NODE`、`OCR` 或 `POINT`，各備援使用同一個 package 和 window。
- `UI_TAP` 和 `UI_GESTURE` 另有**純座標模式**，對應 1.x 的模擬點擊與滑動，讓舊流程升級後行為不變。`config` 改帶 `x`／`y`（點擊）或 `x1`／`y1`／`x2`／`y2`（滑動）與選填的 `duration`，全部是字串、可用 `{{變數}}`。只要出現任一座標鍵（值可以空白）就是這個模式：不能同時帶 `target`、`gesture` 或 `policy`，能力只有 `ui.gestures`。它不確認目前是哪個畫面，所以不需要 `allowed_packages`，也不排隊等畫面、沒有執行逾時。
- `POINT` 和手勢須有同視窗的 `screen_guard`。可用節點或文字辨識目前畫面。絕對像素帶來源尺寸和旋轉，內容座標使用 0–1 的比值。
- `origin.binding_status` 為 `NEEDS_BINDING` 時可以省略尚未設定的目標。已填的目標仍須合法。校正前的流程匯入後須停用。檔案內容只在匯入時檢查；執行時不做整條流程的預檢，流程跑到第一個待綁定步驟才停止並記錄該步驟。一般動作（非 `UI_*`、`TEXT_TRANSFORM`）帶 `policy` 會在匯入時被拒絕。
