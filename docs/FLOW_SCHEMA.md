# NexFlow `.flow` Format Specification

> Schema Version: 2  
> File Extension: `.flow`  
> Encoding: UTF-8 JSON

---

## Overview

A `.flow` file is a UTF-8 encoded JSON document describing a single automation flow. The root object contains metadata, what the flow needs from the app that runs it, trigger definitions, optional conditions, and an ordered action list.

Only schema 2 exists. A file written by NexFlow 1.x (`schema_version: 1`) is refused with a message saying so; flows already stored on a device are converted when the app is updated.

Two companions to this page:

- [JSON Schema](ui-automation/flow-schema-v2.json), generated from the same Kotlin definitions the app uses.
- [Screen steps](ui-automation/FLOW_SCHEMA_V2.md): the `UI_*` actions that find something on screen, their targets and policies, and the diagnostic archive.

The config keys of every trigger, condition and action are listed by machine in [flow-catalog.json](flow-catalog.json); where this page and the catalog disagree, the catalog is right.

---

## Root Object

| Field | Type | Required | Description |
|---|---|---|---|
| `schema_version` | `integer` | ✅ | Schema revision, `2`. |
| `id` | `string (UUID v4)` | ✅ | Globally unique identifier for this flow. Must conform to UUID v4 format: `xxxxxxxx-xxxx-4xxx-yxxx-xxxxxxxxxxxx`. |
| `name` | `string` | ✅ | Human-readable display name. Max 100 characters. |
| `description` | `string` | ✅ | Detailed description of what this flow does. May be empty string. Max 2000 characters. |
| `author` | `string \| null` | ❌ | Display name of the flow author. `null` if anonymous. Max 50 characters. |
| `tags` | `string[]` | ✅ | Array of lowercase tag strings for search/filter. May be empty array `[]`. Each tag max 30 chars. |
| `requirements` | `Requirements` | ✅ | What the flow needs from the app. See below. |
| `execution` | `Execution` | ✅ | Run settings. `{}` takes every default. |
| `source` | `object` | ❌ | Where a recorded or generated flow came from. |
| `enabled` | `boolean` | ✅ | Whether this flow is active. Disabled flows are stored but not monitored. |
| `created_at` | `string (ISO 8601)` | ✅ | Creation timestamp in UTC. Format: `2026-06-03T12:00:00Z`. |
| `updated_at` | `string (ISO 8601)` | ✅ | Last modification timestamp in UTC. Must be ≥ `created_at`. |
| `triggers` | `Trigger[]` | ✅ | One or more trigger definitions. Must contain at least 1 item. |
| `trigger_logic` | `"ANY" \| "ALL"` | ✅ | `ANY`: the flow runs as soon as any trigger fires. `ALL`: every trigger must fire within 5 minutes of the others before the flow runs — see below. |
| `conditions` | `Condition[]` | ✅ | Zero or more conditions evaluated before actions run. May be empty array `[]`. |
| `actions` | `Action[]` | ✅ | Ordered list of actions to execute. Must contain at least 1 item. |
| `variables` | `Variable[]` | ✅ | Flow-scoped variables. May be empty array `[]`. |
| `global_variables` | `GlobalVariable[]` | ❌ | Declarations of the global variables this flow references as `{{g:name}}`. Omitted when the flow uses none, and absent from files written before globals existed. |

---

## Requirements and Execution

`requirements` is worked out from the steps in the file, and NexFlow writes it on export. A file whose declaration does not match its steps is refused.

| Field | Type | Description |
|---|---|---|
| `min_app_version` | `string` | Oldest NexFlow that can run every step. |
| `flavors` | `("github" \| "play")[]` | Builds that can run it. |
| `capabilities` | `string[]` | For example `ui.gestures`, `ui.nodes`; empty for flows that touch no screen. |

`execution` matters only to steps that find something on screen. Every other flow runs directly, with no queue, time limit or pause control.

| Field | Default | Description |
|---|---|---|
| `ui_session` | `"AUTO"` | |
| `queue_timeout_ms` | `30000` | How long a run waits for its turn on the screen. |
| `run_timeout_ms` | `300000` | Longest one run may take. |
| `pause_expiry_ms` | `1800000` | A run left paused this long is abandoned. |
| `allowed_packages` | `[]` | Every app such a step may touch. |

---

## Config Values

Values are JSON strings, except where a key is marked **int**, **bool** or **list** below: those are JSON integers, booleans or arrays of strings. A marked key may still be an empty string (not set) or a string containing `{{variable}}`, resolved when the step runs.

---

## Trigger Object

