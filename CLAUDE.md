# KANKI-VPN ANDROID MASTER RULES (KOTLIN)

## 1. Token Discipline & Silent Execution
- Silent mode: zero narration between tool calls. Respond ONLY after green build/tests (max 8 bullets: Changed, Wired & Hardened, Verified).
- NO subagents for routine grep/builds/tests. Redirect Gradle logs: `./gradlew ... >/tmp/gradle.log 2>&1 || tail -n 40 /tmp/gradle.log`.
- Never read build outputs or unrelated files. Use `rg` + targeted line ranges. Surgical edits only.
- If a critical API contract or spec is missing, stop and ask in 1–2 short lines.

## 2. End-to-End Pipe Rule (Zero Dead Buttons or Broken Flows)
- Whenever adding or changing a feature, trace ONLY its exact pipe via `rg`:
  `UI/DeepLink/Manifest -> ViewModel/State -> API/Panel Contract -> Native Core/VpnService -> Final UI State & Error Reset`.
- Verify every valve is open: button actually triggers action, deep-link registered in `AndroidManifest.xml`, JSON fields match `kanki-panel`, and failures/cancellations cleanly reset UI and native handles.
- Strictly banned: `TODO`, `FIXME`, stub/fake data in prod, `GlobalScope`, `!!`, or empty `catch {}`.

## 3. Tiered Real Testing (Smart Effort, Zero Fake Coverage)
- **UI/Text/Colors/Layout only:** Verify with `./gradlew assembleDebug` only. Write ZERO new tests.
- **Standard feature/wiring:** Write 1 compact test proving the state/parser/flow works end-to-end.
- **Critical paths (VPN connect/cancel state machine, Smart fallback, Trial/DeviceID, Tonkeeper/Deep-links, config parsers):** Mandatory real tests covering rapid-tap races, cancellation cleanup, and malformed server/link payloads.
- Iterate with single test classes; run full `./gradlew testDebugUnitTest assembleDebug` ONCE before commit.

## 4. Kotlin & VPN Hardening
- Never block the Main thread. Serialize VPN connect/disconnect via single-writer queue/mutex + debounce; ALWAYS close sockets, streams, and `ParcelFileDescriptor` inside `NonCancellable` `finally`.
- Never hardcode secrets; never log activation codes, private keys, or user traffic. Validate all server JSON and deep-link inputs.
- Enforce explicit `LTR`/`RTL` direction per selected app language and clean coroutine lifecycle cancellation.
