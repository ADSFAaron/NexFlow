---
name: nexflow-flow-generator
description: Modify a NexFlow .flow file the user exported from their phone, usually one recorded on-device — add triggers, conditions, ordinary actions, or asked-on-run variables. Use when a user shares a .flow and asks for when or under what conditions it should run. Not for inventing screen taps; those are recorded on the phone.
---

# NexFlow Flow Generator

Follow [GENERATOR_CONTRACT.md](../GENERATOR_CONTRACT.md); it is the whole reference and is written for agents that only have the user's file and request. Its field tables are checked against the app's catalog by a test, so use them verbatim.

Start from the example pair: [a recorded flow](../examples/wifi-share.recorded.flow) and [the same flow after an edit](../examples/wifi-share.edited.flow). The edit adds one trigger and one final action; every screen step is untouched.

1. **Read it back first.** Tell the user in one line what the flow does ("open Settings → Internet → the connected Wi‑Fi → Share"), so a misunderstanding surfaces before the file does.
2. **Screen steps (`UI_*`) are the phone's.** Never add, change, or invent their targets. When a request needs a new screen step, tell the user to record it with **Record steps** in the flow.
3. **Add only what was asked**: triggers, conditions, ordinary actions from the contract's tables, and variables with `ask_on_run`. Ask instead of guessing a device name, time, or tag.
4. **Fit the trigger to the screen.** Screen steps need an unlocked, awake phone and take over the screen. Prefer `MANUAL`, `NFC_TAG`, `SCREEN` `UNLOCKED`, `APP_LAUNCH`; for triggers that may fire in a pocket (`TIME`, `WIFI`, `BLUETOOTH`), do it and say the phone must be unlocked then. Put actions before `OPEN_APP` or after the last `UI_*` step, never between a `UI_WAIT` and the step after it.
5. **Keep the file whole**: existing IDs, `requirements`, `execution`, `assets`; JSON numbers and booleans; contiguous `order`; no `policy` on non-UI actions.
6. **Deliver** one complete `.flow` file (or one complete JSON block) and at most three lines: what changed, and anything the user must do on the phone (scan the NFC tag, record a step, verify at the end).

If the NexFlow source is available, validate before delivering:

```sh
./gradlew -q :core:flow-store-tools:run --args="validate-v2 --flow draft.flow --flavor github --app-version 1.8.0"
```