| Field | Type | Required | Description |
|---|---|---|---|
| `id` | `string (UUID v4)` | ✅ | Unique identifier within this flow. |
| `type` | `TriggerType` | ✅ | Trigger category. See **TriggerType** table below. |
| `config` | `object` | ✅ | Type-specific configuration. Schema depends on `type`. May be `{}` for parameterless triggers. |

### TriggerType Values

| Value | Fires when | `config` keys |
|---|---|---|
| `TIME` | A clock time comes round | `time` (`HH:mm`), `repeat` (`DAILY`, `WEEKDAYS`, `WEEKENDS`, `CUSTOM`, `ONCE`), `days` (**list**, such as `["MON","FRI"]`, for `CUSTOM`) |
| `BATTERY` | The battery crosses a level | `level` (**int**), `direction` (`BELOW`, `ABOVE`), `charging` (`ANY`, `CHARGING`, `DISCHARGING`) |
| `BLUETOOTH` | A Bluetooth device connects or disconnects | `device_name`, `event` (`CONNECTED`, `DISCONNECTED`) |
| `WIFI` | Wi-Fi connects or disconnects | `ssid`, `event` (`CONNECTED`, `DISCONNECTED`) |
| `SCREEN` | The screen changes | `event` (`ON`, `OFF`, `UNLOCKED`) |
| `APP_LAUNCH` | An app comes to the foreground | `package_name` |
| `INCOMING_CALL` | The phone rings (GitHub build) | `contact` |
| `SMS_RECEIVED` | A text message arrives (GitHub build) | `sender`, `body_keyword`, `match_mode` (`CONTAINS`, `EXACT`, `REGEX`) |
| `NOTIFICATION_RECEIVED` | An app posts a notification | `package_name`, `keyword`, `match_field` (`ANY`, `TITLE`, `TEXT`), `match_mode` |
| `HEADSET_PLUG` | A headset is plugged or unplugged | `event` (`CONNECTED`, `DISCONNECTED`) |
| `NFC_TAG` | An NFC tag is scanned | `tag_id` |
| `GEOFENCE` | The device enters or leaves an area | `lat`, `lng`, `radius_m` (**int**), `event` (`ENTER`, `EXIT`) |
| `SHAKE` | The device is shaken | `sensitivity` (`LOW`, `MEDIUM`, `HIGH`) |
| `AMBIENT_LIGHT` | The light level crosses a threshold | `threshold_lux`, `mode` (`BELOW`, `ABOVE`) |
| `DEVICE_BOOT` | The device finished booting | none |
| `MANUAL` | Run by hand (button, widget, tile) | none |
| `SHARE` | The user shares text, a link or one picture to NexFlow and picks this flow; or taps Run and provides it | `accept` (`TEXT`, the default, or `IMAGE`) |

### trigger_logic = ALL

Triggers are moments, not states, so "all of them" means "all of them recently". Each fire is remembered for 5 minutes; when the last missing trigger fires inside that window the flow runs once and the set resets. A trigger that fires again before the set completes simply refreshes its own timestamp.

- The `{{trigger.x}}` values of every fire are merged, with later fires winning — so `trigger.type` and `trigger.timestamp` describe the trigger that completed the set.
- A trigger removed from the flow stops counting immediately, so editing a flow can never leave it waiting forever.
- The partial state is in memory only: disabling the flow, editing it, or restarting the app starts the combination over.
- Manual runs (Run button, widget, tile, pinned shortcut) ignore `ALL` entirely — pressing Run means run.
- A flow with a single trigger behaves identically under `ANY` and `ALL`.

## Condition Object

Conditions are the flow's constraints: the triggers say *when* to run, the conditions say *only if*. Every condition must hold (AND) or the run is skipped — it is written to the execution log with status `SKIPPED` and the reason, never silently dropped.

| Field | Type | Required | Description |
|---|---|---|---|
| `id` | `string (UUID v4)` | ✅ | Unique identifier within this flow. |
| `type` | `ConditionType` | ✅ | Condition type identifier. See the table below. |
| `config` | `object` | ✅ | Type-specific parameters. May be `{}`. |
| `negate` | `boolean` | ✅ | If `true`, the condition's result is inverted (NOT). |

### ConditionType Values

Every condition also accepts `_negate` (**bool**), the editor's copy of `negate`.

