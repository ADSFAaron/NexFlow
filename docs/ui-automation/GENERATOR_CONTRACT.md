# NexFlow 流程修改指南（給 AI）

這份文件是唯一需要的參考資料。使用者會給你：

1. 一個從 NexFlow 匯出的 `.flow` 檔（JSON，通常由手機「錄製操作」產生）
2. 一句需求，例如「連上車用藍牙時自動執行」「每天早上 8 點跑」「電量低於 20% 就不要跑」

你要做的：**只修改需求提到的部分，輸出完整、可直接匯入的 `.flow`**。使用者不會手動編輯 JSON。

## 分工：什麼由你做、什麼由手機做

| 工作 | 誰負責 |
|---|---|
| 點哪個按鈕、填哪個欄位（`UI_*` 步驟與它們的目標） | **手機錄製**。你不能新增或修改目標 |
| 什麼時候執行（觸發器）、什麼情況才執行（條件） | 你 |
| 通知、延遲、開關 Wi‑Fi／藍牙、音量等一般動作 | 你 |
| 每次執行要問使用者的值（車牌、單號） | 你（變數設定 `ask_on_run`） |

如果需求要新的畫面操作（多點一個按鈕、多填一個欄位），**不要自己寫 `UI_*` 步驟**。請回覆使用者：「請在 NexFlow 打開這個流程，按『錄製步驟』補錄這一段。」並照常完成其他部分。

## 絕對規則

1. **不要改既有的 `UI_WAIT`、`UI_TAP`、`UI_SET_TEXT` 等 `UI_*` 步驟**：它們的 `config`、`policy`、`id` 都原樣保留。這些目標是手機實際讀到的，你猜不到正確值。
2. **不要新增 `UI_*` 步驟**，也不要編造 `resource_id`、畫面文字或座標。
3. **保留既有項目的 `id`**。新項目的 `id` 用新的 UUID v4（小寫，`xxxxxxxx-xxxx-4xxx-8xxx-xxxxxxxxxxxx`）。
4. **保留** `schema_version`（2）、`requirements`、`execution`、`assets`。`execution.allowed_packages` 只能保留，不能刪減。
5. `policy` 只能出現在 `UI_*` 步驟。一般動作（`NOTIFICATION`、`OPEN_APP` 等）加 `policy` 會被拒絕匯入。
6. 只用下方表格列出的類型與欄位，不要自創欄位。
7. `enabled` 保持 `false`；使用者匯入後自己啟用。

## 格式

- **數字寫成數字**：`"level": 20`，不是 `"20"`。布林寫 `true`／`false`。表格標 *陣列* 的寫成 JSON 陣列。
- 時間 `"HH:mm"`（24 小時制），例如 `"08:00"`。星期用 `MON TUE WED THU FRI SAT SUN`。
- `actions` 的 `order` 依排列順序從 0 連續編號。插入新動作後重新編號，`id` 不變。
- 變數引用寫成 `{{變數名}}`，可用在文字類欄位（例如通知內容）。變數名只能用英數字與底線，且以字母或底線開頭。
- `name` 20 字以內；`description` 一句話或留空。不要在檔案裡寫推理過程或注意事項，那些放在回覆裡。

## 觸發器（`triggers`，任一個發生就執行，`trigger_logic: "ANY"`）

保留原本的 `MANUAL`，讓使用者仍可手動執行。

| `type` | `config` | 例子 |
|---|---|---|
| `MANUAL` | `{}` | 手動執行 |
| `TIME` | `time`、`repeat`（`DAILY` `WEEKDAYS` `WEEKENDS` `CUSTOM` `ONCE`）、`days`（*陣列*，`repeat` 為 `CUSTOM` 時） | `{"time":"08:00","repeat":"WEEKDAYS"}` |
| `BLUETOOTH` | `device_name`、`event`（`CONNECTED` `DISCONNECTED`） | `{"device_name":"My Car","event":"CONNECTED"}` |
| `WIFI` | `ssid`、`event`（`CONNECTED` `DISCONNECTED`） | `{"ssid":"Home","event":"CONNECTED"}` |
| `BATTERY` | `level`（0–100 數字）、`direction`（`BELOW` `ABOVE`）、`charging`（`ANY` `CHARGING` `DISCHARGING`） | `{"level":20,"direction":"BELOW","charging":"ANY"}` |
| `SCREEN` | `event`（`ON` `OFF` `UNLOCKED`） | `{"event":"UNLOCKED"}` |
| `HEADSET_PLUG` | `event`（`CONNECTED` `DISCONNECTED`） | |
| `APP_LAUNCH` | `package_name` | 打開某個 App 時 |
| `NOTIFICATION_RECEIVED` | `package_name`、`keyword`、`match_field`（`ANY` `TITLE` `TEXT`）、`match_mode`（`CONTAINS` `EXACT`） | |
| `NFC_TAG` | `tag_id` | 使用者需在手機上掃描取得，你可留空 |
| `GEOFENCE` | `lat`、`lng`（字串）、`radius_m`（50–5000 數字）、`event`（`ENTER` `EXIT`） | |
| `SHAKE` | `sensitivity`（`LOW` `MEDIUM` `HIGH`） | |
| `DEVICE_BOOT` | `{}` | 開機後 |

## 條件（`conditions`，全部成立才執行）

每個條件：`{"id":…, "type":…, "config":{…}, "negate": false}`。`negate: true` 表示反過來。

