# NexFlow 流程修改指南（給 AI）

這份文件是唯一需要的參考資料。使用者會給你：

1. 一個從 NexFlow 匯出的 `.flow` 檔（JSON，通常由手機「錄製操作」產生）
2. 一句需求，例如「連上車用藍牙時自動執行」「每天早上 8 點跑」「電量低於 20% 就不要跑」

你要做的：**只修改需求提到的部分，輸出完整、可直接匯入的 `.flow`**。使用者不會手動編輯 JSON。

先看一組實際檔案，最快理解格式（兩個檔都由測試產生並驗證過，可以直接匯入）：

- [`examples/wifi-share.recorded.flow`](examples/wifi-share.recorded.flow)：手機錄下的「分享目前的 Wi‑Fi」
- [`examples/wifi-share.edited.flow`](examples/wifi-share.edited.flow)：同一個流程，依需求「拍門口的 NFC 標籤就打開分享畫面，最後提醒我驗證」修改後的樣子。兩個檔案只差一個觸發器和最後一個動作

## 分工：什麼由你做、什麼由手機做

| 工作 | 誰負責 |
|---|---|
| 點哪個按鈕、填哪個欄位（`UI_*` 步驟與它們的目標） | **手機錄製**。你不能新增或修改目標 |
| 什麼時候執行（觸發器）、什麼情況才執行（條件） | 你 |
| 通知、延遲、開關 Wi‑Fi／藍牙、音量等一般動作 | 你 |
| 每次執行要問使用者的值（車牌、單號） | 你（變數設定 `ask_on_run`） |

如果需求要新的畫面操作（多點一個按鈕、多填一個欄位），**不要自己寫 `UI_*` 步驟**。請回覆使用者：「請在 NexFlow 打開這個流程，按『錄製步驟』補錄這一段。」並照常完成其他部分。

## 看懂錄製的流程

回覆使用者前，先用白話說出流程在做什麼（「打開設定 → 網路和網際網路 → 網際網路 → 點已連線的 Wi‑Fi → 分享」），讓使用者確認你理解的是對的。

| 步驟 | 意思 |
|---|---|
| `OPEN_APP`（`fresh_start: true`） | 從首頁開啟 App，讓後面的步驟找得到目標 |
| `UI_WAIT` | 等到 `policy.preconditions` 都成立，例如 App 在前景、某個元素出現。錄製的每個操作前面都有一個 |
| `UI_TAP`、`UI_LONG_PRESS` | 點擊或長按 `config.target` |
| `UI_SET_TEXT` | 在欄位填入 `config.text`，通常是 `{{變數}}` |
| `UI_SET_CHECKED` | 把開關切到 `config.checked`；已經是那個狀態就不動 |

`target` 怎麼找元素（只讀，不要改）：

- `primary` 先試；找不到才依序試 `alternatives`。同一種找法找到好幾個時，執行會停下來，不會亂點。
- `text.mode`：`EXACT` 完全相同，`STARTS_WITH` 開頭相同，`CONTAINS` 含有。
- 例：Wi‑Fi 那一步先找名稱 `HomeWiFi`，找不到就找開頭為「已連線」的那一列，所以換到別的 Wi‑Fi 也能用。這是手機錄製時自動加上的。

插入一般動作的位置：

- 要在畫面操作**之前**做的（調音量、開藍牙）：放在 `OPEN_APP` 前面。
- 要在**完成後**做的（通知、朗讀）：放在最後一個 `UI_*` 之後。
- **不要插在 `UI_WAIT` 和它後面那個操作之間**：那個等待就是在確認下一步要點的東西出現了。
- 畫面步驟本身會等到目標出現，**不需要另外加 `DELAY`**。

## 設計建議

- **畫面步驟需要手機解鎖、亮著**。螢幕鎖著時讀不到畫面，每一步會等到逾時（約 20 秒）後失敗。適合的觸發器是使用者正拿著手機的時候：`MANUAL`、`NFC_TAG`、`SCREEN`（`UNLOCKED`）、`APP_LAUNCH`。使用者要求 `TIME`、`WIFI`、`BLUETOOTH` 這類可能發生在口袋裡的觸發器時，照做，並在回覆中提醒「觸發時手機要是解鎖的」。
- **會接管螢幕**：執行時會開啟 App 並操作畫面。容易重複發生的觸發器（每次解鎖、每次開某個 App）要搭配條件，例如時間範圍或 Wi‑Fi，避免一直打斷使用者。
- **需要人的地方會停在那裡**：指紋、PIN、驗證碼、付款確認由使用者自己完成，流程點到那個畫面就結束。可以在最後加一個 `TOAST` 或 `NOTIFICATION` 提醒使用者接手。
- **含畫面步驟的流程只能在 GitHub 版執行**（`requirements.flavors` 是 `["github"]`），保持原樣即可。
- 一次只做使用者要求的事。不確定時（哪一台藍牙、幾點）先問，不要自己猜一個值。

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
| `NOTIFICATION_RECEIVED` | `package_name`、`keyword`、`match_field`（`ANY` `TITLE` `TEXT`）、`match_mode`（`CONTAINS` `EXACT` `REGEX`） | |
| `NFC_TAG` | `tag_id` | 使用者需在手機上掃描取得，填 `""` 並在回覆中請使用者在 App 裡掃描標籤 |
| `AMBIENT_LIGHT` | `mode`（`BELOW` `ABOVE`）、`threshold_lux`（字串，例如 `"10"`） | 環境變暗時 |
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