| Value | Holds when | `config` |
|---|---|---|
| `TIME_RANGE` | The local clock is in `[start, end)`; a range whose end precedes its start wraps past midnight | `{"start": "22:00", "end": "07:00"}` |
| `DAY_OF_WEEK` | Today is one of `days`; an empty list is no restriction | `{"days": ["MON", "TUE", "WED", "THU", "FRI"]}` |
| `BATTERY_LEVEL` | Charge is at or above/below `level`; an empty `level` is no restriction | `{"direction": "ABOVE", "level": 30}` |
| `CHARGING` | The device is (or is not) charging | `{"state": "CHARGING"}` |
| `WIFI_CONNECTED` | Wi-Fi is connected, optionally to `ssid` | `{"state": "CONNECTED", "ssid": "HomeWifi"}` |
| `BLUETOOTH_CONNECTED` | A Bluetooth **audio** device is connected, optionally matching `device_name` | `{"state": "CONNECTED", "device_name": "Car"}` |
| `SCREEN_STATE` | The screen is on or off | `{"state": "OFF"}` |
| `EXPRESSION` | The expression evaluates to true, same syntax as `IF_BLOCK` | `{"expression": "{{trigger.sender}} == 0912345678"}` |

**Unknown types fail closed.** A `type` this build doesn't recognise (a hand-edited file, a MacroDroid constraint) is a constraint that cannot be checked, so the flow is *not* run and the log says why. Importing such a flow raises a warning naming the type, and the editor marks the row as unsupported.

Matching an SSID needs location permission, and Bluetooth needs the Bluetooth permission — a condition that cannot read the state it guards does not hold. Both are listed by the flow's permission check like any trigger's.

---

## Action Object

| Field | Type | Required | Description |
|---|---|---|---|
| `id` | `string (UUID v4)` | ✅ | Unique identifier within this flow. |
| `type` | `ActionType` | ✅ | Action category. See **ActionType** table below. |
| `config` | `object` | ✅ | Type-specific parameters. |
| `order` | `integer (≥ 0)` | ✅ | Execution order index (ascending). Duplicate values are executed left-to-right as declared. |
| `enabled` | `boolean` | ✅ | If `false`, action is skipped at runtime. |

### ActionType Values

| Value | Does | `config` keys |
|---|---|---|
| `OPEN_APP` | Launches an app | `package_name`, `fresh_start` (**bool**) |
| `LAUNCH_SHORTCUT` | Opens an app shortcut | `intent_uri`, `package_name`, `label` |
| `OPEN_URL` | Opens a link | `url` |
| `SEND_SMS` | Sends a text message (GitHub build) | `number`, `message` |
| `CALL_PHONE` | Places a call (GitHub build) | `number` |
| `HTTP_REQUEST` | Calls a URL | `url`, `method` (`GET`, `POST`, `PUT`, `DELETE`, `PATCH`), `headers`, `body`, `json_path`, `response_var` |
| `NOTIFICATION` | Posts a notification | `title`, `message`, `tap_action` and its keys (below) |
| `TOAST` | Shows a short message | `message` |
| `TTS` | Speaks | `text` |
| `SHARE` | Shares text | `text` |
| `IMAGE_EDIT` | Turns, crops, shrinks and labels a picture, in that order | `source` (empty: the shared one), `rotate` (`0`, `90`, `180`, `270`), `crop` (`NONE`, `1:1`, `4:3`, `3:4`, `16:9`, `9:16`, `CUSTOM` with `crop_ratio`), `max_edge` (at most 4096), `text`, `position`, `text_size` (**int**, % of the shorter edge), `output_variable` |
| `SAVE_IMAGE` | Saves a picture to `Pictures/NexFlow`; EXIF data such as place and time taken is not kept | `source`, `format` (`JPEG`, `PNG`, `WEBP`), `quality` (**int**) |
| `CLIPBOARD_COPY` | Copies text | `text` |
| `WRITE_FILE` | Writes a text file | `path`, `content` |
| `SET_VARIABLE` | Assigns a variable | `variable_name`, `value` |
| `ASK_INPUT` | Asks the user to type a value | `title`, `default_value`, `input_type` (`TEXT`, `NUMBER`), `output_variable` (a flow variable, never `g:`). Cancelling, or 5 minutes without typing, ends the run |
| `DELAY` | Waits | `duration_value` (**int**), `duration_unit` (`MS`, `SEC`) |
| `WIFI_TOGGLE`, `BLUETOOTH_TOGGLE`, `DND_TOGGLE` | Switches the setting | `state` (`ON`, `OFF`, `TOGGLE`) |
| `AIRPLANE_TOGGLE` | Airplane mode (GitHub build) | `state` |
| `SPEAKERPHONE` | Speakerphone | `state` (`ON`, `OFF`) |
| `VOLUME_ADJUST` | Sets a volume | `stream` (`RING`, `MEDIA`, `ALARM`, `NOTIFICATION`), `volume_percent` (**int**) |
| `BRIGHTNESS_ADJUST` | Sets brightness | `level` (**int**), `brightness_unit` (`PCT`, `RAW`), `extra_dim` (**bool**) |
| `MEDIA_PLAY_PAUSE` | Controls playback | `action` (`PLAY`, `PAUSE`, `TOGGLE`) |
| `SET_WALLPAPER` | Sets the wallpaper | `image`, `target` (`BOTH`, `HOME`, `LOCK`) |
| `SCREENSHOT` | Takes a screenshot | none |
| `IF_BLOCK` / `ELSE_BLOCK` / `END_IF` | Conditional block | `expression` on `IF_BLOCK` |
| `REPEAT_BLOCK` / `END_REPEAT` | Loop | `count` (**int**) on `REPEAT_BLOCK` |
| `SHOW_MENU` / `MENU_CASE` / `END_MENU` | Asks the user to pick a branch | `title`, `options` (**list**) on `SHOW_MENU`; `option` on `MENU_CASE` |
| `UI_TAP` | Taps | by coordinate: `x`, `y`, `duration`; or a [target](ui-automation/FLOW_SCHEMA_V2.md) |
| `UI_GESTURE` | Swipes | by coordinate: `x1`, `y1`, `x2`, `y2`, `duration`; or a [target](ui-automation/FLOW_SCHEMA_V2.md) |
| other `UI_*`, `TEXT_TRANSFORM` | Work on what is on screen | see [screen steps](ui-automation/FLOW_SCHEMA_V2.md) |

