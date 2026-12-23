# Audit: Stated Principles and Docs vs. Actual Code

- **Repository:** `spinrag/hubitat`
- **Audit date:** 2026-12-23
- **Audited ref:** `main` at `9f65e74` (`2026-12-23`, PR #111)
- **Audit window:** Full repository history (`a0aeba8` on `2025-06-09` through `9f65e74` on `2026-12-23`, **77 commits** total: **75 non-audit commits** plus 2 December 2026 audit PRs #110 and #111), with north-star focus on the **30 most recent non-audit PRs** (`f86dc28` PR #54 on `2026-11-04` through `4799204` PR #108 on `2026-12-08`).
- **Disclosure note:** Per `CONTRIBUTING.md` and `SECURITY.md`, unfixed security findings on `main` are omitted from this public report and tracked privately. Already-fixed security items are referenced only at README level.
- **Cross-reference note:** Two December 2026 audits already live on `main` — [`docs/audits/2026-12-agent-engineering.md`](2026-12-agent-engineering.md) (`9b7a08c`, PR #110, `2026-12-22`) and [`docs/audits/2026-12-bug-tracing.md`](2026-12-bug-tracing.md) (`9f65e74`, PR #111, `2026-12-23`). Findings already established there are cited briefly rather than re-audited in full.

---

## Scope Notes (Parts of the Brief That Do Not Apply)

- **No standalone ADR, architecture, or roadmap documents:** This repository has no `docs/adr/`, architecture spec, or roadmap file (`docs/audits/` contains only the two December 2026 audits). Stated principles, invariants, and policies are drawn directly from `README.md`, `CONTRIBUTING.md`, `SECURITY.md`, the 6 package `README.md` files, 3 `CHANGELOG.md` files, 6 `packageManifest.json` files, `repository.json`, and top-of-file doc headers.
- **Hubitat single-file platform constraint:** Hubitat Elevation installs each app or driver as one Groovy file (unless packaged as Hubitat Bundles/Libraries, which none of these packages use). Single-file packaging is therefore a platform constraint rather than an arbitrary layering error; architecture drift is audited around monolith growth, copy-paste duplication across sibling apps, competing patterns, and dead code within that constraint.
- **Legacy utility drivers have minimal commit history:** `dmsMonitor` (`a0aeba8`, `2025-06-09`), `dnsMadeEasyUpdater` (`a0aeba8`, `2025-06-09`), and `cloudflareDnsUpdater` (`0fac884`, `2026-05-06`) have no test harnesses and were modified only once in the last 6 months (`0e6b261`, PR #75, `2026-11-06`, HPM manifest metadata).
- **Local runtime and GitHub metadata unavailable:** No live Hubitat hub, running Docker daemon, local `groovy` or `gitleaks` binary, or GitHub PR/issue/Actions logs were available to this audit (see [Unverified](#unverified)).

---

## Blunt Pass / Fail Scorecard per Stated Principle

| Principle / Stated Invariant | Source Doc (`file:line`) | Verdict | Exact Code / CI Evidence & Status on `main` (`9f65e74`) |
| --- | --- | --- | --- |
| **1. Local execution & non-blocking I/O** | `README.md:3,30,64`; `signalbricksTelemetry/README.md:27` | **FAIL** | SignalBricks Telemetry added local endpoint registration (`9f0d2ae`, PR #92, `2026-11-20`) and uses `asynchttpPost` (`signalbricksTelemetry/app.groovy:965,1371,1898`), and `dmsMonitor` uses `asynchttpGet` (`dmsMonitor/driver.groovy:64`). However, `cloudflareDnsUpdater/driver.groovy:105,162,239` (`0fac884`, `2026-05-06`) and `dnsMadeEasyUpdater/driver.groovy:48,64` (`a0aeba8`, `2025-06-09`) run blocking `httpGet`/`httpPut` on every scheduled tick. Still present on `main`. |
| **2. Stability & Hubitat Groovy 2.4 compatibility** | `README.md:3`; `signalbricksIntegration/README.md:101`; `signalbricksTelemetry/README.md:31` | **FAIL** | CI added a Groovy 2.4 compile check in `82e092a` (PR #102, `2026-11-30`), but `jobs.harness` (`.github/workflows/ci.yml:32-57`) still runs only Groovy 4.0 and `.github/scripts/groovy-parse-check.groovy:18-25` (`bc09211`, PR #107, `2026-12-07`) auto-stubs arbitrary `hubitat.*` names (see `2026-12-agent-engineering.md` §1). `dmsMonitor/driver.groovy:61,85` crashes on undefined `deviceName`. Still present on `main`. |
| **3. Simplicity & minimal process overhead** | `README.md:3`; `signalbricksTelemetry/README.md:20` | **FAIL** | Two single-file monoliths reached 3,076 and 3,778 lines with copy-pasted OAuth/Reconnect/retry/HTML subsystems (`signalbricksIntegration/app.groovy:2586-3076` vs `signalbricksTelemetry/app.groovy:1080-1454`). Unused `signalbricksTelemetry/beta/app.groovy` (3,778 lines, 0 differing commits in 52 commits since `61bd0b6`, PR #15, `2026-10-26`) and 12 harnesses with hardcoded version strings drive persistent churn (see `2026-12-agent-engineering.md` §2). Still present on `main`. |
| **4. Multi-app lock coexistence & slot-range boundaries** | `README.md:45-46`; `signalbricksIntegration/README.md:14,25-26`; `signalbricksIntegration/app.groovy:669` | **FAIL** | `signalbricksIntegration/app.groovy:52` defaults `minCodePosition` to `0` and `L669` (`33be542`, PR #50, `2026-10-29`) states unset/0 writes "from slot 1 up", yet `helperFindCodePositions()` (`L2572`, `b9dafc8`, `2026-03-26`) loops from `i = minCodePosition`, picking slot `0` first. Still present on `main`. |
| **5. Telemetry privacy & opt-in control** | `README.md:63,65`; `signalbricksTelemetry/README.md:5,161-164,221-225` | **PASS** | `subscribeToEvents()` (`signalbricksTelemetry/app.groovy:833-850`) never subscribes to `lockCodes`; `includeDoorCodes` (`L494`), `lockManagementEnabled` (`L445`), `fullControlEnabled` (`L449`), `lockControlEnabled` (`L474`), and `deviceControlEnabled` (`L475`) all default `false` and require `Done` to activate (`syncFeatures`, `L529-578`). |
| **6. Yale lock driver non-destructive code & model-gating guarantees** | `README.md:74-76`; `signalbricksYaleLock/README.md:14-16,25-28` | **PASS** | `signalbricksYaleLock/driver.groovy:207-305` (`bc09211`, PR #107, `2026-12-07`) never clears/deletes/rewrites codes on install, Configure, Save Preferences, or driver switch; `MODELS` (`L62-67`) and `paramSupported`/`paramWritable` (`L377-385`) gate unsupported settings; the driver keeps PINs out of logs. (Minor fingerprint label typo in §2; test gaps cited from `2026-12-agent-engineering.md` §1.) |
| **7. Security, secret handling & public disclosure policy** | `CONTRIBUTING.md:7-17`; `SECURITY.md:3-11`; `cloudflareDnsUpdater/README.md:25-39` | **FAIL** | Governance (`SECURITY.md`, `CONTRIBUTING.md`) landed in `85d8211` (PR #67, `2026-11-05`) and 12 security-adjacent fixes landed on `main` (see §2 and `2026-12-bug-tracing.md` §4). Unfixed security findings from this audit remain on `main` and are tracked privately under `SECURITY.md`. |
| **8. Logging discipline (optional debug logging, auto-off)** | `signalbricksTelemetry/README.md:245`; `dmsMonitor/README.md:20`; `signalbricksYaleLock/driver.groovy:194-195` | **FAIL** | Four incompatible logging models coexist: `signalbricksIntegration/app.groovy` has no debug toggle and emits 50 unconditional `log.debug` + 10 `log.trace` calls; `dmsMonitor/driver.groovy:74-76` (`a0aeba8`, `2025-06-09`) calls `log.debug` unconditionally ignoring `enableDebugLogging`; `cloudflareDnsUpdater/driver.groovy:36` (`0fac884`, `2026-05-06`) and `dnsMadeEasyUpdater/driver.groovy:18,28` (`a0aeba8`, `2025-06-09`) default debug logging on with no 30-min auto-off (`dnsMadeEasyUpdater` also ignores `logEnable` in `updated()`). Still present on `main`. |
| **9. HPM manifest parity & CI truthfulness** | `README.md:105-120`; `CONTRIBUTING.md:21-23` | **FAIL** | HPM schema checks were fixed in `0e6b261` (PR #75, `2026-11-06`), but `.github/scripts/check-manifests.py:178-188` still silently skips drivers without a source version (see `2026-12-agent-engineering.md` §1) and CI has no check catching source edits without a version bump (`2cd92ba` PR #88 -> `bf06c8f` PR #89; see `2026-12-bug-tracing.md` §3). Still present on `main`. |
| **10. Legacy driver documented contracts** | `cloudflareDnsUpdater/README.md:89-103,125`; `dmsMonitor/README.md:19-20`; `dnsMadeEasyUpdater/README.md:29,94-95` | **FAIL** | `dmsMonitor/driver.groovy:61,85` throws on undefined `deviceName`; `cloudflareDnsUpdater/driver.groovy:7,271` and `dnsMadeEasyUpdater/driver.groovy:5,72` declare `capability "Notification"` without implementing `deviceNotification()`; `dnsMadeEasyUpdater/driver.groovy:53-75` updates DDNS even when IP is unchanged and treats any HTTP 200 error body as success; all three use cron patterns broken for intervals `>= 60`. Still present on `main`. |
| **11. Canonical docs & UI text match current code/CI** | `README.md:109,117-118`; `signalbricksTelemetry/README.md:244`; `signalbricksTelemetry/app.groovy:64,447` | **FAIL** | Root `README.md:109,117-118` omits CI's Groovy 2.4 compile check (`82e092a`, PR #102, `2026-11-30`); `signalbricksTelemetry/README.md:244` (`85d8211`, PR #67, `2026-11-05`) has a broken anchor `#locks-with-encrypted-codes`; `signalbricksTelemetry/app.groovy:64,447` omits the `GO:` prefix added in `2cd92ba` (PR #88, `2026-11-19`); `cloudflareDnsUpdater/README.md:89-103` omits exception statuses; `signalbricksYaleLock/driver.groovy:154,158` typos `YRD10`/`YRD10-F`. Still present on `main`. |

---

## 1. Architecture & Layer Drift

### [Medium] Growing single-file monoliths duplicate OAuth, Reconnect, retry, HTML, and lock-code subsystems across sibling apps

- **Status:** Still present on `main` (`9f65e74`)
- **Evidence:**
  - `signalbricksIntegration/app.groovy` grew from 1,268 lines (`b9dafc8`, `2026-03-26`) to **3,076 lines** (`93efb11`, PR #99, `2026-11-23`), mixing Hubitat UI preferences/pages (`L32-355`), OAuth/REST endpoint mappings (`L415-483`), booking/reconcile/refresh state machines (`L720-2582`), and inline HTML/CSS OAuth/Reconnect flows (`L2586-3076`).
  - `signalbricksTelemetry/app.groovy` grew from 367 lines (`ffe2b43`, PR #4, `2026-10-23`) to **3,778 lines** (`4799204`, PR #108, `2026-12-08`), mixing UI pages (`L350-505`), settings migration (`L658-770`), telemetry/hub-report pipelines (`L935-2025`), lock-code management (`L2027-3480`), device control (`L3482-3770`), and OAuth/Reconnect HTML/CSS (`L1080-1454`).
  - `signalbricksYaleLock/driver.groovy` enters at **1,849 lines** (`bc09211`, PR #107, `2026-12-07`).
  - While single-file deployment is a Hubitat platform constraint, identical subsystems are copy-pasted and maintained independently between Integration and Telemetry: OAuth connect/reconnect flows (`signalbricksIntegration/app.groovy:2601-2633,2992-3015` vs `signalbricksTelemetry/app.groovy:1082-1119,1163-1180`), inline light/dark CSS confirmation pages (`L3046-3076` vs `L1275-1305`), registration retry loops (`L2831-2893` vs `L1391-1452`), HTML escaping (`bookingsEsc` `L315` vs `escapeHtml` `L3772`), and `lockCodes` parsing (`helperParseLockCodes` `L2062` vs `readLockCodes` `L2341`). This duplication already drove documented hub-save null-state and lock-code comparison drift (see `docs/audits/2026-12-agent-engineering.md` §2 and `docs/audits/2026-12-bug-tracing.md` §1).
- **Impact:** If a protocol change, UI fix, or edge-case patch lands in OAuth, Reconnect, retry backoff, or lock-code parsing in one SignalBricks app, then the sibling app silently diverges until patched in a separate release.
- **Follow-up:** Open a follow-up issue to extract shared SignalBricks subsystems into a Hubitat Library (or a CI-verified source assembly step) for the next major version.

### [Medium] Competing conventions across the 6 packages: 3 SignalBricks namespaces, 4 logging patterns, and mixed sync/async HTTP

- **Status:** Still present on `main` (`9f65e74`)
- **Evidence:**
  - **Namespaces:** The three SignalBricks packages declare three distinct Hubitat namespaces: `com.signalbricks.hubitat` (`signalbricksIntegration/app.groovy:17`, `b9dafc8`, `2026-03-26`), `spinrag` (`signalbricksTelemetry/app.groovy:276`, `ffe2b43`, PR #4, `2026-10-23`), and `signalbricks` (`signalbricksYaleLock/driver.groovy:122`, `bc09211`, PR #107, `2026-12-07`).
  - **Logging patterns (4 competing models):**
    1. `signalbricksTelemetry/app.groovy:499,830-833,3776` (`ffe2b43`, PR #4, `2026-10-23`) and `signalbricksYaleLock/driver.groovy:194-195,254-255,332-336` (`bc09211`, PR #107, `2026-12-07`): debug/trace toggles default `false` and auto-disable after 30 minutes (`logsOff`).
    2. `signalbricksIntegration/app.groovy` (`b9dafc8`, `2026-03-26` through `93efb11`, PR #99, `2026-11-23`): no debug-logging preference at all; emits **50 unconditional `log.debug`** and **10 unconditional `log.trace`** calls.
    3. `cloudflareDnsUpdater/driver.groovy:36` (`0fac884`, `2026-05-06`) and `dnsMadeEasyUpdater/driver.groovy:18,28,57` (`a0aeba8`, `2025-06-09`): `logEnable` defaults to `true` with no 30-minute auto-off (`dnsMadeEasyUpdater` also ignores `logEnable` in `updated()` at `L28` and gates `log.info` on `logEnable` at `L57`).
    4. `dmsMonitor/driver.groovy:24,36-40,74-76` (`a0aeba8`, `2025-06-09`): `enableDebugLogging` defaults `false` with no auto-off, yet `httpGetCallback()` calls `log.debug` unconditionally three times per heartbeat.
  - **Sync vs. async HTTP:** `README.md:30,64` highlights non-blocking `asynchttpGet`/`asynchttpPost` (used in `dmsMonitor/driver.groovy:64` and `signalbricksTelemetry/app.groovy:965,1371,1898`), whereas `cloudflareDnsUpdater/driver.groovy:105,162,239` (`0fac884`, `2026-05-06`) and `dnsMadeEasyUpdater/driver.groovy:48,64` (`a0aeba8`, `2025-06-09`) make synchronous blocking `httpGet`/`httpPut` calls on every scheduled interval.
  - **Competing state & test-stub patterns (already audited):** Mixed `state`/`atomicState` storage across both SignalBricks apps and 3-way `atomicState`/`runIn` stub drift across 17 copy-pasted harnesses are already detailed in `docs/audits/2026-12-agent-engineering.md` §1–§2 and `docs/audits/2026-12-bug-tracing.md` §2.
- **Impact:** If hub owners run several packages from this repository, then unconditional debug/trace logging fills hub logs, synchronous HTTP calls block driver threads during network outages, and divergent conventions increase maintenance defects.
- **Follow-up:** Open a follow-up issue to standardize default-off 30-minute debug logging across `signalbricksIntegration` and the three legacy drivers, and migrate the DDNS drivers to non-blocking `asynchttp*`.

### [Low] Dead imports, stale code markers, unused beta duplication, and leftover compatibility shims remain on `main`

- **Status:** Partially fixed — unused outbound webhook/registration in `signalbricksIntegration` was **Fixed in `46dfa92` (PR #87, `2026-11-18`, Integration `1.4.17`)**; items below are **Still present on `main` (`9f65e74`)**.
- **Evidence:**
  - `cloudflareDnsUpdater/driver.groovy:2` (`0fac884`, `2026-05-06`): `import groovy.json.JsonSlurper` is never referenced anywhere in the file.
  - `signalbricksIntegration/app.groovy:2584` (`b9dafc8`, `2026-03-26`; `40005e2`, PR #35, `2026-10-27`): stale `// EOF` marker sits 492 lines before the end of the file because the entire OAuth/Connect/Reconnect subsystem was appended below it.
  - `signalbricksIntegration/app.groovy:1340-1341` (`908e4a2`, `2026-05-02`): stale comment references `sbMaxSetCodeAttempts`, which was removed in `d198cc9` (`2026-05-05`, Integration `1.3.2`).
  - `signalbricksIntegration/app.groovy:1066-1075` (`ba69ce7`, PR #25, `2026-10-27`): legacy pre-1.3.5 upgrade-stub handlers (`refreshDoorCodes`, `tryRefreshDoorCodes`) remain 18 releases later (candidates for deprecation once pre-1.3.5 hubs are gone).
  - **Already audited dead/unused artifacts:** Unused 3,778-line duplicate `signalbricksTelemetry/beta/app.groovy` (`61bd0b6`, PR #15, `2026-10-26`; 0 differing commits across all 52 commits through `9f65e74`), `codeLocks` compatibility shims across 6 Telemetry harnesses (`ff84a6e`, PR #83, `2026-11-16`), and dead `.gitleaksignore:4` pre-squash SHA (`d6ff5a8`, PR #11, `2026-10-26`) are detailed in `docs/audits/2026-12-agent-engineering.md` §1–§2.
- **Impact:** If contributors rely on misleading comments (`sbMaxSetCodeAttempts`, `// EOF`) or maintain dead imports, unused beta copies, and obsolete shims, then routine changes carry unnecessary diff noise and confusion.
- **Follow-up:** Open a follow-up issue to remove the unused `JsonSlurper` import, stale comments/`// EOF` marker, and plan retirement of legacy shims and the unused beta copy.

---

## 2. Policy & Doc Violations

> **Disclosure note:** Unfixed security findings identified during this policy audit are omitted from this public report and tracked privately under `SECURITY.md`.

### [Medium] `dmsMonitor/driver.groovy` throws on presence transitions (`deviceName` undefined) and logs debug output unconditionally

- **Status:** Still present on `main` (`9f65e74`)
- **Evidence:**
  - `dmsMonitor/driver.groovy:61,85` (`a0aeba8`, `2025-06-09`): `sendEvent(name: "presence", value: "not present", linkText: deviceName, descriptionText: descriptionText)` and the corresponding `"present"` event reference `deviceName`, which is never defined in the driver (`device.displayName` is used on `L59,83`).
  - `dmsMonitor/driver.groovy:74-76` (`a0aeba8`, `2025-06-09`): `httpGetCallback()` calls `log.debug` three times unconditionally on every response, bypassing the driver's own `log(msg)` wrapper (`L36-40`) and contradicting `dmsMonitor/README.md:20` ("Optional debug logging").
  - `dmsMonitor/driver.groovy:56` (`a0aeba8`, `2025-06-09`): `state.tryCount = state.tryCount + 1` lacks a null guard (`(state.tryCount ?: 0) + 1`) if `refresh()` runs before `updated()`, and `L50` (`schedule("0 */${snitchInterval} * ? * *", refresh)`) generates an invalid Quartz cron expression if `snitchInterval <= 0` or `>= 60`.
- **Impact:** If the hub misses 3 heartbeats or recovers online in `dmsMonitor`, then `sendEvent` throws `MissingPropertyException` for `deviceName` instead of reporting offline/online presence; meanwhile every heartbeat poll writes three `log.debug` entries even with debug logging turned off.
- **Follow-up:** Open a follow-up issue to fix the undefined `deviceName` crash, debug-logging gate, null `tryCount` handling, and schedule interval validation in `dmsMonitor/driver.groovy`.

### [Medium] `cloudflareDnsUpdater` and `dnsMadeEasyUpdater` contradict their `Notification` capability docs, and `dnsMadeEasyUpdater` ignores unchanged-IP and error-body checks

- **Status:** Still present on `main` (`9f65e74`)
- **Evidence:**
  - **Broken `Notification` capability contract:** Both `cloudflareDnsUpdater/driver.groovy:7,271` (`0fac884`, `2026-05-06`; `cloudflareDnsUpdater/README.md:125`) and `dnsMadeEasyUpdater/driver.groovy:5,72` (`a0aeba8`, `2025-06-09`; `dnsMadeEasyUpdater/README.md:94-95`) declare `capability "Notification"` and state the driver *"fires a `deviceNotification()` event"* for Rule Machine / Notification app, yet neither driver defines the required `deviceNotification(String text)` command; both call `sendNotificationEvent(...)` instead.
  - **Unchanged-IP and error-body bugs in `dnsMadeEasyUpdater`:** `dnsMadeEasyUpdater/driver.groovy:53-75` (`a0aeba8`, `2025-06-09`) computes `ipChanged` (`L55`) only to guard a log line (`L57`) and notification (`L70`); it still executes the DNS Made Easy HTTP update (`L64`) on every scheduled interval even when the public IP has not changed. Moreover, `L65-67` treats any HTTP 200 response as `"DNS update successful"` without checking DNS Made Easy's plain-text response body (e.g., `success` vs `badauth` / `error-record-id`), and `L28` logs `log.debug` unconditionally in `updated()` while `L57` gates `log.info` on `logEnable`.
  - **Cron interval bounds:** Both drivers schedule `"0 0/${freq} * * * ?"` (`cloudflareDnsUpdater/driver.groovy:67`, `dnsMadeEasyUpdater/driver.groovy:38`), which is invalid in Quartz cron whenever `updateFrequency >= 60`.
- **Impact:** If a hub owner selects either DDNS driver as a Hubitat `Notification` device, sets `updateFrequency >= 60`, or runs `dnsMadeEasyUpdater` with an unchanged IP or invalid credentials, then notification/schedule calls fail, redundant DDNS requests fire on every tick, and authentication errors report as successful updates.
- **Follow-up:** Open a follow-up issue to reconcile `Notification` capability implementation/docs, bound `updateFrequency`, skip unchanged-IP updates, and check DNS Made Easy response bodies in both DDNS drivers.

### [Medium] `signalbricksIntegration` allocates slot `0` when `minCodePosition` is left at its default `0`, contradicting its documented slot-1 floor

- **Status:** Still present on `main` (`9f65e74`)
- **Evidence:** `signalbricksIntegration/app.groovy:52` (`b9dafc8`, `2026-03-26`) declares `minCodePosition` with `defaultValue: 0`, and `sbAppInfo()` (`L669`, `33be542`, PR #50, `2026-10-29`) states `// Unset = 0: the app may then write any slot from slot 1 up`. However, `helperFindCodePositions()` (`L2572`, `b9dafc8`, `2026-03-26`) loops `for (int i = minCodePosition; i <= lock.currentValue('maxCodes'); i++)`, starting at `i = 0` whenever `minCodePosition == 0`. Every `reconcileDoorCodes` test in `signalbricksIntegration/tests/IntegrationHarness.groovy:130,165,1453` overrides `app.minCodePosition = 50`, hiding the default. On 1-indexed drivers such as `signalbricksYaleLock/driver.groovy:42,1152` (`bc09211`, PR #107, `2026-12-07`), slot `0` is rejected (`slot 0 is not a user slot (1 to 250); not sent`).
- **Impact:** If an operator leaves `Minimum Code Position` at its default `0`, then `signalbricksIntegration` schedules `setCode(0, ...)` for the first booking, causing 1-indexed lock drivers to reject the write while `verifySetCode` retries indefinitely.
- **Follow-up:** Open a follow-up issue to ensure `signalbricksIntegration/app.groovy` starts slot allocation at slot 1 when `minCodePosition` is `0` and add a regression test in `IntegrationHarness.groovy`.

### [Low] Canonical READMEs, app UI copy, and driver fingerprints drifted behind current code and CI

- **Status:** Still present on `main` (`9f65e74`)
- **Evidence:**
  1. **Root `README.md:109,117-118`** (`d6ff5a8`, PR #11, `2026-10-26`; `bc09211`, PR #107, `2026-12-07`): describes CI's Groovy compile check and local Docker command using only `groovy:4.0-jdk17`, omitting the `groovy:2.4-jdk8` compile job added in `82e092a` (PR #102, `2026-11-30`, `.github/workflows/ci.yml:19,74-80`).
  2. **`signalbricksTelemetry/README.md:244`** (`85d8211`, PR #67, `2026-11-05`): broken Troubleshooting anchor `[Locks with encrypted codes](#locks-with-encrypted-codes)` — no matching heading exists in the file.
  3. **`signalbricksTelemetry/app.groovy:64,447`** (`8661468`, PR #42, `2026-10-29`; `ff84a6e`, PR #83, `2026-11-16`): doc header and UI help paragraph still list only `G:` and `GT:` booking prefixes, omitting `GO:` documented in `signalbricksTelemetry/README.md:187` since `2cd92ba` (PR #88, `2026-11-19`, Telemetry `1.9.2`).
  4. **`cloudflareDnsUpdater/README.md:89-103`** (`0fac884`, `2026-05-06`): Status attribute table omits `lookup exception: ...` and `update exception: ...` emitted at `cloudflareDnsUpdater/driver.groovy:144,214,277`.
  5. **`signalbricksYaleLock/driver.groovy:154,158`** (`bc09211`, PR #107, `2026-12-07`): ZW2 fingerprints `05D1` and `09D1` carry `deviceJoinName` typo `YRD10` / `YRD10-F` instead of `YRD410` / `YRD410-F` (contradicting `signalbricksYaleLock/README.md:10` and ZW3 lines `L162,166`).
- **Impact:** If contributors or operators rely on the README CI command, troubleshooting links, UI prefix help text, status table, or fingerprint names, then they run an incomplete local compile check, hit dead links, or see stale prefix rules and device names.
- **Follow-up:** Open a follow-up issue to bring root `README.md`, `signalbricksTelemetry/README.md`, `signalbricksTelemetry/app.groovy` UI copy, `cloudflareDnsUpdater/README.md`, and `signalbricksYaleLock/driver.groovy` fingerprint labels into alignment with code and CI.

### [Info] Already-fixed security and HPM policy items on `main` (README-level summary)

- **Status:** Fixed on `main` (per commits below); **unfixed security findings from this audit are tracked privately under `SECURITY.md`**.
- **Evidence:**
  - **Public-repo security governance:** `85d8211` (PR #67, `2026-11-05`) added `SECURITY.md` and `CONTRIBUTING.md`, neutralized test/doc fixtures, and shortened release notes.
  - **Already-fixed security items (README level):** Twelve fixed security-adjacent commits across `signalbricksIntegration` and `signalbricksTelemetry` landed on `main` — `76fb8c2` (PR #5, `2026-10-23`), `b93050d` (PR #7, `2026-10-26`), `488516d` (PR #21, `2026-10-27`), `fbb3a7a` (PR #39, `2026-10-29`), `2eb13fa` (PR #53, `2026-10-30`), `4bcc129` (PR #68, `2026-11-05`), `3807c9d` (PR #69, `2026-11-05`), `7afeb91` (PR #72, `2026-11-05`), `4715c6e` (PR #76, `2026-11-06`), `2cd92ba` (PR #88, `2026-11-19`), `7332115` (PR #94, `2026-11-20`), and `4799204` (PR #108, `2026-12-08`) — already catalogued in `docs/audits/2026-12-bug-tracing.md` §4.
  - **Already-fixed HPM manifest compliance:** Missing Cloudflare index entry and basic validation fixed in `d6ff5a8` (PR #11, `2026-10-26`); HPM manifest schema, category, and tag validation fixed in `0e6b261` (PR #75, `2026-11-06`) — see `docs/audits/2026-12-bug-tracing.md` §3. (Remaining CI gaps — Groovy 2.4 harness execution, `groovy-parse-check.groovy` regex auto-stubbing, `check-manifests.py` driver-version skip, and un-bumped source edits — are detailed in `docs/audits/2026-12-agent-engineering.md` §1, §4 and `docs/audits/2026-12-bug-tracing.md` §1, §3.)
- **Impact:** If contributors follow `CONTRIBUTING.md` and `SECURITY.md` consistently, then public history describes user-visible changes while unfixed vulnerabilities stay out of public view until fixed.
- **Follow-up:** Track remaining unfixed security findings through the private tracker per `SECURITY.md`.

---

## 3. North-Star Alignment

Stated repository north star (`README.md:3`): *"enable capabilities not natively available in Hubitat — with a focus on **local execution**, **stability**, and **simplicity**."*

### [Medium] More than half of recent PRs (`17 of 30`, `56.7%`) patch symptoms of structural debt rather than advancing north-star goals

- **Status:** Ongoing trend on `main` (`9f65e74`)
- **Evidence:** Across the **30 most recent non-audit PRs** (`f86dc28` PR #54 on `2026-11-04` through `4799204` PR #108 on `2026-12-08`), commit types break down as **17 `fix` (56.7%)**, **9 `feat` (30.0%)**, **2 `chore` (6.7%)**, **1 `docs` (3.3%)**, and **1 `test` (3.3%)** (across all 77 repo commits: 32 `fix`, 31 `feat`, 7 `docs`, 4 `chore`, 1 `test`, 1 `ci`, 1 `release`):
  - **PRs clearly advancing north-star goals:** Maker-API-free lock and device control (`d421009` PR #81 `2026-11-16`, `7ab2d03` PR #85 `2026-11-17`), local endpoint registration directly advancing *local execution* (`9f0d2ae` PR #92 `2026-11-20`), daily device-state repair (`1ce9e93` PR #100 `2026-11-27`), native Yale lock driver with first-gen Assure support (`bc09211` PR #107 `2026-12-07`), public-repo security governance (`85d8211` PR #67 `2026-11-05`), and dead-webhook removal (`46dfa92` PR #87 `2026-11-18`).
  - **PRs patching structural debt / follow-up churn:** Integration's 9-release lock-code fix-on-fix chain (`f86dc28` PR #54 through `93efb11` PR #99), Telemetry sibling parity catch-up (`7afeb91` PR #72, `4715c6e` PR #76, `2cd92ba` PR #88, `4799204` PR #108), same-day settings-schema replacement (`d421009` PR #81 -> `ff84a6e` PR #83, +3h 38m), un-bumped cross-package release follow-up (`2cd92ba` PR #88 -> `bf06c8f` PR #89), and Groovy 2.4 hub-install emergency fix (`1ce9e93` PR #100 -> `82e092a` PR #102) — full timeline in `docs/audits/2026-12-bug-tracing.md` §1–§3.
- **Impact:** If new features continue shipping onto two 3k–3.8k-line monoliths without Groovy 2.4 harness execution, shared test sandboxes, or a unified lock-driver quirk matrix, then over half of engineering cycles remain absorbed by reactive hotfixes and parity catch-up rather than advancing *stability* and *simplicity*.
- **Follow-up:** Open a follow-up issue to schedule the systemic CI and harness guardrails ahead of the next round of SignalBricks feature work.

### [Medium] Unused process ceremony persists while high-value CI and simplicity guardrails remain absent

- **Status:** Still present on `main` (`9f65e74`)
- **Evidence:**
  - **Unused beta-channel ceremony:** `signalbricksTelemetry/beta/app.groovy` (3,778 lines) has differed from `app.groovy` in **0 of 52 commits** since `61bd0b6` (PR #15, `2026-10-26`), yet CI and `check-manifests.py` still require duplicating every Telemetry diff and executing 9 redundant harness runs + 2 redundant compile checks on every PR (see `docs/audits/2026-12-agent-engineering.md` §2–§3). Even major breaking/schema changes (`d421009` `1.8.0` -> `ff84a6e` `1.9.0`) bypassed the beta channel and shipped straight to `main`.
  - **Boilerplate version-bump ceremony:** 12 of 17 harnesses hardcode app version strings, causing 146 version-only file edits across 36 of 60 PRs (see `docs/audits/2026-12-agent-engineering.md` §2).
  - **Missing real guardrails:** Simultaneously, CI still runs harnesses only on Groovy 4.0 (`.github/workflows/ci.yml:32-57`), auto-stubs arbitrary `hubitat.*` names (`.github/scripts/groovy-parse-check.groovy:18-25`), skips drivers with no declared version (`.github/scripts/check-manifests.py:178-188`), and does not flag source edits that forget a version/manifest bump (`2cd92ba` PR #88 -> `bf06c8f` PR #89).
- **Impact:** If contributors continue paying PR and CI overhead for an unused beta duplicate and hardcoded test versions while real compatibility and release checks remain absent, then process ceremony slows delivery without protecting hub stability.
- **Follow-up:** Open a follow-up issue to retire or skip identical `beta/` CI runs, read app versions dynamically in harnesses, and add a CI check requiring version bumps on package source edits.

### [Low] Legacy utility drivers remain published in `repository.json` with zero tests and unmaintained defects

- **Status:** Still present on `main` (`9f65e74`)
- **Evidence:** `dmsMonitor` (`a0aeba8`, `2025-06-09`), `dnsMadeEasyUpdater` (`a0aeba8`, `2025-06-09`), and `cloudflareDnsUpdater` (`0fac884`, `2026-05-06`) are listed as active HPM packages in `repository.json:6-28` and root `README.md:9-40`, yet have 0 harnesses under `*/tests/`, 0 source-version checks in `.github/scripts/check-manifests.py:178-188`, and 0 functional commits since initial release. As a result, defects in §2 (`deviceName` undefined, broken `Notification` capability, unconditional `log.debug`, unchanged-IP hammering) persisted 7–18 months undetected.
- **Impact:** If unmaintained drivers remain advertised in `repository.json` with zero automated tests, then hub owners installing them via HPM encounter runtime crashes and doc contradictions that undermine the repository's *stability* promise.
- **Follow-up:** Open a follow-up issue to add basic Groovy harnesses and `getDriverVersion()` declarations for the three legacy drivers (or explicitly mark them legacy/archived).

---

## Top 10 Ranked Fixes

### Safe Quick Wins (Low Risk, Independent PRs)

| Rank | Fix | Target Area | Addresses |
| --- | --- | --- | --- |
| **1** | **Remediate unfixed security findings tracked privately under `SECURITY.md`** | Private tracker | Principle #7 (Security & secret handling) |
| **2** | **Fix `dmsMonitor/driver.groovy` `deviceName` crash, unconditional `log.debug`, null `tryCount`, and cron bounds** | `dmsMonitor/driver.groovy` | Principles #2, #8, #10 |
| **3** | **Fix slot-0 allocation when `minCodePosition` is default `0` in `signalbricksIntegration/app.groovy` (with harness test)** | `signalbricksIntegration/app.groovy`, `IntegrationHarness.groovy` | Principle #4 |
| **4** | **Fix `cloudflareDnsUpdater` & `dnsMadeEasyUpdater` (`Notification` contract, IP-unchanged skip, DME response check, cron bounds, `logsOff`, dead `JsonSlurper` import)** | `cloudflareDnsUpdater/`, `dnsMadeEasyUpdater/` | Principles #8, #10; dead code |
| **5** | **Sync canonical docs, UI copy, and Yale fingerprint labels** (`README.md` Groovy 2.4 check, `signalbricksTelemetry/README.md:244` broken anchor, `signalbricksTelemetry/app.groovy:64,447` `GO:` text, `cloudflareDnsUpdater/README.md` status table, `signalbricksYaleLock/driver.groovy:154,158` `YRD410` typo, stale `// EOF` & `sbMaxSetCodeAttempts` comments) | Docs, `signalbricksTelemetry/app.groovy`, `signalbricksYaleLock/driver.groovy`, `signalbricksIntegration/app.groovy` | Principle #11; dead markers |
| **6** | **Add a default-off 30-minute debug-logging toggle to `signalbricksIntegration`** | `signalbricksIntegration/app.groovy` | Principle #8 |

### Major-Version / Structural Refactors

| Rank | Fix | Target Area | Addresses |
| --- | --- | --- | --- |
| **7** | **Harden CI guardrails** — run harnesses in one `groovy:2.4-jdk8` container (skipping identical `beta/`), replace `groovy-parse-check.groovy` regex auto-stubbing with an explicit Hubitat class allow-list, require driver version checks and source-change version bumps in `check-manifests.py`, and remove dead `.gitleaksignore:4` | `.github/workflows/ci.yml`, `.github/scripts/*`, `.gitleaksignore` | Principles #2, #3, #9 (also in `2026-12-agent-engineering.md` & `2026-12-bug-tracing.md`) |
| **8** | **Extract one shared Hubitat test sandbox per app with unified `atomicState`/`runIn` contracts, dynamic version reads, a shared lock-driver quirk matrix, and minimal legacy-driver harnesses** (retiring the `codeLocks` compatibility shim and expanding `ModelsHarness.groovy`) | `*/tests/*Harness.groovy` | Principles #2, #3 (also in `2026-12-agent-engineering.md` & `2026-12-bug-tracing.md`) |
| **9** | **Deduplicate shared SignalBricks subsystems (OAuth, Reconnect, retry backoff, HTML rendering, `lockCodes` parsing, null-state guards) and standardize `state` vs. `atomicState` across Integration and Telemetry** | `signalbricksIntegration/app.groovy`, `signalbricksTelemetry/app.groovy` | Principles #2, #3; monolith/copy-paste drift |
| **10** | **Rationalize long-term packaging & legacy I/O** — either adopt the HPM beta channel for schema/multi-PR rollouts or retire the unused `beta/app.groovy` copy, convert `cloudflareDnsUpdater` and `dnsMadeEasyUpdater` to non-blocking `asynchttp*`, and document a single namespace convention for future packages (preserving existing HPM Match Up namespaces) | `signalbricksTelemetry/beta/`, legacy DDNS drivers, `CONTRIBUTING.md` | Principles #1, #3; north-star alignment |

---

## Unverified

The following items were **not available to this audit** from the local checkout and git history:

1. **Live Hubitat hub runtime behaviour:** No Hubitat Elevation hub was available to verify runtime behaviour of `dmsMonitor/driver.groovy`'s `deviceName` lookup, `Notification` capability invocation in Rule Machine, `minCodePosition == 0` on non-Yale built-in lock drivers, or Quartz cron rejection for `updateFrequency >= 60`.
2. **Groovy 2.4 / 4.0 harness and compile execution:** Docker daemon is unavailable and `groovy` is not installed locally, so neither `groovy-parse-check.groovy` nor the 17 test harnesses could be executed in this environment.
3. **Live `gitleaks` history scan:** `gitleaks` is not installed locally, so secret-scan status across full git history could not be executed in this environment.
4. **GitHub PR review threads, linked issue descriptions, and Actions run logs:** Only local git commits and files were accessible; PR discussions, private-fork context, issue acceptance criteria, and CI run durations were not available to this audit.
5. **External SignalBricks platform and dispatcher expectations:** The SignalBricks dispatcher and platform repository (`signalbricks/platform`) are outside this repository and were not available to this audit (for example, whether any live hub still runs pre-1.3.5 `signalbricksIntegration` requiring `refreshDoorCodes`/`tryRefreshDoorCodes`).
