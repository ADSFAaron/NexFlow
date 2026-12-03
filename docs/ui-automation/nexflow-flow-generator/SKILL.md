---
name: nexflow-flow-generator
description: Generate or repair NexFlow Flow v2 drafts from Android screen recordings, .nexdemo evidence, .nexdiag diagnostics, and user descriptions. Use for offline validation and packaging before importing into NexFlow.
---

# NexFlow Flow Generator

Read the target device's `capabilities.json`. Locate the NexFlow source checkout supplied with the project and open its [generator contract](../GENERATOR_CONTRACT.md) and [Flow v2 schema](../flow-schema-v2.json). If the skill is installed separately, these files are under `docs/ui-automation/` in that checkout. Use the exported device capabilities to determine which optional actions and locators the installed build supports.

## Generate

- Turn the demonstration into a list of visible actions and expected results. Use `elapsed_ms + offset_ms` to align `.nexdemo.zip` with video when `sync` is present. Separate observations from assumptions about any state the demonstration did not show.
- Use a stable action ID for each step. Copy resource IDs only from device evidence. If a required target is unresolved, use the contract's `NEEDS_BINDING` form and report what the user should select.
- Scope the Flow to the demonstrated package names. Use screen predicates for readiness and verification. Retain a terminal result when a side effect was dispatched but its result remains unknown.
- Keep the file short; follow the contract's 精簡輸出 section. Use a name of 20 characters or fewer and a description of one sentence or less. Use a 30-character `origin.description` only on `NEEDS_BINDING` steps, and omit default-valued fields. Put reasoning and open questions in the reply, not in the file.
- Attach `policy` only to `UI_*` and `TEXT_TRANSFORM` actions. Import rejects a policy on `OPEN_URL`, `LAUNCH_APP`, or other legacy actions.
- Deliver a disabled Flow v2 draft. Use `.flow` for an independent document and `.flowpack` when required images are available. Handle private inputs as variables the user supplies on the device.

## Repair

- Verify the archive with `./gradlew -q :core:flow-store-tools:run --args="verify-evidence --archive evidence.nexdiag.zip"`. Inspect the frozen Flow and match the failing action ID with the steps in the diagnosis. Keep unrelated action IDs, conditions, input declarations, and policies stable.
- When the diagnosis says that a request may have reached Android, use a read or ask the user to confirm the resulting state before suggesting another dispatch.
- State which action IDs changed and what evidence supports the changes. Report unresolved bindings for calibration.

## Validate

Run these commands in the NexFlow source checkout with the actual artifact paths.

```sh
./gradlew -q :core:flow-store-tools:run --args="validate-v2 --flow draft.flow --capabilities capabilities.json"
./gradlew -q :core:flow-store-tools:run --args="pack-v2 --flow draft.flow --assets-root . --out draft.flowpack"
./gradlew -q :core:flow-store-tools:run --args="verify-pack --pack draft.flowpack"
```

Use the two packaging commands when the draft needs assets. Fix reported JSON Pointers before handing off the artifact. The user imports, calibrates, and verifies the Flow on the target device.