A coordinate `UI_TAP` or `UI_GESTURE` takes all its values as strings, `{{variables}}` allowed. It does not check which screen is showing.

---

### NOTIFICATION tap target

`tap_action` decides where tapping the notification sends the user — the way a flow hands the next step back to the person, at whatever time they get to it.

| `tap_action` | Extra config | Tapping the notification |
|---|---|---|
| `NONE` (default) | — | Only dismisses it |
| `OPEN_APP` | `tap_package` | Launches that app |
| `OPEN_URL` | `tap_url` | Opens the link (a deep link lands on a specific screen) |
| `OPEN_SHORTCUT` | `tap_shortcut_uri`, `tap_shortcut_label`, `tap_shortcut_package` | Opens that app shortcut |

A target that no longer resolves (app uninstalled, blank URL) still posts the notification — the reminder is the point — but the run is logged as failed so the reason is visible.

---

## Variable Object

| Field | Type | Required | Description |
|---|---|---|---|
| `name` | `string` | ✅ | Variable identifier. Used as `{{name}}` in action/trigger configs. Alphanumeric + underscore only. Max 30 chars. |
| `type` | `"STRING" \| "INTEGER" \| "BOOLEAN" \| "DECIMAL"` | ✅ | Runtime type of the variable. |
| `default_value` | `string \| number \| boolean` | ✅ | Initial value, in the JSON type of `type`: a string for `STRING`, a number for `INTEGER` and `DECIMAL`, a boolean for `BOOLEAN`. |

### Variable Interpolation

Variables are referenced using double-brace syntax in any string `config` value:

```
{{variable_name}}
```

The runtime substitutes the current value before executing the action. A name nothing resolves is left as the literal `{{name}}` text, so a typo stays visible rather than turning into an empty string — and an `IF_BLOCK` or `EXPRESSION` whose operands did not all resolve evaluates to **false** instead of comparing that literal text.

### Arithmetic in `SET_VARIABLE`

The `value` of a `SET_VARIABLE` is evaluated as arithmetic when — and only when — the whole value is numbers joined by `+`, `-`, `*` or `/`, **with whitespace on both sides of every operator**:

```json
{"variable_name": "counter", "value": "{{counter}} + 1"}
```

`*` and `/` bind tighter than `+` and `-`; the maths is exact (`0.1 + 0.2` is `0.3`) and whole results carry no decimal tail (`1 + 1` is `2`). Division by zero fails the run.

The whitespace rule is what keeps ordinary values intact: `2026-08-10`, `0912-345-678` and `1.2.3` contain operator characters but are stored verbatim. Anything that is not arithmetic — which is most values — is stored exactly as interpolated.

---

## Trigger Variables

Whatever fired the flow reports what it knew about the event, readable in any condition or action `config` string as `{{trigger.<name>}}`. These names are supplied by the runtime — they are not declared in `variables` and are not exported.

Every run, including a manual one, carries:

| Name | Description |
|---|---|
| `{{trigger.type}}` | The `TriggerType` that fired, e.g. `SMS_RECEIVED`. `MANUAL` for a run started by hand, the widget or the tile. |
| `{{trigger.timestamp}}` | Epoch milliseconds at which the trigger fired. |