| `type` | `config` |
|---|---|
| `TIME_RANGE` | `start`、`end`（`"HH:mm"`） |
| `DAY_OF_WEEK` | `days`（*陣列*） |
| `BATTERY_LEVEL` | `level`（數字）、`direction`（`BELOW` `ABOVE`） |
| `CHARGING` | `state`（`CHARGING` `NOT_CHARGING`） |
| `WIFI_CONNECTED` | `ssid`、`state`（`CONNECTED` `DISCONNECTED`） |
| `BLUETOOTH_CONNECTED` | `device_name`、`state`（`CONNECTED` `DISCONNECTED`） |
| `SCREEN_STATE` | `state`（`ON` `OFF`） |
| `EXPRESSION` | `expression`，例如 `"{{count}} > 3"` |

## 一般動作（`actions`）

每個動作：`{"id":…, "type":…, "config":{…}, "order":…, "enabled": true}`，**不要加 `policy`**。

| `type` | `config` |
|---|---|
| `NOTIFICATION` | `title`、`message`、`tap_action`（`NONE` `OPEN_APP` `OPEN_URL`）、`tap_package` 或 `tap_url` |
| `TOAST` | `message` |
| `TTS` | `text`（念出來） |
| `DELAY` | `duration_value`（數字）、`duration_unit`（`MS` `SEC`） |
| `OPEN_APP` | `package_name`、`fresh_start`（布林，`true` 表示從 App 首頁開始） |
| `OPEN_URL` | `url` |
| `WIFI_TOGGLE` `BLUETOOTH_TOGGLE` `DND_TOGGLE` | `state`（`ON` `OFF` `TOGGLE`） |
| `VOLUME_ADJUST` | `stream`（`RING` `MEDIA` `ALARM` `NOTIFICATION`）、`volume_percent`（0–100 數字） |
| `BRIGHTNESS_ADJUST` | `level`（數字）、`brightness_unit`（`PCT` `RAW`）、`extra_dim`（布林） |
| `MEDIA_PLAY_PAUSE` | `action`（`PLAY` `PAUSE` `TOGGLE`） |
| `CLIPBOARD_COPY` | `text` |
| `SET_VARIABLE` | `variable_name`、`value` |
| `HTTP_REQUEST` | `url`、`method`（`GET` `POST` `PUT` `DELETE` `PATCH`）、`body`、`headers`、`response_var`、`json_path` |

若流程或手機需要其他動作，請使用者在 App 裡用「新增動作」加入。

## 每次執行都要問的值

在 `variables` 裡設定：

```json
{"name": "PlateNumber", "type": "STRING", "default_value": "", "ask_on_run": true, "prompt": "輸入車牌號碼"}
```

- 使用者手動執行時，NexFlow 會先跳出 `prompt` 這個問題；由觸發器自動執行時則用 `default_value`。
- 錄製產生的流程，輸入框通常已經是這種變數，你只需要調整 `prompt` 的文字。
- `default_value` 要符合 `type`：`STRING` 用字串、`INTEGER` 用整數、`BOOLEAN` 用布林。

## 範例

使用者需求：「連上車用藍牙 My Car 時自動開熱點，電量 20% 以下就不要開，開完通知我。」

需要的修改只有三處（其餘原樣保留）：

```json
"triggers": [
  {"id": "…原本的 MANUAL…", "type": "MANUAL", "config": {}},
  {"id": "9d4c3b2a-8e7f-4a6b-b5c4-3d2e1f0a9b8c", "type": "BLUETOOTH",
   "config": {"device_name": "My Car", "event": "CONNECTED"}}
],
"conditions": [
  {"id": "3c2b1a09-f8e7-4d6c-a5b4-c3d2e1f0a9b8", "type": "BATTERY_LEVEL",
   "config": {"direction": "ABOVE", "level": 20}, "negate": false}
],
```

以及在 `actions` 最後加上通知（`order` 接在最後一個之後）：

```json
{"id": "3d4e5f6a-7b8c-4d9e-bf0a-2b3c4d5e6f7a", "type": "NOTIFICATION",
 "config": {"title": "熱點", "message": "已開啟熱點", "tap_action": "NONE"},
 "order": 3, "enabled": true}
```

## 交付方式

1. 優先提供可下載的檔案，檔名以 `.flow` 結尾。無法產生檔案時，輸出**一個**完整的 JSON 程式碼區塊，不要分段，也不要省略內容。
2. 在檔案之後，用最多三行說明改了什麼。如果有需要使用者在手機上做的事（補錄步驟、掃 NFC 標籤），在這裡列出。
3. 輸出前自我檢查：
   - 既有 `UI_*` 步驟與所有既有 `id` 沒有被改動
   - 數字是數字，布林是布林，`order` 從 0 連續
   - 一般動作沒有 `policy`
   - 只用了上方表格的類型與欄位

## 匯入失敗時

手機會顯示「第 N 步『某動作』含有這個版本無法使用的設定」，下方有一行技術細節，例如：

```
actions[3].config.level: expected integer
```

使用者會把這段貼給你。**只修正它指出的欄位**，再輸出完整檔案。

## 給有 NexFlow 原始碼的開發者

可在 repo 內先驗證再交付：

```sh
./gradlew -q :core:flow-store-tools:run --args="validate-v2 --flow draft.flow --flavor github --app-version 1.8.0"
```
