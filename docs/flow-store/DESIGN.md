# Flow Store 設計文件

> 這份是 Flow Store 的**定案設計**。實作中遇到和這裡不一致的地方，先改這份文件、寫明原因，再改程式。
> 追蹤：GitHub Project [NexFlow Flow Store](https://github.com/users/ADSFAaron/projects/5)；各 Phase 的父 issue 見文末。

## 目標

自己從零組流程太慢。開一個公開 repo [`ADSFAaron/nexflow-flow-store`](https://github.com/ADSFAaron/nexflow-flow-store)
放現成的流程，任何人都能投稿；NexFlow 在 App 內瀏覽、安裝、更新、還原。

**威脅模型**：商店流程的作者不是執行它的人。流程裡外部可控的資料（`trigger.body`、`trigger.text`、
`trigger.sender`、HTTP 回應⋯）由陌生人決定。每一條規則都要能回答「如果作者有惡意會怎樣」。

---

## 進度

每完成一個 sub-issue 就更新這裡，讓接手的人（或壓縮過記憶的 Claude）知道停在哪。

| 項目 | 狀態 | 分支／備註 |
|---|---|---|
| 1.7.1 執行期安全底線（速率限制、捷徑 intent 字面值等） | 完成，已發版 | 1.7.1 起；目前 GitHub 1.7.3、Play 1.7.2 |
| P1 #13 schema error 不存檔 | 完成 | `feat/flow-store-p1`；validator 分 ERROR／WARNING，見 P1 段落 |
| P1 #14 ID 相同發新 UUID | 完成 | 含 MDR；ID 格式不符 UUID 改列 STRICT（只有商店擋） |
| P1 #15 未知類型 warning | 完成 | `UNKNOWN_TRIGGER_TYPE`／`UNKNOWN_ACTION_TYPE`／`NOT_IN_THIS_BUILD`，.flow 與 .mdr 都套用 |
| P1 #16 `FlowConfigValidator` | 完成 | `com.nexflow.validation`；`validate(flow)` 對未知／此 flavor 隱藏的類型報錯（匯入只警告） |
| P1 #17 `PersonalFields`／`SensitiveSinks` | 完成 | 合併成 `core/flow-schema` 的 `FieldPolicy`（PERSONAL／SINKS／NEUTRAL，依 key 名稱分類） |
| P1 #18 `flow-catalog.json` | 完成 | 模型 `FlowCatalog`（core/flow-schema）；`FlowCatalogTest` 產生／比對；`since` baseline 定為 1.7.1，不重設（見 P1 段落） |
| P1 #19 `flow-store-tools` CLI | 完成 | 規則在 `StoreValidator`；檔案格式見「商店的檔案格式」；`./gradlew :core:flow-store-tools:installDist` 產生執行檔 |
| P2 CLI 補強 | 完成 | `validate --json/--format github`（含 dry run）、featured／maintainers／official、商店網站頁面（取代每個資料夾的 README） |
| P2 store#2–#8 商店 repo 內容 | 上線 | 2026-12-03 publish 成功：6 個官方流程、簽章的 `index.json`＋`.sig`、商店網站。Ruleset、Environment、App、金鑰都已設定。store#2、#4、#6–#8 已關 |
| P2 store#3、#5 手動驗證 | 待做 | #3：壞 PR 被擋、fork PR 收得到留言、排程失敗開 issue；#5：實際投稿一次、injection 不被執行（和 P5 一起驗） |
| Flow v2 錄製（非商店） | 已合併 | [#43](https://github.com/ADSFAaron/NexFlow/pull/43)：Room 用掉 v6、v7。v2 起初只在 uitest debug build；[#59](https://github.com/ADSFAaron/NexFlow/pull/59) 起 GitHub 版都能儲存與匯入，[#61](https://github.com/ADSFAaron/NexFlow/pull/61) 收斂成單一 `.flow`，Play 版不收 v2。對商店的影響見「Flow v2（錄製流程）與商店」 |
| P3a #21 `store_installs`（Room v7 → v8） | 完成 | `StoreInstallEntity`／`StoreInstallDao`；migration 1→8 在 api30 通過。install 的 repository 跟安裝流程一起做（#24） |
| P3a #22 `NetworkModule`＋`FlowStoreClient` | 完成 | Ed25519 用 Tink（`subtle.Ed25519Verify`）；快取在 `filesDir/flow_store/<網址 hash>/`；`StoreListing` 處理版本／flavor 與語系 |
| P3b #23–#29 畫面、安裝、遮蔽、字串 | 完成（#46、#47、#48 已合併，實機驗證過） | 列表、詳情、安裝器；`setup` 欄位可標 `optional`（留白沿用作者的值，詳情頁與商店網站都標「選填」）；安裝後流程名稱與描述換成使用者 App 語言的商店文字；安裝後返回回到商店列表；機密值遮蔽（`store_installs.secret_ids`，v8 尚未發版所以直接加欄）；刪除時一併刪變數（復原會補回安裝紀錄）；debug 版 `dev_store_url`／`dev_store_key.pem`；`store-compat.yml`；列表、離線、詳情各 8 張截圖。**下架橫幅屬於 P4**，P3b 沒有這個 UI，截圖也未含。機密值只遮 4 字元以上，更短的值不遮 |
| P4 #30–#34 更新、還原、下架 | 完成（#51 已合併；尚未實機驗證） | 更新只在開商店時；改過的流程不覆寫；流程內容有改就先停用（原為「風險變多才停用」）；還原可來回；下架檢查只在 MainActivity 前景、每 6 小時一次，不在 Application.onCreate。DB v9。更新畫面只顯示版本號，更新說明等商店 issue #14 |
| P5 #35–#37 匯出到商店（投稿精靈） | 程式完成，PR 待合併；**尚未實機投稿**（和商店 #5 一起驗） | 流程頁溢出選單「投稿到商店」；三步：個資欄位 → 標題／說明／代號／標籤 → 本機檢查與輸出。輸出是投稿包 `{flow, meta}`，複製到剪貼簿並開啟預填代號與語言的商店表單，或存成檔案 |
| P7 #44 錄製流程上架 | 完成 | 分四個 PR：①格式與檢查（`ScreenTexts`、CLI）②App 安裝、更新、詳情頁警告 ③投稿精靈，打開入口 ④商店 repo。四個都已合併，商店開始收這種流程。實機驗收見「P7」的「驗收紀錄」 |
| P6 #38 | 未開始 | |

---

## 已決定的事

### 流程內容

| 項目 | 決定 |
|---|---|
| 安裝時要填的值 | 用 `setup`，**整欄由使用者填** |
| 機密值 | `secret: true` 的值在 UI、匯出、送給 AI、執行紀錄、錯誤訊息裡一律遮蔽或清掉；AI 修改流程時不得覆寫。存放維持 Room，不另外加密 |
| 高風險動作 | 座標模式的 UI_TAP／UI_GESTURE、LAUNCH_SHORTCUT 可以上架，但座標、intent、package 一律在 setup 由使用者填 |
| 畫面步驟（2026-12-26） | 可以上架，**可以操作系統設定**，觸發器不限制；兩者都在安裝前警告，不禁止。規則見「P7」 |
| 全域變數 | 只能用自己宣告的，安裝時改名為 `g:store_<slug 轉底線>[_<n>]__<name>` |
| 外傳資料 | 外部可控的變數只能放進 HTTP 的 body 與 header。URL 要嘛寫死為 https 加固定 host，要嘛整欄由使用者填 |
| 個資 key 能不能放 `{{變數}}` | 一律不行，**不開例外**，所以「自動回覆給寄件者」這類流程不能上架 |

### 安裝與維護

| 項目 | 決定 |
|---|---|
| 重複安裝 | 可以。每一份各自有安裝紀錄，全域變數前綴加序號 `_<n>` |
| 更新 | **只在打開商店時檢查**，不做背景檢查。新版改了流程做的事就先停用；可一鍵還原前一版 |
| 下架（revoked） | MainActivity 進入前景時檢查，每 6 小時最多一次。惡意的自動停用並通知，壞掉的只通知 |
| 刪除流程 | 確認對話框預設勾選「一併刪除它建立的變數」；還有別的流程在用時不顯示這個選項 |

### 審核與營運

| 項目 | 決定 |
|---|---|
| 審核 | CI ＋ 維護者核准。Ruleset 的 bypass **只給維護者本人帳號**，Actions 與 App 都不能繞過 |
| 投稿 | 三條路：PR；issue 表單由**私人 GitHub App** 開 PR（GITHUB_TOKEN 開的 PR 不會觸發 workflow）；App 內匯出 |
| 作者 | 從 GitHub 帳號自動判定。改別人的流程由維護者核准並通知原作者 |
| 語言 | 至少一種，App 依 fallback 順序顯示並標註原文語言 |
| 檢舉 | **只用 GitHub issue**，不提供 email（見「風險」） |
| 留言與評分 | 先不做 |
| 授權 | 商店內容 CC0-1.0 |

### 技術

| 項目 | 決定 |
|---|---|
| 驗證器 | Kotlin CLI（`core/flow-store-tools`），重用 NexFlow 的程式碼，CI 與 App 用同一套規則 |
| `min_app_version` | 由 catalog 的 `since` 自動算出 |
| 相容性 | NexFlow CI 加一個不擋 PR 的 `store-compat` job |
| 網址 | 2.0 起讀 `https://adsfaaron.github.io/nexflow-flow-store/v2/`；根路徑繼續供 1.x 使用。**repo 與 GitHub 帳號 `ADSFAaron` 永遠不改名**（帳號名是 Pages 網址的一部分），不設備援來源 |
| 完整性 | sha256 ＋ Ed25519 簽章；簽章用 `production` Environment 的 secret，要人工核准。App 內建 current 與 next 兩把公鑰供輪替 |
| 速率限制 | 1.7.1 起套用在**所有**流程：每個流程每分鐘 SMS 5、撥號 5、HTTP 60。超過時略過那一步並記入紀錄，每個流程每小時最多通知一次，不停用（`SlidingWindowRateLimiter`） |

### 範圍與介面

| 項目 | 決定 |
|---|---|
| 入口 | 流程頁的 FAB 選單 |
| 分類 | `flows/<slug>/` 平鋪，用 `tags` 分類（前期流程少，不做目錄分類） |
| AI 整合 | P6：AI 助手先搜尋商店再產生流程 |

### 刻意不做、接受的風險（不是遺漏）

- 不做背景更新檢查：使用者沒開 App 的期間，被下架的惡意流程會繼續跑，直到下次開 App。
- 不設備援下載來源：連不到 GitHub Pages 的地區用不了商店。
- 不做留言、評分、下載數：沒有後端。
- secret 不另外加密：手機被 root 或實體取得時可讀到。雲端備份已排除 DB。
- 只有一位維護者：維護者不在的期間沒有人能下架。
- 簽章金鑰外洩後，舊版 App 在更新前仍會信任那把 key。

### 風險（待確認）

- 只用 GitHub 檢舉，沒有帳號的使用者無法檢舉。Play 的 UGC 政策要求 App 內檢舉管道，**P3 上架前要再確認是否合規**；不夠就補一個免帳號的管道。

---

## 和執行期規則的關係（1.7.1 已上線的部分）

商店的規則大多在 CLI 靜態檢查；執行期只保留少數「不管流程從哪來都要擋」的底線。設計 setup 與安裝時要遵守：

- **`ActionPolicy.LITERAL_ONLY_KEYS`**（目前是 LAUNCH_SHORTCUT 的 `intent_uri`、NOTIFICATION 的 `tap_shortcut_uri`）
  在執行期**不能含任何 `{{變數}}`**，連全域變數也不行。所以 setup 值**必須在安裝時直接寫進 config 成為字面值**，
  不能用「把 setup 值存成變數、config 用 `{{…}}` 參照」的方式實作。
- 執行期**不追蹤污染來源**（taint）。「外部變數不能流進哪些欄位」完全由 P1 CLI 的 `validate` 擋在投稿階段。
- 「開啟 App」的 `package_name` 執行期允許 `{{trigger.package}}`；商店端是否允許由 `PersonalFields` 規則決定（目前列為個資 key → 不允許變數）。

---

## 可以直接用的既有程式碼

| 用途 | 位置 |
|---|---|
| 匯入 | `ImportViewModel`、`FlowJsonMapper.toDomain(forceDisabled = true)` |
| 權限 | `FlowPermissionChecker`、`FlowsViewModel.toggleEnabled` 的權限提醒 |
| config 驗證 | `FlowDraftMapper.validateConfig`、`AiCatalog.*` |
| 填值 UI | `ConfigDialog`（`ConfigDialog.kt`） |
| 判斷 activity 是否對外公開 | `AppShortcutQuery.kt` |
| 變數代換 | `FlowInterpreter.interpolateAction`，所有 config 值都會代換 |
| 外部可控的變數 | `TriggerVariables`（`trigger.body`、`text`、`title`、`sender`、`number` 等），以及 HTTP 回應 |
| 變數名稱規則 | `^[a-zA-Z_][a-zA-Z0-9_]*$`（`FlowSchemaValidator.kt`）——不能有 `.` 或 `-` |
| FileProvider 開放範圍 | 只有 `cache/flow_exports/` |
| 雲端備份 | 已排除 `nexflow.db` 與 `nexflow_ai.xml` |
| Room | version 7，全部 AutoMigration（v6、v7 是錄製功能 #43 加的）；`store_installs` 用 v8 |
| HTTP | Ktor `HttpClient`，目前在 `ExecutionModule` |

---

## 各 Phase 設計

依賴：P1 → P2、P1 → P3 → P4、P3 → P5、P3 → P6、P3＋P5 → P7。P3 要等 1.7.1 發版之後（已滿足）。

實作順序（2026-12-05 定）：P3a 讀取與驗證 → P3b 畫面與安裝 → 發版 → P4 → P5 → P6 → P7。
每段一個 PR，CI 通過後 squash 合併。Play 的 UGC 問題（見「風險（待確認）」）暫不處理，發版前再決定。

### P1（NexFlow）：修匯入，建立共用工具 — [#12](https://github.com/ADSFAaron/NexFlow/issues/12)

**修匯入**
- 有 schema error 就不存檔（#13）。
  - **實作時的修正**：`FlowSchemaValidator` 的規則分成 ERROR 與 WARNING，只有 ERROR 擋匯入。App 自己的編輯器
    做得出來的情況（沒有觸發器或動作、名稱 > 100 字、描述 > 2000 字、變數名稱不符 `^[a-zA-Z_][a-zA-Z0-9_]*$`）
    是 WARNING，否則使用者自己匯出的流程會匯不回來。商店 CLI 要比匯入嚴格，所有 WARNING 都當錯誤處理。
  - 第三級 STRICT：裝置上無害、只有商店要擋的問題。目前是「ID 不是 UUID」——MacroDroid 匯入的流程與項目 ID
    是數字，項目又存在流程那一列的 JSON 裡，任何唯一字串都能用。匯入完全忽略 STRICT，CLI 當錯誤。
- 流程 ID 和既有的相同時發新 UUID，避免 REPLACE 觸發 CASCADE 刪掉執行紀錄（#14）。
- 未知類型與 flavor 隱藏的類型要出 warning（#15）。

**共用元件**
- `FlowConfigValidator`：從 `FlowDraftMapper` 抽出來（#16）。
- `PersonalFields`：ssid、lat/lng、number、contact、sender、tag_id、device_name、path、x/y、package_name、intent_uri、image、headers。
  `SensitiveSinks`：taint 檢查用的 sink 清單（#17）。
  - **實作**：兩份清單合成 `core/flow-schema` 的 `FieldPolicy`，放在純 JVM 模組讓 CLI 直接用。key 在每個步驟裡意思都一樣，
    所以依名稱分類成 PERSONAL、SINKS、NEUTRAL（一個 key 可以同時是 PERSONAL 與 SINK，例如 `number`）。
    `FieldPolicyTest` 走過所有編輯器，出現沒分類的 key、或清單裡有已不存在的 key 都會失敗。
  - **和「外傳資料」那條決定的對齊**：`headers` 在個資清單裡（常放 API token），而個資 key 一律不能放變數，
    所以「外部變數只能進 HTTP body 與 header」實際上是**只能進 body**。外部變數仍可進 NEUTRAL 欄位
    （例如通知文字、簡訊內容），因為收件對象（`number`）與網址本身已由 PERSONAL／SINKS 規則鎖住。
  - **`expression` 不是 sink**（#19 實作時改的）：用 IF 判斷簡訊或通知內容是最常見的寫法，外部資料進到條件式
    最多只能決定走作者寫好的哪一條分支，擋掉反而讓大部分實用流程上不了架。

**`docs/flow-catalog.json`**（golden 檔，#18）
- 內容：key、允許值、範圍、是否為個資或 sink、flavor、`since`。
- `since` 的 baseline 是「第一個帶有商店功能的版本」，到 P3 時再決定。
  - **P3 決定（2026-12-05）：維持 1.7.1，不重設**。線上 index 已用 1.7.1 算出 `min_app_version`；1.8.0 以前的 App
    根本沒有商店，所以比較舊的下限不會讓任何人裝到不能跑的流程。之後新增的項目照常由產生器填當時的版本。

**`core/flow-store-tools` CLI**（#19）
- 子命令：`validate`、`review`、`dry-run`、`build-index`、`from-export`。
- `validate` 檢查：
  - schema 與 catalog 都要符合，**triggers、conditions、actions 三種都檢查**（目前 `FlowDraftMapper` 只檢查 trigger 與 action；catalog 要涵蓋 `ConditionConfig`）。
  - 個資 key 要嘛為空、要嘛在 setup 裡，而且不能放任何變數。
  - taint 與 URL 規則照上面的決定；URL 規則套用在 HTTP_REQUEST 的 `url`、OPEN_URL 的 `url`、NOTIFICATION 的 `tap_url`。
  - host 不能是 localhost、私有 IP 或 link-local（`network_security_config` 允許 localhost 明文，等於能打裝置上其他 App 的本機服務）。
  - **host 只收標準寫法**（#95 補上）：路徑之前的整段不可含變數、帳號或反斜線；網域只收 ASCII（國際網域用 `xn--`），
    IPv4 只收四段十進位。原因：各家解析器對其他寫法的讀法不同，檢查到的 host 可能不是實際連線的 host。
    靜態檢查看不出一個公開網域實際解析到哪個 IP，這部分只靠 https 憑證把關。
  - **固定選項（下拉選單、開關）不可填變數**（#95）：否則審核的人看不出這一步會做什麼。
  - **同一類步驟的 id 不可重複**（#95）：setup 用 id 指定步驟，重複時會讓另一步跳過檢查。
  - **要寫入哪個變數必須寫死**（`variable_name`、`response_var` 不可含 `{{`）：taint 與全域變數規則讀的是字面值，
    執行時才拼出來的名稱會寫到別的變數。
  - 只能讀寫自己宣告的 `g:` 變數。
  - slug 格式 `^[a-z0-9-]{3,50}$`，不能改名，**被下架的 slug 永遠不能再用**。
  - 至少一種語言；改了 `flow.json` 就要遞增 `version`。
  - REPEAT 次數 ≤ 100，REGEX 長度有上限（執行期上限是 500 字元）。
  - 算出 `min_app_version` 與 flavor，列出高風險動作。
- **審核摘要**（`review`）：列出每個流程的觸發器與篩選、條件、每一步的完整設定、變數與安裝時填寫的欄位。
  直接讀檔案，不靠 dry-run（dry-run 只走到一個分支）。`validate --format github --base` 在 workflow 裡會把**有改動**的流程
  寫進 job summary，商店 workflow 不用改。內容全是投稿者寫的，所以一律放在 code block 裡，反引號與看不見的字元寫成跳脫碼。
- 轉換邏輯放在 `core/flow-schema`，P5 也會用。

### 商店的檔案格式（P1 #19 定案，P2–P5 共用）

模型在 `core/flow-schema` 的 `StoreFormat.kt`，CLI 與 App 共用。

**`flows/<slug>/flow.json`**：就是一般的 `.flow` 匯出檔（`FlowJson`），所以 App 的匯出可以直接變成投稿。
被 setup 接管的欄位在這裡**留空字串**。

**`flows/<slug>/meta.json`**（人寫，CI 驗證）
```json
{
  "slug": "silent-at-night",
  "version": 3,
  "languages": {
    "en":    { "title": "Silent at night", "description": "…" },
    "zh-TW": { "title": "晚上自動靜音",    "description": "…" }
  },
  "tags": ["sleep", "sound"],
  "setup": [
    {
      "id": "home_wifi",
      "target": { "kind": "trigger", "item": "<trigger 的 id>", "key": "ssid" },
      "label": { "en": "Your home Wi-Fi name", "zh-TW": "家裡的 Wi-Fi 名稱" },
      "secret": false
    }
  ]
}
```
- `slug` 必須等於資料夾名稱。`version` 是正整數，`flow.json` 或 `meta.json` 有改就要比 base 大。
- `languages` 至少一種，`title` 不可空白。語言代碼用 App 支援的 `en`／`zh-TW`／`zh-CN`／`ja`。
- `setup[].target.kind` 是 `trigger`／`condition`／`action`，`item` 是該步驟的 id，`key` 是 config key；
  每個 target 只能被一個 setup 接管，`label` 至少要有 `languages` 裡的每一種語言。
- **畫面文字的 setup**：`"target": { "kind": "screen_text", "item": "", "key": "<這個 setup 的 id>" }`。
  `flow.json` 裡要填的位置寫成 `{{setup.<id>}}`，同一個 id 可以出現在多處。佔位符必須是**整個值**，不能夾在文字中間；
  佔位符與 setup 必須一一對應。它不是執行期變數：安裝時就換成字面值，執行時看不到。
- `tested_on`：`{ "language": "zh-TW", "android": "16", "brand": "…" }`，作者測試時的環境。流程含畫面步驟時 `language` 必填，
  因為畫面上的文字跟著手機語言走；`android` 與 `brand` 選填。
- `changelog`（選填）：語言代碼 → 這一版改了什麼，純文字，每種語言最多 500 字，語言要在 `languages` 裡。只寫和上一版的差異，不是歷史紀錄。
  `version` 比 base 高時必填，而且每種語言都不能和 base 的一樣：更新會換掉使用者手機上正在跑的流程，要讓人看得懂再決定。
  它跟著 bundle 走、不進 index（只有要更新時才用得到）；不認得它的舊版 App 會略過。
- **作者不寫在 meta.json**：由 CI 依 PR 作者判定、寫進 index。

**`revoked.json`**
```json
{ "revoked": [ { "slug": "x", "reason": "malicious", "date": "2026-11-09", "note": "…" } ] }
```
`reason` 是 `malicious`（App 自動停用）或 `broken`（只通知）。
下架＝同一個 PR 裡加進 `revoked.json` **並刪掉** `flows/<slug>/`；`validate --base` 只允許這種刪除，而資料夾留著的話 slug 規則會擋。

**`featured.json`**：`{ "featured": ["slug", …] }`，依序列在最前面；只能列 `flows/` 裡有的。
**`maintainers.json`**：`{ "maintainers": ["ADSFAaron"] }`，作者在這份名單裡的流程，index 標 `official: true`。

**資料夾裡只能有 `meta.json` 與 `flow.json`。** 給人看的說明不放 repo（CI 要 commit 回受保護的 master 就得有 bypass），
改由 `build-index` 同時產生商店網站：`index.html` 與 `flows/<slug>.html`，所有投稿者寫的字都 HTML escape，CSP 不允許任何 script。

**`index.json`**（`build-index` 產生，publish 時簽章）
```json
{
  "index_version": 2,
  "generated_at": "2026-11-09T00:00:00Z",
  "flows": [
    {
      "slug": "…", "version": 3, "author": "…", "official": false, "languages": { … }, "tags": [ … ],
      "min_app_version": "1.8.0", "flavors": ["github", "play"],
      "risks": ["HTTP_REQUEST"], "setup_count": 1,
      "bundle": "bundles/silent-at-night-3.json", "sha256": "…"
    }
  ],
  "revoked": [ … ],
  "featured": [ "slug", … ]
}
```
- `author` 是**第一個把 `flows/<slug>/meta.json` commit 進 master 的 GitHub 帳號**（publish.yml 用 API 查）。
  issue 投稿由 App 開 PR，但 commit 的 author 設成投稿者的 noreply 信箱，所以算投稿者的。
- `bundle` 是 `{ "meta": …, "flow": … }` 合併成一個檔，App 一次下載一個檔、比一次 sha256。
- `min_app_version` 取流程用到的每個步驟與 key 在 catalog 裡 `since` 的最大值；`flavors` 是所有步驟的交集。
- `risks` 列出流程用到的高風險動作：SEND_SMS、CALL_PHONE、HTTP_REQUEST、LAUNCH_SHORTCUT、
  UI_TAP、UI_LONG_PRESS、UI_SET_TEXT、UI_SET_CHECKED、UI_GESTURE、WRITE_FILE、SET_WALLPAPER、
  OPEN_URL（網址可以帶出流程手上的任何內容）。

**外部可控的變數（taint 來源）**：`{{trigger.*}}`、HTTP_REQUEST 的 `response_var` 與 `__http_status__`，
以及值引用到上述任一者的 SET_VARIABLE 目標（反覆傳遞到不再變動為止）；
選項含上述任一者的 SHOW_MENU，其結果 `__menu_choice__` 也算。這些變數不能出現在 `FieldPolicy.SINKS` 的欄位。

### P2（商店 repo）— [nexflow-flow-store#1](https://github.com/ADSFAaron/nexflow-flow-store/issues/1)

**目錄結構**
```
flows/<slug>/{flow.json, meta.json}          （說明頁由 build-index 產生在 Pages，不放 repo）
revoked.json, featured.json, maintainers.json（決定誰的流程算 official）
keys/{current.pub, next.pub}
README(.zh-TW).md, CONTRIBUTING.md, MODERATION.md, SECURITY.md, MAINTAINING.md, LICENSE(CC0-1.0)
.github/workflows/{validate.yml, report-validate.yml(workflow_run), publish.yml, submission.yml}
.github/actions/flow-store-tools/（建 CLI 的 composite action）, .github/scripts/（讀不可信資料的 Python）
.github/nexflow-tools.ref（publish 用的 NexFlow 固定 SHA）
.github/ISSUE_TEMPLATE/{submit-flow.yml, report-flow.yml, config.yml}, PULL_REQUEST_TEMPLATE.md, CODEOWNERS
```

- **CLI 版本**：投稿、PR 驗證與發布都用 `.github/nexflow-tools.ref` 裡固定的 SHA，改它要走 PR；repo 變數 `NEXFLOW_REF` 只影響每週的相容性檢查。
- **issue 投稿**接受兩種貼上內容：一般 `.flow` 匯出檔（表單填 slug／語言／標題，跑 `from-export`），或 P5 的投稿包 `{meta, flow}`。

- **`validate.yml`**：`pull_request` ＋ 每週排程。checkout NexFlow `master` 跑 CLI，權限唯讀、沒有 secret。結果寫進 job summary 與 annotation。每週排程失敗時（通常是 App 改了 catalog）自動開 issue 並加入 Project。
- **`report-validate.yml`**：`workflow_run` 觸發，在 PR 留言、@ 原作者。前一個 workflow 的產出只當 JSON 讀，絕不執行。
- **`publish.yml`**：固定 SHA 的 CLI `build-index` → `production` Environment 人工核准 → `openssl pkeyutl -rawin` 簽章 → 部署 Pages → smoke test（驗簽章與 sha256）。
- **`submission.yml`**：issue 內文只透過環境變數傳入，偵測到個資就回覆警告。用私人 GitHub App token 開 PR（只有 contents 與 pull-requests 寫入權，**不能有 `workflows` 或 administration 權限**）；token 外洩最多只能開垃圾 PR，Ruleset 擋住合併。
- **保護**：Ruleset 要求 PR、CI 通過、CODEOWNERS 核准，bypass 只給維護者本人；CODEOWNERS 涵蓋 `.github/` 與 `flows/`；帳號用 passkey 或 2FA。
- **金鑰**：Ed25519 私鑰離線備份；App 內建 current 與 next 兩把公鑰。
- **文件**：
  - PR 範本：有沒有實機測過、能在哪個 flavor 跑、有沒有個資、同意 CC0、**擁有這個流程的權利**（不可照抄他牌 App 的範本）。
  - `MODERATION.md`：禁止內容、處理時限、再犯處置、下架 SOP。
  - `SECURITY.md`：private vulnerability reporting；**私鑰外洩 SOP**：改用 next key 簽章、立刻發一版 App、移除外洩公鑰並補上新的 next key；寫明舊版 App 在更新前仍信任外洩的 key。
- **初始內容**：6 個範例流程。

### Flow v2（錄製流程）與商店

錄製功能（#43）帶進了 Flow v2（`schema_version: 2`、UI_* 步驟、typed config）。對商店的影響：

- **2.0 起商店只有 v2**：`flow.json`、bundle 是 schema 2，`index_version` 是 2。App 只收這個版本；
  兩個版本的商店同時發布：根路徑是 1.x 讀的 v1（`flows/`），`v2/` 是 2.0 讀的（`v2/flows/`），
  所以 2.0 發布前就能測，1.9.0 也不受影響。`revoked.json` 兩邊共用；2.0 發布後投稿改收到 `v2/flows/`，
  v1 只再處理撤下。
- **座標模式的 `UI_TAP`／`UI_GESTURE`** 和以前的模擬點擊、滑動同一待遇：高風險，座標列為個資。
- **需要找畫面元件的步驟**依「P7」的規則收；`source` 與動作的 `origin` 仍一律拒絕（只有作者自己用得到）。
- **App 端的防護**：bundle 的 flow 用 `FlowSerializer.decode` 解析；解不開、或含此 build 不支援的類型，
  列表與詳情顯示「此版本無法使用」，不提供安裝。

### P3（NexFlow）：瀏覽、安裝、檢舉 — [#20](https://github.com/ADSFAaron/NexFlow/issues/20)

分兩段：**P3a**（#21、#22）讀取、驗證與資料表，沒有畫面；**P3b**（#23–#29）畫面、安裝、遮蔽與字串。

- **Room v8 `store_installs`**（原訂 v6，但 v6、v7 已被錄製功能用掉）：`flow_id`（PK，FK CASCADE）、`slug`、`install_seq`、`version`、`setup_values`、
  `content_fingerprint`（setup 欄位遮蔽後計算）、`previous_flow_json`、`installed_at`、`revoked_handled`。slug 不設唯一。
- **Client**：先把 `HttpClient` 從 `ExecutionModule` 拆到 `NetworkModule`。ETag 快取；index ≤ 1 MB、單一流程 ≤ 256 KB。
  Ed25519 驗證（minSdk 30 沒內建；**決定用 Tink**，Android 官方安全文件推薦的加密庫，簽章是 openssl `-rawin` 的 64-byte raw 格式）。
  bundle 路徑只接受 `bundles/<slug>-<version>.json`；快取依商店網址分開，debug 版指向測試 fork 時不會碰到正式商店的重放下限。比對 sha256；`generated_at` 只能往前；
  `index_version` 比 App 新時提示更新 App。
- **UI**：FAB 選單入口；列表（精選、搜尋、tag、已安裝／有更新）；詳情（純文字描述、風險摘要、需要的權限、official 標章、
  setup 表單沿用 `ConfigDialog` 且 secret 遮蔽、檢舉開 GitHub issue 表單並預填 slug 與版本）。
- **安裝**：已裝過先確認「要再裝一份嗎」→ 驗證 → 發新流程 ID → 全域變數加前綴與序號 → setup 值寫成字面值 →
  `forceDisabled` 存檔 → 寫入 `store_installs`。
- **刪除流程**：依前面的決定處理全域變數。
- **secret 遮蔽**：一般匯出、送給 AI、執行紀錄、`error_message`（例如 HTTP 失敗時印出的 URL）；AI 修改流程時 secret 保留原值。
- **其他**：debug 版可覆寫商店網址；`store-compat.yml`；四語字串與截圖。

### P4（NexFlow）：更新、還原、下架 — [#30](https://github.com/ADSFAaron/NexFlow/issues/30)

- **更新（打開商店時檢查）**
  - 沒改過的流程：用 `@Update` 寫回原本那一列（保留執行紀錄），重新套用**流程目前的** setup 值，存下 `previous_flow_json`；
    （P7 才真的做到；之前用的是安裝時的紀錄，會蓋掉使用者後來改的值。清空、含變數、或同一答案的多處不一致時，當成改過的流程來問）
    觸發器、條件、步驟或變數有任何改動就先停用、請使用者確認；只改名稱、說明、標籤不停用。
    不逐項判斷「有沒有變危險」：換網址、把別的值送進請求、拿掉條件，都能在步驟類型不變下讓流程做更多事。
  - 改過的流程：讓使用者選另存新副本或保留。
- **還原**：流程頁選單「復原商店更新」，復原後變成「重新套用商店更新」；只有從商店更新過的流程才有。選單不寫版本號，因為「第 1 版」會被看成舊的 v1 流程格式。
- **下架**：MainActivity 進入前景時檢查（不放 `Application.onCreate`，背景觸發器啟動 process 也會跑到那裡），
  每 6 小時最多一次。惡意：停用＋通知＋橫幅；壞掉：只通知。

### P5（NexFlow）：匯出到商店 — [#35](https://github.com/ADSFAaron/NexFlow/issues/35)

- 精靈：偵測個資欄位並預設改成 setup、token 類標 secret → 填 metadata → 本機先驗證一次。
- 輸出：投稿包複製到剪貼簿並開啟 issue 表單，或存成檔案。

**實作**
- **核心**（`core/flow-schema` 的 `StoreExport`）：`candidates(export)` 列出每個個資值（步驟、key、目前的值、預設是否 secret）；`fromExport(…, choices)` 依 `Choice(moveToSetup, secret)` 轉換，沒指定的用預設，所以 CLI 的 `from-export` 行為不變。
- **驗證與輸出**（`core/flow-store-tools` 的 `SubmissionBuilder`）：`build` 跑和商店 CI 相同的 `StoreValidator` 與 `DryRun`；`packageText` 輸出 `{flow, meta}`，就是商店表單 Flow 欄位接受的投稿包。App 直接依賴這個模組。本機看不到的只有「slug 是否已被別人用或已下架」，那由 CI 擋。
- **匯出文件**：`FlowExportDocument` 由一般匯出與投稿共用（`ask on run` 的答案清空、商店流程的 secret 遮蔽、只宣告用到的全域變數），所以不會多出一條洩漏路徑。
- **App**：`StoreSubmitViewModel`／`StoreSubmitScreen`，route `flows/{flowId}/submit`；每一步用 `StoreSubmitContent` 無狀態 composable，方便測試與截圖。
- **關掉「由安裝的人填」**：值會留在投稿裡，檢查一定不過（個資 key 只能空白或在 setup），所以不會有人不小心公開自己的值；畫面上直接警告。
- **數字 id → UUID**：MacroDroid 匯入的流程，步驟 id 是數字，商店要求 UUID。`SubmissionBuilder.prepare` 以流程 id 與舊 id 雜湊出固定的 v4 格式 UUID（同一份流程重複投稿得到相同結果）。**要先 `prepare` 再取 `candidates`**：選擇是用步驟 id 對應的，換 id 之後舊選擇會全部對不上（實作時踩到，有專門測試）。
- **表單預填**：GitHub issue 表單的 `title` 參數是 issue 標題，不是表單裡 id 為 `title` 的欄位，所以只預填 `slug` 與 `language`；標題與說明已在投稿包裡。
- **測試**：`SubmissionBuilderTest`（JVM：投稿包通過驗證、不含任何作者的值、秘密可選、保留個資會被拒、數字 id）、`StoreSubmitTest`（Robolectric：真實存下的流程走完三步、各步畫面）、4 個畫面 × 8 種組合的截圖。

### P6（NexFlow）：AI 助手先搜尋商店再產生流程 — [#38](https://github.com/ADSFAaron/NexFlow/issues/38)

### P7（NexFlow ＋ 商店）：錄製流程上架 — [#44](https://github.com/ADSFAaron/NexFlow/issues/44)

**驗收案例**：`docs/ui-automation/examples/wifi-share.recorded.flow`（分享目前連線的 Wi‑Fi）。它錄到的第一個定位是作者家的
Wi‑Fi 名稱，但錄製器也替已連線的那一列記了備用定位「開頭為『已連線』」。上架版拿掉名稱、只留備用定位，所以安裝的人什麼都不用填，
換一個 Wi‑Fi 也能用。任何會擋掉這個案例的規則（例如禁止操作設定）都太粗。

**規則**（`StoreValidator`，本機投稿與商店 CI 相同）

| 項目 | 規則 |
|---|---|
| 可收的步驟 | `UI_TAP`、`UI_LONG_PRESS`、`UI_SET_TEXT`、`UI_SET_CHECKED`、`UI_SCROLL_TO`、`UI_WAIT`、`UI_ASSERT`、`UI_WAIT_FOR_USER`、`UI_GLOBAL_ACTION` |
| 可收的定位 | 只收 `NODE`，視窗限 `APP`／`DIALOG` |
| 不收 | `UI_QUERY`（讀出畫面內容後可以經 HTTP 傳走）、OCR、POINT、`REGION_STABLE`、錄製的手勢、還沒綁定目標的步驟 |
| 禁止操作的 App | 權限授予畫面、套件安裝程式、Play 商店、SystemUI、NexFlow 自己（含後綴版本）。執行器只操作 `allowed_packages` 裡的 App，所以從設定跳到權限授予畫面時也按不下去 |
| `allowed_packages` | 必填，而且要剛好等於流程用到的 App：少了跑不動，多了是審核看不到理由的授權 |
| 觸發器 | 不限制。含手動以外的觸發器時標示「會自己啟動」 |
| `UI_SET_TEXT.text` | taint 的 sink：不能放通知、簡訊、HTTP 回應等外部資料 |
| 定位與等待條件的文字 | 只能是字面值或整個 `{{setup.<id>}}`，不能有其他變數 |

**畫面文字是個資的主要來源**。錄製會把螢幕上的字原樣記下來，裡面可能是聯絡人、Wi‑Fi 名稱、帳號，程式分不出來，所以
`from-export` 與投稿精靈把每段文字列出來，由作者選一種：

1. **公開**：App 介面上的字，例如「分享」。
2. **由安裝的人填**：換成 `{{setup.<id>}}`。
3. **不用這段文字**：刪掉含它的定位，改用剩下的備用定位；純粹用來確認頁面的條件也一併刪。任何一個目標會因此沒有定位可用時，
   不提供這個選項，**絕不會**退回成公開。

`core/flow-schema` 的 `ScreenTexts` 是列舉、填值、替換、移除的唯一入口，CLI、投稿、安裝與更新都用它。`ScreenTextsTest`
會在 schema 的每個文字欄位放入唯一字串，日後新增欄位卻沒有歸類就會失敗。

**安裝**：填值後把 `screen_text` 展開成實際位置（`kind = "action_path"`、步驟 id、JSON pointer）存進既有的 `setup_targets`，
不改 Room schema。`action_path` 只存在於手機上，`meta.json` 不收。
`screen_text` 一律必填（空白的文字找不到東西），沒有人會被問到的佔位符也拒絕安裝。

**投稿精靈**（`StoreSubmitViewModel`、`StoreSubmitTexts`）：第一步除了個資欄位，再列出畫面文字與會公開的 App。
- 每段文字都要作者表態，沒有預設答案。「其餘都公開」放在清單最後，不會套用到標示可能是個資的那幾段，也不會改掉已經回答的。
- 「不用這段文字」要看其他已拿掉的文字重新計算：兩段文字互為備用時，只能拿掉其中一段。
- 商店不管怎麼選都不會收的流程（例如還沒綁定目標的步驟），一開始就說明原因，不讓作者先答完問題。
- 網址可以保留：這種流程的 `OPEN_URL` 多半是步驟本身，但可能帶有識別碼，所以仍要作者確認。
- 最後一步從**做好的投稿包**列出會公開的文字，不是從作者的答案推。
- 商店表單直接貼 `.flow` 的方式不收這種流程：表單沒有地方讓作者逐一決定。

**詳情頁**（`StoreScreenUse`）在安裝前列出：會操作哪些 App、是否操作系統設定、是否會自己啟動、這支手機上找不到的 App、
作者測試的環境、手機語言不同時的提醒。比對用的是**手機**語言而不是 NexFlow 的 App 語言，因為別的 App 顯示的是前者。
主按鈕固定在頁面底部：還有欄位沒填時寫出剩幾項；手機上有一份舊版時是「更新」，另裝一份則是頁面裡單獨的一組。
這支手機跑不了的版本，安裝和更新都不能按。
「安裝者填」的題目一定要作者自己寫，不給預設文字：預設的「Text on screen」會原樣公開，安裝的人看不懂。
安裝的人還沒填時，欄位直接寫出要照哪個 App 的畫面填。
「找不到」只在這裡提示，不列入缺少的權限：沒有桌面圖示的系統 App 受套件可見度限制，查不到不等於沒有。

**驗收紀錄**（2026-12-26～27，Xperia、Android 12、繁體中文，隔離套件 `.uitest` 加本機測試商店）
- 安裝後停用、不用填值；執行 9 步全部成功，約 3.5 秒走到系統身分驗證，驗證後進到分享畫面。測試流程標示的作者環境是 Samsung、Android 16，跟這支不同。
- 更新到多一個「安裝者填」欄位的第 2 版：沒填不能更新；填好後 4 處一起換掉，流程停用，舊紀錄還在。
- 還原成第 1 版、再換回第 2 版：內容、答案與位置都跟著回來；還原後的第 1 版可以執行。
- 故意填對不上的文字（「Share」）：等 20 秒後停在那一步並記錄失敗，沒有按到別的東西。
- 沒開無障礙服務：同樣停下來並記錄原因。
- 使用者在手機上重新錄了一次並走完投稿精靈（沒有送出）：最後列出的公開內容裡沒有自己的 Wi‑Fi 名稱。
- 驗收時覺得投稿精靈和其他頁面不像同一個 App，改用設定頁的分組圓角磚重做三步（見 `docs/ARCHITECTURE.md`「分組頁面與表單」）。
  使用者看過新版後，商店的流程詳情頁也一併改成同一套。
- 使用者執行沒有填 Wi‑Fi 名稱的那一份流程，成功。**沒有測到換連另一個 Wi‑Fi**：現場只有一個網路。
  流程裡沒有任何 Wi‑Fi 名稱，找的是標示「已連線」的那一列，所以預期換網路也能用，但這只是推論。

**接受的風險**
- 無障礙服務開關、裝置管理員、預設 App 等頁面和一般設定同屬設定 App，靜態檢查分不出來。
- 銀行、支付、密碼管理 App 列不完，所以沒有做一份看似完整的黑名單。
- 以上靠三層把關：審核摘要列出操作的 App 與所有公開的畫面文字、維護者人工核准、安裝前警告。
- 畫面文字跟著作者的手機語言、廠牌與 App 版本，換環境可能找不到。流程會停在那一步並回報，不會改按別的東西；不同語言要各自投稿。

### 發布與文件（P3／P4 發版時）

- 新增使用者文件 `docs/FLOW_STORE.md`；更新 CHANGELOG 與四語 `docs/play-release-notes.md`。
- 隱私權政策：App 會從 GitHub Pages 下載公開檔案，不會傳出使用者資料。Data safety 發版時再確認。
- 服務條款：商店流程由第三方提供，不保證能用，安裝與啟用風險由使用者自行承擔。
- CLAUDE.md 陷阱表：repo 與帳號不可改名、GITHUB_TOKEN 開的 PR 不觸發 workflow、變數名不能有 `.` 或 `-`。

---

## 自動化測試策略

| 位置 | 層 | 內容 |
|---|---|---|
| `flow-store-tools` | JVM | `validate` 每條規則各一組好、壞範例：個資、taint、host、全域變數、slug 重用、REPEAT、版本、語言；另測 `from-export` 與 `build-index` |
| `core/flow-schema` | JVM | 解析 index、meta、revoked；`index_version` 比 App 新 |
| app | Robolectric | catalog golden 檔比對；`FlowConfigValidator`；匯入修正；secret 在匯出、AI、紀錄、錯誤訊息都有遮蔽；AI 修改不覆寫 secret |
| app | Robolectric（`ktor-client-mock`） | ETag 304、簽章錯誤、sha256 不符、replay 舊 index、超過大小上限、離線 |
| app | Robolectric（in-memory Room） | 前綴與重複安裝序號；更新後執行紀錄還在；內容有改就停用；還原；惡意下架；刪除時一併刪變數 |
| app | Robolectric Compose | setup 沒填完不能安裝；secret 遮蔽；`ConfigDialog`（dialog 截圖截不到，在這層驗）；檢舉 intent |
| app | 截圖 | 列表、詳情、下架橫幅、匯出精靈，各 8 種組合 |
| app | Instrumented | Migration 7 → 8；Hilt 換掉 `NetworkModule` 從頭跑到尾 |
| 商店 repo | CI | 每次 PR ＋每週排程跑 validate 與 dry-run；publish 後 smoke test |
| 商店 repo | 手動一次 | 投稿 issue 經 App 開 PR 並觸發 validate；injection 內文不被執行；fork 的 PR 也收得到留言 |
| NexFlow | CI（不擋 PR） | `store-compat.yml` |
| — | 手動 | 模擬器＋debug 網址覆寫，走完安裝、重複安裝、更新、還原、下架 |

---

## 追蹤

| Phase | 父 issue | repo |
|---|---|---|
| P1 匯入修正與共用工具 | [#12](https://github.com/ADSFAaron/NexFlow/issues/12)（sub：#13–#19） | NexFlow |
| P2 商店 repo | [nexflow-flow-store#1](https://github.com/ADSFAaron/nexflow-flow-store/issues/1) | nexflow-flow-store |
| P3 瀏覽、安裝、檢舉 | [#20](https://github.com/ADSFAaron/NexFlow/issues/20) | NexFlow |
| P4 更新、還原、下架 | [#30](https://github.com/ADSFAaron/NexFlow/issues/30) | NexFlow |
| P5 匯出到商店 | [#35](https://github.com/ADSFAaron/NexFlow/issues/35) | NexFlow |
| P6 AI 整合 | [#38](https://github.com/ADSFAaron/NexFlow/issues/38) | NexFlow |
| P7 錄製流程（v2）上架 | [#44](https://github.com/ADSFAaron/NexFlow/issues/44) | NexFlow ＋ 商店 |

Project：<https://github.com/users/ADSFAaron/projects/5>。Project 的「Item closed → Done」自動化沒開，
關 issue 後要手動把狀態改成 Done（或到 Project 的 Workflows 打開它）。
