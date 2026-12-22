# Play 更新資訊（What's new）

路徑：Play 管理中心 → 發布 → 正式版 → 建立新版本 → 版本資訊，切換到各語言分頁。

- **上限每種語言 500 字元**（中日文一個字算一個字元）。超過會被擋下，不會自動截斷。
- 語言代碼要與商店資訊已啟用的語言一致：`zh-TW` / `en-US` / `ja-JP` / `zh-CN`。
- 這是寫給使用者看的，不是 CHANGELOG。挑「使用者看得到、或需要使用者動手」的事就好；
  完整的技術變更留在 [CHANGELOG.md](../CHANGELOG.md)。

---

# 上架用：1.10.0（草稿，尚未決定要不要上 Play）

Play 上目前是 1.7.2，所以這次要涵蓋 1.7.2 之後的全部變更：1.7.3 的修正、1.9.0 與 1.10.0 的**流程商店**。

**上架前要你決定／確認的事**（我不能代你決定）：

1. **Play 的使用者產生內容（UGC）政策。** 商店讓使用者安裝別人投稿的流程，政策要求 App 內有檢舉管道。目前的檢舉是打開 GitHub 的表單（需要 GitHub 帳號），DESIGN.md 的「風險（待確認）」記著這件事。要嘛確認這樣合規，要嘛補一個免帳號的管道，要嘛 play 版先不放商店。
2. **Data safety。** 商店只**下載**公開檔案、不傳任何使用者資料，這部分我判斷表單不用改。但 1.7.2 之後還多了會送出資料的功能：AI 助手除了 Gemini，現在也能送到 **OpenAI、Anthropic（Claude）、OpenRouter（再轉給模型提供者）**，或 **自訂 OpenAI 相容端點**（流程與對話內容送到使用者指定的伺服器），以及 **AI 語音輸入**（`RECORD_AUDIO`，聲音交給系統語音辨識服務）。請在 Play Console 對照 [PRIVACY.md](../PRIVACY.md) 第 3、4 節與附錄 A.1～A.3 確認。
3. **Gemini API 的使用資格。** Google 的 [Gemini API 附加條款](https://aistudio.google.com/docs/terms)要求使用者年滿 18 歲、用於專業或商業目的，並規定提供給歐洲經濟區、瑞士、英國使用者的 API 用戶端只能用付費方案。NexFlow 讓一般使用者自備金鑰，政策與條款已寫明由使用者自行確認資格；是否還要在 App 內加上限制（例如這些地區預設隱藏 Gemini、只留自訂端點），需要你決定。其他服務也有資格規定（OpenRouter 要求年滿 18 歲，OpenAI 的服務協議適用於企業與開發者，Anthropic 的商業條款寫「不供消費者使用」），同樣目前只靠政策與條款告知。
4. **play 版商店的內容。** 商店目錄裡有些流程用到 play 版沒有的動作（簡訊、撥號等），play 版的列表會標示「這個版本無法使用」並且不能安裝，這是預期行為。

---

## 繁體中文（zh-TW） — 215 字元

```
【新功能】流程商店
• 「流程 → ＋ → 從商店取得」：瀏覽大家投稿的現成流程，看過說明與風險後一鍵安裝（安裝後預設停用）
• 流程有新版時打開商店就能更新；你改過的流程不會被覆蓋，也能一鍵還原上一版
• 可以把自己的流程投稿到商店，個人資料（Wi-Fi 名稱、電話、金鑰）會自動拿掉
• 被判定為惡意的流程會自動停用並通知你

【修正】
• App 更新後，自動化會自己恢復執行
• 匯入格式錯誤的流程檔時會直接拒絕並列出原因
```

---

## English（en-US） — 472 字元

```
NEW: Flow Store
• Flows > + > Get from the store: browse flows shared by others and install in one tap (they start switched off)
• Update from the store; flows you edited are never overwritten, and you can restore the previous version
• Submit your own flows; personal data is removed for you
• Flows reported as malicious are switched off automatically

FIXED
• Automation restarts by itself after an app update
• Malformed flow files are refused, with the reasons listed
```

---

## 日本語（ja-JP） — 297 字元

```
【新機能】フローストア
• 「フロー → ＋ → ストアから入手」：みんなが投稿したフローを閲覧し、内容とリスクを確認してワンタップでインストール（インストール直後は無効）
• 新しいバージョンはストアを開くと更新できます。自分で編集したフローは上書きされず、前のバージョンに戻すこともできます
• 自分のフローを投稿できます。Wi-Fi 名・電話番号・キーなどの個人情報は自動的に取り除かれます
• 悪意があると判断されたフローは自動で無効になり、通知されます

【修正】
• アプリの更新後、自動化が自動で再開されます
• 形式が正しくないフローファイルは取り込まず、理由を一覧で表示します
```

---

## 简体中文（zh-CN） — 216 字元

```
【新功能】流程商店
• “流程 → ＋ → 从商店获取”：浏览大家投稿的现成流程，看过说明与风险后一键安装（安装后默认停用）
• 流程有新版时打开商店就能更新；你改过的流程不会被覆盖，也能一键还原上一版
• 可以把自己的流程投稿到商店，个人资料（Wi-Fi 名称、电话、密钥）会自动去掉
• 被判定为恶意的流程会自动停用并通知你

【修正】
• App 更新后，自动化会自己恢复运行
• 导入格式错误的流程文件时会直接拒绝并列出原因
```

---

# 附註

這份檔案只留「下一次要貼進 Play 的那一版」。舊版文案保留在 git 記錄裡：
`git show 7a01e2d:docs/play-release-notes.md`（1.7.3，尚未上 Play）、
`git show c150b83:docs/play-release-notes.md`（1.7.2，Play 從 1.7.0 直接跳上來的那一版）、
`git show dc484f1:docs/play-release-notes.md`（1.7.0）、
`git show 4054922:docs/play-release-notes.md`（1.6.0）、
`git show d92d940:docs/play-release-notes.md`（1.5.0 + 1.5.1 合併版）、
`git show 618d26b:docs/play-release-notes.md`（1.5.0）。
