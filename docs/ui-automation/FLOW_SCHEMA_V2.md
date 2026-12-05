# Flow schema v2

這份文件對應 NexFlow 1.8.0 的 Flow v2 開發契約。Android App 與公開 Flow Store 的格式仍是 v1。開發分支的 JVM 工具可產生 v2 JSON Schema，欄位型別與動作參數由同一組 Kotlin 序列化定義和 catalog 產生。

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

Schema 使用 JSON Schema Draft 2020-12。結構檢查涵蓋根欄位、設定型別、動作名稱及定位器和 predicate 的 `kind`。跨欄位規則由 NexFlow 的 JVM 驗證器檢查，包括允許的 package、素材引用、座標範圍、待綁定狀態和各步驟所需的能力。

## 封裝與版本

- `schema_version` 為整數 `2`。每條 Flow 都有 `requirements`、`execution`、`assets`。`source` 可提供示範來源。
- `requirements` 記錄最低 App 版本、可執行的 flavor 和能力。最低版本由格式及使用的步驟推導。需要新 UI 能力的流程只支援 `github`。
- `execution.ui_session` 為 `AUTO`。佇列預設等候 30 秒，單次執行預設 300 秒，人工暫停預設 30 分鐘後到期。所有觸及的目標 package 都須列在 `allowed_packages`。
- 純 `.flow` 的 `assets` 為空陣列。圖片素材使用 `.flowpack`，以 ID、相對路徑、MIME、SHA-256 和尺寸描述。

## ZIP 容器

每種容器都有一份 `manifest.json`。`format` 為 `nexflow`，`version` 為整數 `1`，`kind` 指定用途。`files` 列出其餘每個檔案的 `path`、位元組 `size`、小寫十六進位 `sha256` 與 `mime`。

| kind | 必備檔案 | 可附加檔案 |
| --- | --- | --- |
| `flowpack` | `flow.json` | `assets/` 中所有由 Flow 宣告的靜態圖片 |
| `nexdemo` | `session.json`、`events.jsonl` | `snapshots/` 靜態圖片 |
| `nexdiag` | `flow.json`、`run.json`、`steps.jsonl` | `screenshots/` 圖片、`nodes/` JSON |

含 Flow 的容器使用 `flow_path: "flow.json"`。JSONL 的 MIME 為 `application/x-ndjson`，每筆資料是 JSON object。ZIP 最多 200 個檔案且解壓總量最多 50 MiB。素材的檔案雜湊、MIME 和圖片尺寸須同時符合 manifest 及 Flow。獨立影片附件另有匯出流程。

```sh
./gradlew -q :core:flow-store-tools:run --args="pack-v2 --flow draft.flow --assets-root . --out draft.flowpack"
./gradlew -q :core:flow-store-tools:run --args="verify-pack --pack draft.flowpack"
```

## 步驟與定位

- `config` 保存動作參數。Boolean、整數與陣列使用 JSON 原生型別。`policy` 保存前後條件、步驟逾時、穩定時間、重試及證據規則。省略 `UI_ASSERT` 的穩定時間時使用 0。
- 目標包含 `primary` 和依序查詢的 `alternatives`。locator 的 `kind` 為 `NODE`、`OCR`、`IMAGE` 或 `POINT`，各備援使用同一個 package 和 window。
- `POINT` 和手勢須有同視窗的 `screen_guard`。可用節點、文字或圖片辨識目前畫面。絕對像素帶來源尺寸和旋轉，內容座標使用 0–1 的比值。
- `origin.binding_status` 為 `NEEDS_BINDING` 時可以省略尚未設定的目標。已填的目標仍須合法。校正前的流程匯入後須停用。檔案內容只在匯入時檢查；執行時不做整條流程的預檢，流程跑到第一個待綁定步驟才停止並記錄該步驟。一般動作（非 `UI_*`、`TEXT_TRANSFORM`）帶 `policy` 會在匯入時被拒絕。