Per trigger type:

| TriggerType | Additional names |
|---|---|
| `TIME` | `time` (the scheduled `HH:mm`) |
| `BATTERY` | `level` (0–100), `charging` (`true`/`false`) |
| `BLUETOOTH` | `device`, `event` |
| `WIFI` | `ssid`, `event` |
| `SCREEN` | `event` |
| `APP_LAUNCH` | `package` |
| `INCOMING_CALL` | `number` |
| `SMS_RECEIVED` | `sender`, `body` |
| `NOTIFICATION_RECEIVED` | `package`, `title`, `text` |
| `HEADSET_PLUG` | `event` |
| `NFC_TAG` | `tag_id` |
| `GEOFENCE` | `event` (`ENTER`/`EXIT`), `lat`, `lng` |
| `AMBIENT_LIGHT` | `lux` |
| `SHARE` | `text`, `url` (first web address, may be empty), `title`, `image` (a temporary file, readable only by the image steps and only during the run). All empty when run from a shortcut or widget |
| `DEVICE_BOOT`, `SHAKE`, `MANUAL` | — (common names only) |

A value the platform withholds arrives as an empty string rather than being absent — e.g. `ssid` without location permission, or `device` without the Bluetooth permission.

---

## GlobalVariable Object

Global variables live outside any flow (Settings → Global variables) and are referenced as `{{g:name}}`. A flow exports the ones it uses so it stays runnable after import on another device.

| Field | Type | Required | Description |
|---|---|---|---|
| `name` | `string` | ✅ | Name **without** the `g:` prefix. Referenced as `{{g:name}}`. |
| `type` | `"STRING" \| "INTEGER" \| "BOOLEAN" \| "DECIMAL"` | ✅ | Runtime type. Unknown values fall back to `STRING` on import. |
| `default_value` | `string` | ✅ | Initial value. The live value is **not** exported — an imported global starts at its default. |

Import rules:

- A declared global that doesn't exist yet is created; one that already exists is left untouched (another flow may depend on its current value).
- A `{{g:name}}` reference or `g:name` SET_VARIABLE target that no declaration or existing global covers produces an import warning.
- `SET_VARIABLE` never creates a global implicitly: writing to an undeclared `g:` name fails the run so a typo can't silently produce a zombie variable.

---

## Complete Example

```json
{
  "schema_version": 2,
  "id": "a1b2c3d4-e5f6-4a7b-8c9d-0e1f2a3b4c5d",
  "name": "Morning Routine",
  "description": "At 7:30 AM on weekdays, turn off Do Not Disturb and set the media volume.",
  "author": "nexflow_user",
  "tags": ["morning", "volume", "daily"],
  "requirements": {
    "min_app_version": "1.8.0",
    "flavors": ["github", "play"],
    "capabilities": []
  },
  "execution": {},
  "enabled": true,
  "created_at": "2026-06-03T00:00:00Z",
  "updated_at": "2026-06-03T00:00:00Z",
  "triggers": [
    {
      "id": "b1a2b3c4-d5e6-4f7a-8b9c-0d1e2f3a4b5c",
      "type": "TIME",
      "config": { "time": "07:30", "repeat": "WEEKDAYS" }
    }
  ],
  "trigger_logic": "ANY",
  "conditions": [],
  "actions": [
    {
      "id": "ac1b2c3d-e4f5-4a6b-8c8d-9e0f1a2b3c4d",
      "type": "DND_TOGGLE",
      "config": { "state": "OFF" },
      "order": 0,
      "enabled": true
    },
    {
      "id": "ac2c3d4e-f5a6-4b7c-8d9e-0f1a2b3c4d5e",
      "type": "VOLUME_ADJUST",
      "config": { "stream": "MEDIA", "volume_percent": 50 },
      "order": 1,
      "enabled": true
    }
  ],
  "variables": []
}
```

---

## Validation Rules

1. `schema_version` is `2`.
2. `name` is not blank; `trigger_logic` is `ANY` or `ALL`.
3. Every trigger, condition and action type is one the app knows, and marked config values have their JSON type.
4. `IF_BLOCK`, `REPEAT_BLOCK` and `SHOW_MENU` are closed by their `END_*` at the same depth.
5. `requirements` matches the steps in the file.
6. `variable.default_value` has the JSON type of `variable.type`.
7. `action.order` values are non-negative; ties are broken by declaration order.

A flow with no trigger or no action is accepted with a warning, because the editor can save one.

---

## MacroDroid Compatibility

`.mdr` import is supported on a best-effort basis. See `docs/MDR_COMPAT.md`. Incompatible features are marked with a warning icon in the editor UI and do not cause import failure.
