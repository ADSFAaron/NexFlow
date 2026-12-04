---
name: nexflow-flow-generator
description: Modify a NexFlow .flow file the user exported from their phone, usually one recorded on-device — add triggers, conditions, ordinary actions, or asked-on-run variables. Use when a user shares a .flow and asks for when or under what conditions it should run. Not for inventing screen taps; those are recorded on the phone.
---

# NexFlow Flow Generator

Follow [GENERATOR_CONTRACT.md](../GENERATOR_CONTRACT.md); it is the whole reference and is written for agents that only have the user's file and request.

- Screen steps (`UI_*`) come from the phone's recorder. Never add, change, or invent their targets. When a request needs a new screen step, tell the user to record it with **Record steps** in the flow.
- Add only what the request asks for: triggers, conditions, ordinary actions from the contract's tables, and variables with `ask_on_run`.
- Keep existing IDs, `requirements`, `execution`, and `assets`. Use JSON numbers and booleans, contiguous `order`, and no `policy` on non-UI actions.
- Deliver one complete `.flow` file (or one complete JSON block) and at most three lines describing the change.

If the NexFlow source is available, validate before delivering:

```sh
./gradlew -q :core:flow-store-tools:run --args="validate-v2 --flow draft.flow --flavor github --app-version 1.8.0"
```
