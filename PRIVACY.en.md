# NexFlow Privacy Policy

**Last updated: December 26, 2026**　|　[中文](PRIVACY.md)

This policy explains how the NexFlow Android app (including its widgets and other companion components, "the app") handles data. The app is developed and maintained by "the NexFlow maintainers" ("we", "us"). Its source code is public on [GitHub](https://github.com/ADSFAaron/NexFlow).

The policy has two parts. **Sections 1–10 are principles that do not change with features.** **Appendix A covers each feature in detail.** When we add a feature, we add rows to Appendix A and to the tables in Sections 3, 4 and 5, and notify you as described in Section 9.

If this English version and the Chinese version differ, the Chinese version prevails, without affecting any mandatory rights you have under the law where you live.

---

## 1. Core principles

1. **No accounts, no servers of ours.** The app has no account system, and we run no server that receives data from the app. We **cannot see** your flows, run logs, AI conversations or anything else you enter in the app.
2. **Stored on your device by default.** Flow settings, run logs and AI conversations are kept in the app's private storage on your device (see Section 5).
3. **No tracking, no selling.** The app contains no advertising, analytics, tracking or crash-reporting SDKs and does not use the advertising ID. We do not sell, rent or share any data for advertising.
4. **Data leaves your device only in the cases listed in Section 3**, and almost always because of your settings or an action you take.
5. **New transfers are disclosed first.** If we ever add a feature that sends data off the device, or start processing data on a server we control, we will update this policy **before** the feature ships and notify you as described in Section 9. Analytics or crash reporting, if ever offered, will always be **opt-in** and off by default.

## 2. Terms used

- **Flow**: an automation rule made of triggers, conditions and actions.
- **Third-party flow**: a flow you did not create yourself, such as one installed from the Flow Store or a `.flow` file someone shared with you.
- **External content**: text decided by someone else, such as the body of an SMS you receive, notification text or an HTTP response.

## 3. When data leaves your device

| Case | Sent to | What is sent | Triggered by | How to stop | Details |
|---|---|---|---|---|---|
| AI assistant | The AI service you choose: Google Gemini, OpenAI, Anthropic (Claude), OpenRouter, or an OpenAI-compatible service you configure | What you type, the conversation, attached images, the flow you ask it to edit, app and shortcut lookups | You sending a message | Clear the key and endpoint in the AI settings | [A.1](#a1-ai-assistant) |
| Voice input | The device's system speech recognition service (usually Google) | Your voice | You tapping the microphone | Don't use voice input | [A.2](#a2-voice-input-and-system-services) |
| Flow Store | GitHub Pages | Ordinary file download requests containing none of your data | Opening the store; if you have store flows installed, opening the app checks the revocation list | Don't use the store and remove store flows | [A.3](#a3-flow-store) |
| Submissions and reports | GitHub (**public**) | What you paste and type, and your GitHub username | You submitting on GitHub | Don't submit | [A.4](#a4-submissions-and-reports) |
| Flow actions | The destination set in the flow | Whatever the flow is set to send, e.g. HTTP requests, SMS, calls, opening URLs, sharing | Flows you enable | Disable or delete the flow | [A.5](#a5-flow-actions-and-external-content) |
| Geofences | Google Play services location APIs | Processed by Google's location services | You enabling a flow with a geofence | Disable the flow or revoke location permission | [A.2](#a2-voice-input-and-system-services) |
| Sharing into a flow | Nowhere by itself (the flow you then pick decides) | Text, a link or a picture another app shared (a picture is kept only until that run ends) | You choosing NexFlow in the share menu and tapping a flow | Disable or remove the flows that use sharing | [A.5](#a5-flow-actions-and-external-content) |
| Sharing or exporting a flow | The app or location you pick | The flow's contents | You exporting or sharing | Don't export | [A.6](#a6-export-sharing-and-import) |
| Backing up all flows | The location you pick in the system's save screen (e.g. Google Drive) | Flows, global variables, store install records, wallpaper images | You using "Back up all flows" | Don't back up | [A.6](#a6-export-sharing-and-import) |
| Opening external links | That website (GitHub, the AI services' key pages, Google Play, etc.) | An ordinary browser request | You tapping a link | Don't tap it | — |
| Update check | GitHub build: GitHub (`api.github.com`); Google Play build: Google Play | An ordinary request for the latest version number, with none of your data | Opening the app (at most once every 24 hours), or you tapping "Check for updates" | Turn off "About → Check for updates automatically" | [A.8](#a8-update-check) |
| "About" screen | GitHub (`avatars.githubusercontent.com`) | An ordinary request for the developer avatar | Opening the About screen | Don't open it | — |
| System backup and device transfer | Your Google account backup, or your new device | Settings and files not excluded (see Section 5) | Android | Backup options in system settings | — |

Every network request lets the receiver see your IP address and the time of the request. Android's networking components also add standard headers automatically, such as a User-Agent containing your Android version and device model. The receiver handles these records under its own policy; we do not get them.

## 4. Permissions

The app asks for a permission only when you build a flow that needs it or use the related feature. You can revoke any permission in Android settings at any time; the related features then stop working.

**Permissions differ by distribution channel.** The Google Play version does not include the SMS, phone or `WRITE_SECURE_SETTINGS` permissions, and the related triggers and actions are not available there. Items marked "GitHub version" below exist only in the version downloaded from GitHub.

| Permission | Used for | Data handling |
|---|---|---|
| Accessibility service | App-launch trigger; screenshot, simulated tap and swipe actions; recording your actions and running screen steps (GitHub build) | See [A.7](#a7-accessibility-service) |
| Notification access | Notification trigger | Reads notification titles and text to match the conditions you set |
| Location (precise, background) | Geofence trigger; reading the Wi-Fi network name | Used to tell when you enter or leave places you choose. The app keeps no location history |
| Microphone | Voice input in the AI assistant | See [A.2](#a2-voice-input-and-system-services) |
| Receive and send SMS (GitHub version) | SMS trigger; send-SMS action | Matches incoming SMS and sends the messages you set |
| Phone state, make calls (GitHub version) | Incoming-call trigger; call action | Gets the incoming number and calls the number you set |
| NFC | NFC tag trigger | Reads the tag ID |
| Bluetooth, Wi-Fi state | Related triggers and toggle actions | Reads connection state and device or network names |
| Modify system settings, Do Not Disturb, `WRITE_SECURE_SETTINGS` (GitHub version, granted via ADB) | Brightness, Do Not Disturb, airplane mode and similar actions | Only makes the changes you set |
| Exact alarms, run at startup, foreground service, notifications | Time triggers, keeping automation running, showing notifications | No personal data involved |
| Internet | The transfers in Section 3 | See Section 3 |

**The app itself does not separately store** what triggers receive (SMS bodies, caller numbers, notification text). **Your flows, however, can use, store or send it** depending on how they are set up, for example by writing it to a global variable or file or putting it in an HTTP request. See [A.5](#a5-flow-actions-and-external-content).

## 5. Where data is stored, how long, and backups

| Data | Location | Kept for | Google cloud backup | Direct device transfer (Android 12+) |
|---|---|---|---|---|
| Flows, global variables, run logs, AI conversations, store install records (including values entered at install) | App-private database | Run logs follow the "log retention" setting (7–90 days plus a count limit; default 30 days); the rest until you delete it | **Excluded** | Included |
| AI settings (service, keys, custom endpoint and model) | App-private settings file, **not separately encrypted** | Until you clear it | **Excluded** | **Excluded**; re-enter after switching devices |
| Images attached in AI chats | App-private folder (downscaled copies) | Deleted automatically after the conversation is cleared | **Excluded** | Included |
| General settings (theme, language, log retention, automatic update check and skipped version, etc.) | App-private settings file | Until you change it | Included | Included |
| Flow Store cache (the public catalog and flow files) | App-private folder | Until replaced by a newer version, or the app is uninstalled | Included | Included |
| Images from the screenshot action | **Public** `Pictures/Screenshots` | Managed by you | Depends on your photo backup settings | Depends on the system |
| Files from the write-file action | The location set in the flow | Managed by you | Depends on the location | Depends on the system |

- App-private storage is protected by the Android sandbox; other apps cannot read it on a non-rooted device. Files in public folders can be read by other apps with media or file permissions, and photo apps may upload them.
- On Android 11, device transfer uses the same exclusions as cloud backup.
- Uninstalling the app or clearing its data deletes everything in app-private storage. Files in public folders are not affected.
- **Deleting only affects your device.** Content already sent to an AI service, submissions and reports already public on GitHub, and data your flows already sent are handled under the receiver's rules.

## 6. Data we actually come into contact with

We receive no data from the app. We only see data you **choose to provide outside the app**:

| Data | Source | Purpose | Retention | Visibility |
|---|---|---|---|---|
| GitHub username, submission content (flow, title, description, tags; for a flow that looks for things on the screen, also the on-screen text you chose to publish, your phone's language, and its Android version and brand unless you leave them out) | A submission issue you open in the store repo | Reviewing, publishing and maintaining submissions | Published flows stay public permanently under CC0 and remain in git history; unpublished issues remain until closed or deleted | Public |
| GitHub username, report content | A report issue | Handling the report, removing flows | Kept as a record after handling | Public |
| GitHub username, your question | An issue or private security report in the NexFlow repo | Answering questions, fixing bugs | Until handled | Issues are public; private security reports are visible only to maintainers |

This data is stored on GitHub and governed by the [GitHub General Privacy Statement](https://docs.github.com/site-policy/privacy-policies/github-general-privacy-statement). GitHub may process it outside Taiwan. We do not give it to any third party other than GitHub unless the law requires it.

**Please do not put personal information in public issues.** Check any free text before you submit.

## 7. Your rights

- **You fully control the data on your device**: you can view, change, export or delete it in the app at any time, or uninstall the app. Because we never receive this data, we cannot look it up or delete it for you.
- **Data in Section 6**: depending on where you live (for example Taiwan's Personal Data Protection Act Article 3, the EU/UK GDPR, or the California CCPA), you can ask to access, copy, correct or delete it, or to restrict or object to its processing. You can edit or delete your own content on GitHub first; for anything else, contact us as described in Section 10. We reply within the legal deadlines (under Taiwan's Act: 15 days for access requests and 30 days for correction or deletion; if we need more time, we tell you why in writing). The GDPR's one-month deadline applies where it is stricter.
- **Limits for public content**: a flow published under CC0 may already have been copied or downloaded by others. We can remove it from the store, but we cannot recall copies others already have.
- **Legal bases (where the GDPR applies)**: we process submissions to publish them at your request, and reports and security reports under our legitimate interest in keeping the store safe. You also have the right to complain to your local data protection authority.
- **California residents**: we do not sell or share (as defined by the CCPA) any personal information.

## 8. Age

The app is not designed for children under 13, and we do not knowingly collect personal data from children. Some third-party services the app connects to have higher age limits. For example, **the Google Gemini API and OpenRouter require users to be at least 18**, and the OpenAI and Anthropic API terms are written for businesses and developers (see [A.1](#a1-ai-assistant)). Use them only if you meet their requirements.

## 9. Changes to this policy

- Every revision updates the date at the top, and the full history is visible in GitHub's commit log.
- **Material changes** (such as a new data transfer, a change in what is sent, or a new recipient) are announced **before they take effect** in the GitHub Release Notes and the app's update notes. For a new data transfer, we tell you in the app before you first use the feature, and ask for your consent where required.
- Changes are not retroactive: data collected before a change is not handled under the new rules without your consent.

## 10. Contact

- General questions: [GitHub Issues](https://github.com/ADSFAaron/NexFlow/issues)
- Security issues or reports containing sensitive information: use GitHub's [private vulnerability reporting](https://github.com/ADSFAaron/NexFlow/security/advisories/new), visible only to the maintainers
- Personal data requests: open an issue saying you need to contact us privately, **without including any personal information**, and we will give you a non-public way to reach us

---

# Appendix A: Feature details

## A.1 AI assistant

The AI assistant builds flows from a text description or edits existing ones. **You must turn it on**: choose a service in the app's AI settings and enter your own key or endpoint. Until you do, this feature makes no connections.

**Available services**

| Service | Recipient | Terms that apply |
|---|---|---|
| Google Gemini | Google (Generative Language API) | [Gemini API Additional Terms of Service](https://aistudio.google.com/docs/terms), [Google APIs Terms of Service](https://developers.google.com/terms), [Google Privacy Policy](https://policies.google.com/privacy) |
| OpenAI | OpenAI (`api.openai.com`) | [OpenAI Services Agreement](https://openai.com/policies/business-terms), [OpenAI Privacy Policy](https://openai.com/policies/privacy-policy), [API data controls](https://developers.openai.com/api/docs/guides/your-data) |
| Anthropic (Claude) | Anthropic (`api.anthropic.com`) | [Anthropic Commercial Terms](https://www.anthropic.com/legal/commercial-terms), [Anthropic Privacy Policy](https://www.anthropic.com/legal/privacy), [data retention](https://privacy.claude.com/en/articles/7996866-how-long-do-you-store-my-organization-s-data) |
| OpenRouter | OpenRouter (`openrouter.ai`), **which passes it on to the model's provider** | [OpenRouter Terms](https://openrouter.ai/terms), [OpenRouter Privacy Policy](https://openrouter.ai/privacy), [data collection](https://openrouter.ai/docs/guides/privacy/data-collection) |
| Custom (OpenAI-compatible) | **The service at the URL you enter.** We do not know or review that service | That service's terms and privacy policy |

Because you use **your own key and account**, the transfer is between you and that service. We cannot see the content and keep no copy.

**What is sent**

| Content | When |
|---|---|
| What you type | Every message |
| The full conversation so far | Every message (the AI needs the context to continue) |
| Images you attach | When sent, and again with every later message in the same conversation. They are downscaled and re-compressed first; **EXIF data such as location is not sent** |
| The flow being edited: name, triggers, actions, every setting value, the default values of flow variables, and how many flow-level conditions it has (not what they check) | When you use "Edit with AI" |
| Installed apps matching a lookup: name, package name, and the category, roles and description the system provides | When the AI needs to pick an app. Only matches are returned, never the full list |
| The public shortcuts of that app, with their names and launch details | When the AI needs to open a specific screen in an app |
| The app's built-in instructions and the list of available triggers and actions | Every message; contains none of your data |

> ⚠️ **Secrets in flows.** Before sending, the app replaces secret values in the flow with placeholders; the AI sees only the placeholder, and the app puts the real value back when you save. This covers values you marked as secret when installing a store flow, and, for any flow, HTTP header values, credentials in URLs and query parameters such as `api_key` or `token`, and defaults of variables named like a credential. **Phone numbers and contacts** are hidden too by default; you can turn that off in Settings → AI assistant. **Other setting values (for example SMS text, coordinates, Wi-Fi names) and anything you type in the conversation are still sent in full.** Hiding is decided by field name and format only and cannot guarantee that every secret is covered. If you do not want a flow's contents to leave the device, do not edit it with AI.

**How Google Gemini uses data, and who may use it** (summary; [Google's Additional Terms](https://aistudio.google.com/docs/terms) prevail)

- **Unpaid Services** (free quota without billing): Google may use your input and output to improve its products and machine-learning technologies, and human reviewers may read them. Google asks you **not** to submit sensitive, confidential or personal information to the Unpaid Services.
- **Paid Services**: Google does not use your prompts or responses to improve its products, but logs them for a limited period to detect abuse and for similar purposes.
- **Age and purpose**: Google requires users to be at least **18** and describes the Gemini API as being for developers building for **professional or business purposes**.
- **European Economic Area, Switzerland, United Kingdom**: Google allows only Paid Services for API clients made available to users there.
- Data may be processed outside Taiwan.

You are responsible for making sure your plan, age and location meet Google's requirements.

**How OpenAI uses data** (summary; [OpenAI's data controls guide](https://developers.openai.com/api/docs/guides/your-data) and [Services Agreement](https://openai.com/policies/business-terms) prevail)

- **Training**: OpenAI states that data sent to the API since March 1, 2023 is not used to train or improve its models by default.
- **Retention**: by default OpenAI generates abuse-monitoring logs and keeps them for **up to 30 days**. Access is limited to authorized employees and to specialized third-party contractors who review for abuse.
- **What this app does**: every request to OpenAI carries `store: false`, asking OpenAI not to keep the response for later retrieval (the Responses API otherwise keeps it for 30 days). That limits stored responses only; the abuse-monitoring logs above are still handled under OpenAI's rules.
- **Eligibility**: OpenAI's Services Agreement applies to business and developer customers.

**How Anthropic (Claude) uses data** (summary; Anthropic's [Commercial Terms](https://www.anthropic.com/legal/commercial-terms) and [retention page](https://privacy.claude.com/en/articles/7996866-how-long-do-you-store-my-organization-s-data) prevail)

- **Training**: by default Anthropic does not use API inputs and outputs to train its models; feedback you choose to report is an exception.
- **Retention**: per Anthropic, API inputs and outputs are automatically deleted within 30 days of receipt or generation; content flagged by its automated safety systems may be kept for up to 2 years. Some services (such as the Files API) keep data for different periods.
- **Eligibility**: Anthropic's Commercial Terms state they are "not for consumer use", and use must fall within the countries and regions Anthropic supports.

**How OpenRouter uses data** (summary; OpenRouter's [Terms](https://openrouter.ai/terms) and [Privacy Policy](https://openrouter.ai/privacy) prevail)

- **Retention**: by default OpenRouter does not store your prompts or responses, unless you turn on logging or "OpenRouter use of inputs/outputs" in your OpenRouter account (both off by default), or the content is flagged by its systems. Metadata such as token counts and latency is always stored.
- **Passed on to model providers**: OpenRouter forwards the request to the **provider** of the model you chose. Each provider has its own data policy and may keep and use your inputs and outputs under its own terms. You can limit which providers may be used in your OpenRouter privacy settings; this app does not set that for you.
- **Training**: OpenRouter states that it does not use your inputs or outputs to train models.
- **Age**: OpenRouter requires users to be at least **18**.

Each service sets and may change its own training, retention and eligibility rules; the summaries above were put together in December 2026. Data may be processed outside Taiwan. **Whichever service you choose, you are responsible for making sure your plan, age and location meet that service's requirements.**

**Flows made by AI**: flows created or changed by the AI are **always saved disabled**; you review them and turn them on yourself.

**Conversation history** is stored on your device (see Section 5). You can:

- tap "New conversation" to clear the current one;
- delete a flow, which also deletes its conversation;
- clear the app's data to delete all conversations.

**Turning it off**: once you clear the key and endpoint in the AI settings, the app sends nothing more to AI services. Content already sent is handled under that service's rules.

## A.2 Voice input and system services

Some features are handled by services provided by Android or other apps. The data goes to that service, not to us:

- **Voice input** uses the device's system speech recognition service (usually provided by Google; it may need the internet). The service processes your voice; the app only receives the recognized text and does not record or keep audio.
- **Text-to-speech actions** use the device's text-to-speech engine; some engines process text online.
- **Geofences** use the Google Play services location APIs. Google's handling of location data depends on your device's location settings and Google's policies.

## A.3 Flow Store

The Flow Store is a public GitHub repo ([nexflow-flow-store](https://github.com/ADSFAaron/nexflow-flow-store)); the app downloads flows from its GitHub Pages site.

- **When it connects**: when you open the store; and, if you have installed store flows, when you open the app, to check the revocation list (at most once every 6 hours). The store **never** connects in the background on its own and has no scheduled update checks.
- **What the requests contain**: ordinary file downloads of the catalog (`index.json` and its signature) and the flows you view, possibly with cache-validation headers. The requests **do not** contain an account, device identifiers, your list of installed flows or any value you entered. GitHub sees the connection details described at the end of Section 3 and handles them under the [GitHub General Privacy Statement](https://docs.github.com/site-policy/privacy-policies/github-general-privacy-statement).
- **Verification and caching**: the catalog must carry a valid digital signature, and each flow file must match its hash in the catalog, or it is rejected. The verified catalog is cached in app-private storage so the store can be shown offline.
- **Values entered at install** are kept in the local install record and never sent. Values marked secret are masked in exports, the AI assistant and run logs.

## A.4 Submissions and reports

- **Submitting**: the app checks the flow on the device, puts the submission on the **clipboard**, and opens the store's submission form on GitHub, where you paste it and submit. The app itself uploads nothing. Personal fields in the submission are cleared by default for the installer to fill in. A recorded flow may hold text from your screen, such as a Wi-Fi network's name or a contact; the app lists each one, and you decide whether to publish it, ask the installer for it, or leave it out. **On-screen text you choose to publish, and anything you type in the form, is public**.
- **Visibility**: the submitted issue is public **before review**, together with your GitHub username. Once published, the flow is released under CC0; see Appendix B of the [Terms of Service](TERMS.en.md).
- **Reporting**: the app opens the report form with the flow's ID and version filled in; you sign in to GitHub and submit it yourself. The submitted issue is public.
- **Clipboard**: while the submission is on the clipboard, your keyboard app or other apps with clipboard access may be able to read it.

## A.5 Flow actions and external content

- A flow sends data where its settings say, such as an HTTP request's URL, an SMS recipient or the app you share to. These transfers result from running your flows, and you decide whether to enable them.
- **For third-party flows, destinations are set by the author** or entered by you at install. The store lists the URLs a flow connects to and its high-risk actions before you install it; store flows are installed disabled.
- External content (such as SMS bodies or notification text) can enter a flow through `{{variables}}` and be stored (global variables, files) or sent according to the flow's settings.
- Every flow has rate limits: per flow, at most 5 SMS, 5 calls and 60 HTTP requests per minute.

## A.6 Export, sharing and import

- **When you export or share a flow you created, the file includes every setting value**, including any tokens or phone numbers. Check it before sharing.
- For flows installed from the store, secret values entered at install are cleared on export.
- Importing `.flow` or MacroDroid files happens on the device; nothing is uploaded.
- **A full backup (`.nexbackup`)** contains every flow, the global variables, store install records and the wallpaper images flows use. It does not contain run logs, AI conversations or AI keys. With a password the whole file is encrypted and keeps tokens and other secrets; without one, secrets and ask-on-run answers are cleared, but other setting values such as phone numbers, URLs and message text are readable. The app writes it only when you ask, to the location you choose, and never backs up or uploads on its own.

## A.7 Accessibility service

The app uses the accessibility service to:

- **detect app launches**: reads only the package name of the foreground app;
- **take screenshots** (screenshot action): captures the screen and saves it to `Pictures/Screenshots` (see Section 5); nothing is uploaded;
- **simulate taps and swipes**: performs gestures at the coordinates you set;
- **record your actions (GitHub build)**: only between pressing "Record" and stopping, notes the elements you tap, long-press, toggle or type into: their text, description, ID and type, plus the on-screen text used to recognise the page. Text you type is saved as the default value of a flow variable that you are asked for before each run. **Password fields are never recorded.**
- **run screen steps (GitHub build)**: while a recorded step runs, reads the elements on the current screen to find its target and check the result; when needed, captures the screen for on-device text recognition. The image is processed in memory and not kept.

This content stays in the flow and run logs on your device (see Section 5) and is not uploaded. It only leaves the device inside a flow you export or share yourself (see [A.6](#a6-export-sharing-and-import)). Apart from the above, the app does not read text, buttons or input in other apps' screens.

## A.8 Update check

By default, the **GitHub build** asks GitHub for the project's latest version number when you open the app, so it can tell you when a new version is out.

- **Sent to**: GitHub (`api.github.com`, the project's public release data).
- **What is sent**: a request with no account and no key, identifying the client only as `NexFlow`. It contains no app version, device information, flows or any of your content. GitHub sees the connection details described at the end of Section 3.
- **How often**: only while the app is in the foreground, at most once every 24 hours. It is a conditional request, so nothing is downloaded again when there is no new version.
- **Afterwards**: the app uses only the version number it gets back. To update, it opens the project's release page; you download and install it yourself. The app never downloads or installs anything on its own.
- **Turning it off**: "About → Check for updates automatically". When off, the app sends this request only when you tap "Check for updates".
- A GitHub build installed by Obtainium does not check on its own (Obtainium does that); it checks only when you tap "Check for updates".

The **Google Play build** never contacts GitHub. New versions come from Google Play: the app asks the Play Store on your device whether there is one and takes you to the Play Store to update. Google handles that request under its own terms and privacy policy; we receive nothing.
