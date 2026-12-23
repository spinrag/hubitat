# Audit: Stated Principles and Docs vs. Actual Code

- **Repository:** `spinrag/hubitat`
- **Audit date:** 2026-12-23
- **Audited ref:** `main` at `9f65e74` (`2026-12-23`, PR #111)
- **Audit window:** Full repository history (`a0aeba8` on `2025-06-09` through `9f65e74` on `2026-12-23`, **77 commits** total: **75 non-audit commits** plus 2 December 2026 audit PRs #110 and #111), with a per-PR north-star table covering the **30 most recent non-audit PRs** (`f86dc28` PR #54 on `2026-11-04` through `4799204` PR #108 on `2026-12-08`).
- **Disclosure note:** Per `CONTRIBUTING.md:9-17` and `SECURITY.md:3-11`, any unfixed security findings on `main` are omitted from this public report, tracked privately, and cannot be verified from this repository. Already-fixed security items are listed at README level by PR, SHA, and date only.
- **Cross-reference note:** Two December 2026 audits already live on `main` — [`docs/audits/2026-12-agent-engineering.md`](2026-12-agent-engineering.md) (`9b7a08c`, PR #110, `2026-12-22`) and [`docs/audits/2026-12-bug-tracing.md`](2026-12-bug-tracing.md) (`9f65e74`, PR #111, `2026-12-23`). Points already covered there are cited briefly alongside exact `9f65e74` `file:line` citations rather than re-audited in full.

---

## Scope Notes (Parts of the Brief That Do Not Apply)

- **No standalone ADR, architecture, or roadmap documents:** This repository has no `docs/adr/`, architecture spec, or roadmap file (`docs/audits/` contains only the two December 2026 audits). Stated principles, invariants, and policies are drawn directly from `README.md`, `CONTRIBUTING.md`, `SECURITY.md`, the 6 package `README.md` files, 3 `CHANGELOG.md` files, 6 `packageManifest.json` files, `repository.json`, and top-of-file doc headers.
- **Hubitat single-file platform constraint:** Hubitat Elevation installs each app or driver as one Groovy file (unless packaged as Hubitat Bundles/Libraries, which none of these packages use). Single-file packaging is therefore a platform constraint rather than an arbitrary layering error; architecture drift is audited around monolith growth, copy-paste duplication across sibling apps, competing patterns, and dead code within that constraint.
- **Package-scoped vs. repo-wide promises:** Several stated rules apply to specific packages rather than the whole repository (for example, non-blocking async HTTP is promised for DMS Monitor at `README.md:26` / `dmsMonitor/README.md:21` and for SignalBricks Telemetry at `README.md:67`, and 30-minute debug auto-off is documented for SignalBricks Telemetry at `signalbricksTelemetry/README.md:245`). Each package is scored only against the principles that apply to it.
- **Legacy utility drivers have minimal commit history:** `dmsMonitor` (`a0aeba8`, `2025-06-09`), `dnsMadeEasyUpdater` (`a0aeba8`, `2025-06-09`), and `cloudflareDnsUpdater` (`0fac884`, `2026-05-06`) have no test harnesses and were modified only once since initial release (`0e6b261`, PR #75, `2026-11-06`, HPM manifest metadata).
- **Local runtime and GitHub metadata unavailable:** No live Hubitat hub, running Docker daemon, local `groovy` or `gitleaks` binary, or GitHub PR/issue/Actions logs were available to this audit (see [Unverified](#unverified)).

---

## Blunt Pass / Fail Scorecard per Stated Principle

Every row is scored strictly on evidence verifiable in this repository at `9f65e74`.

| Principle / Stated Invariant | Source Doc (`file:line` at `9f65e74`) | Verdict | Exact Code / CI Evidence at `9f65e74` & Commit Status |
| --- | --- | --- | --- |
| **1. Local execution & package-stated async HTTP** | `README.md:3,26,67`; `dmsMonitor/README.md:21`; `signalbricksTelemetry/README.md:23`; `dnsMadeEasyUpdater/README.md:33` | **PASS** | The two packages whose docs promise non-blocking HTTP keep that promise: `dmsMonitor/driver.groovy:71` (`a0aeba8`, `2025-06-09`) uses `asynchttpGet`, and `signalbricksTelemetry/app.groovy:967,1372,1900,3483,3765` (`ffe2b43` PR #4 `2026-10-23` through `d421009` PR #81 `2026-11-16`) uses `asynchttpPost` and added local endpoint registration (`9f0d2ae`, PR #92, `2026-11-20`). The two DDNS drivers make no async-HTTP promise and use synchronous `httpGet`/`httpPut` (`cloudflareDnsUpdater/driver.groovy:108,169,245`; `dnsMadeEasyUpdater/driver.groovy:51,66`), tracked as an architecture divergence in §1. |
| **2. Stability & Hubitat Groovy 2.4 compatibility** | `README.md:3`; `signalbricksIntegration/README.md:98`; `signalbricksTelemetry/README.md:30` | **FAIL** | CI added a Groovy 2.4 compile check at `.github/workflows/ci.yml:19,76-80` (`82e092a`, PR #102, `2026-11-30`), but `jobs.harness` (`.github/workflows/ci.yml:24-59`) still runs only `GROOVY_IMAGE` (`groovy:4.0-jdk17`, `.github/workflows/ci.yml:17`) and `.github/scripts/groovy-parse-check.groovy:21-25` (`bc09211`, PR #107, `2026-12-07`) auto-stubs arbitrary `hubitat.*` names (see `2026-12-agent-engineering.md` §1). `dmsMonitor/driver.groovy:68,93` (`a0aeba8`, `2025-06-09`) references undeclared `deviceName`. Still present on `main`. |
| **3. Simplicity & avoiding redundant structural drift** | `README.md:3`; `signalbricksTelemetry/README.md:19` | **FAIL** | `signalbricksIntegration/app.groovy` (3,076 lines) and `signalbricksTelemetry/app.groovy` (3,778 lines) copy-paste OAuth, Reconnect, retry, and HTML subsystems (`signalbricksIntegration/app.groovy:2615-2634,2795-2849,2987-2999,3048-3076` vs `signalbricksTelemetry/app.groovy:1060-1085,1159-1171,1283-1312,1399-1447`), and 17 copy-pasted harnesses carry divergent stubs and hardcoded version strings (`signalbricksTelemetry/tests/LockManagementHarness.groovy:8,14-15`; see `2026-12-agent-engineering.md` §1–§2). Still present on `main`. |
| **4. Telemetry privacy defaults & opt-in control** | `README.md:66`; `signalbricksTelemetry/README.md:5,154,229` | **PASS (with activation nuance)** | `subscribeToEvents()` (`signalbricksTelemetry/app.groovy:840-859`) never subscribes to `lockCodes`. All five opt-in inputs default to `false` (`signalbricksTelemetry/app.groovy:445,449,473,474,497`). Activation paths differ by setting: `syncFeatures()` (`signalbricksTelemetry/app.groovy:542-589`) gates `lockManagementEnabled`, `lockControlEnabled`, and `deviceControlEnabled` behind `Done` (`applyOn`); `includeDoorCodes` (`signalbricksTelemetry/app.groovy:497`, `submitOnChange: true`) is read directly in `sanitizeData()` (`signalbricksTelemetry/app.groovy:987`); `fullControlEnabled` (`signalbricksTelemetry/app.groovy:449`) is read directly in `fullControlAllowedIds()` (`signalbricksTelemetry/app.groovy:2262-2266`) and can be migrated to `true` from legacy `fullControlLocks` in `migrateSettings()` (`signalbricksTelemetry/app.groovy:705,728`). Live `submitOnChange` timing is [Unverified](#unverified). |
| **5. Yale lock driver non-destructive code & model-gating guarantees** | `README.md:79-81`; `signalbricksYaleLock/README.md:16-18,29-30` | **PASS** | `signalbricksYaleLock/driver.groovy:207-268` (`bc09211`, PR #107, `2026-12-07`) never clears, deletes, or rewrites codes on install, Configure, Save Preferences, or driver switch; `MODELS` (`signalbricksYaleLock/driver.groovy:65-70`) and `paramSupported`/`paramWritable` (`signalbricksYaleLock/driver.groovy:373-381`) gate unsupported settings; the driver keeps PINs out of logs. (Minor fingerprint label typo in §2; test gaps cited from `2026-12-agent-engineering.md` §1.) |
| **6. Public-repo security governance & secret-scan CI (public repo evidence only)** | `CONTRIBUTING.md:9-17`; `SECURITY.md:3-11`; `README.md:111` | **PASS (public controls; 1 stale ignore entry)** | Public governance docs (`SECURITY.md`, `CONTRIBUTING.md`) landed in `85d8211` (PR #67, `2026-11-05`), CI runs `gitleaks` over full history (`.github/workflows/ci.yml:93-110`, `d6ff5a8` PR #11 `2026-10-26`), and 12 security-adjacent commits landed on `main` (see §2). One stale pre-squash fingerprint remains at `.gitleaksignore:4` (`d6ff5a8`, PR #11, `2026-10-26`; see `2026-12-agent-engineering.md` §1). Evaluated on public repository evidence only; see the top Disclosure note. |
| **7. Package-stated debug logging controls** | `dmsMonitor/README.md:23`; `signalbricksTelemetry/README.md:245`; `signalbricksYaleLock/driver.groovy:200-201` | **FAIL** | Telemetry (`signalbricksTelemetry/app.groovy:501,834-837,3776`) and Yale Lock (`signalbricksYaleLock/driver.groovy:200-201,234,326-330,1848-1849`) match their documented 30-minute auto-off debug toggles. However, `dmsMonitor/driver.groovy:79-81` (`a0aeba8`, `2025-06-09`) calls `log.debug` unconditionally on every response, contradicting `dmsMonitor/README.md:23` ("Optional debug logging"), and `dnsMadeEasyUpdater/driver.groovy:29,59` (`a0aeba8`, `2025-06-09`) logs `log.debug` unconditionally in `updated()` while gating `log.info` on `logEnable`. Still present on `main`. |
| **8. HPM manifest parity & CI checks** | `README.md:108-111,122`; `CONTRIBUTING.md:22-23` | **FAIL** | HPM schema, category, and tag checks were fixed in `0e6b261` (PR #75, `2026-11-06`, `.github/scripts/check-manifests.py:31-55,136-160,219-226`). However, `.github/scripts/check-manifests.py:178-182` (`d6ff5a8`, PR #11, `2026-10-26`) silently skips drivers that declare no version in source (leaving all 3 legacy drivers unchecked; see `2026-12-agent-engineering.md` §1), and no CI check flags package source edits that omit a version bump (a release-process gap shown by `2cd92ba` PR #88 -> `bf06c8f` PR #89, `2026-11-19`, not a `CONTRIBUTING.md:23` violation). Still present on `main`. |
| **9. Legacy driver documented contracts** | `cloudflareDnsUpdater/README.md:82-94,119`; `dmsMonitor/README.md:22-23`; `dmsMonitor/CHANGELOG.md:7`; `dnsMadeEasyUpdater/README.md:87-88` | **FAIL** | `dmsMonitor/driver.groovy:68,93` references undeclared `deviceName`, uses `state.tryCount > 3` (`dmsMonitor/driver.groovy:65`) vs `dmsMonitor/CHANGELOG.md:7` ("after 3 missed attempts"), and logs unconditionally (`dmsMonitor/driver.groovy:79-81`); `cloudflareDnsUpdater/driver.groovy:8,273` and `dnsMadeEasyUpdater/driver.groovy:5,74` declare `capability "Notification"` and document `deviceNotification()` without defining that command; `dnsMadeEasyUpdater/driver.groovy:57-75` does not skip updates when unchanged and ignores `updateResp.data` on HTTP 200. Still present on `main`. |
| **10. Canonical docs & UI text match current code/CI** | `README.md:109,117-118`; `signalbricksTelemetry/README.md:185,244`; `signalbricksTelemetry/app.groovy:64,447` | **FAIL** | Root `README.md:109,117-118` omits CI's Groovy 2.4 compile job (`.github/workflows/ci.yml:19,76-80`, added in `82e092a`, PR #102, `2026-11-30`); `signalbricksTelemetry/README.md:244` (`85d8211`, PR #67, `2026-11-05`) has a broken anchor `#locks-with-encrypted-codes`; `signalbricksTelemetry/app.groovy:64,447` lists fewer booking-code prefixes than `signalbricksTelemetry/README.md:185`; `cloudflareDnsUpdater/README.md:82-94` omits exception statuses (`cloudflareDnsUpdater/driver.groovy:148,219,278`); `signalbricksYaleLock/driver.groovy:164,168` typos `YRD10`/`YRD10-F`. Still present on `main`. |

---

## 1. Architecture & Layer Drift

### [Medium] Growing single-file monoliths duplicate OAuth, Reconnect, retry, and HTML subsystems across sibling apps

- **Status:** Still present on `main` (`9f65e74`)
- **Evidence (at `9f65e74`):**
  - `signalbricksIntegration/app.groovy` grew from 1,268 lines (`b9dafc8`, `2026-03-26`) to **3,076 lines** (latest code edit `93efb11`, PR #99, `2026-11-23`), mixing Hubitat UI preferences/pages (`signalbricksIntegration/app.groovy:32-125,129-355`), REST endpoint mappings (`signalbricksIntegration/app.groovy:414-481`), booking/refresh orchestration, and inline HTML/CSS OAuth/Reconnect flows (`signalbricksIntegration/app.groovy:2586-3076`).
  - `signalbricksTelemetry/app.groovy` grew from 367 lines (`ffe2b43`, PR #4, `2026-10-23`) to **3,778 lines** (latest code edit `4799204`, PR #108, `2026-12-08`), mixing UI pages (`signalbricksTelemetry/app.groovy:364-505`), settings migration (`signalbricksTelemetry/app.groovy:680-757`), telemetry/hub-report pipelines, lock-code and device control, and OAuth/Reconnect HTML/CSS (`signalbricksTelemetry/app.groovy:1060-1447`).
  - `signalbricksYaleLock/driver.groovy` enters at **1,849 lines** (`bc09211`, PR #107, `2026-12-07`).
  - While single-file deployment is a Hubitat platform constraint, identical subsystems are copy-pasted and maintained independently between Integration and Telemetry: OAuth connect/reconnect flows (`signalbricksIntegration/app.groovy:2615-2634,2987-2999` vs `signalbricksTelemetry/app.groovy:1060-1085,1159-1171`), inline light/dark CSS confirmation pages (`signalbricksIntegration/app.groovy:3048-3076` vs `signalbricksTelemetry/app.groovy:1283-1312`), registration retry loops (`signalbricksIntegration/app.groovy:2795-2849` vs `signalbricksTelemetry/app.groovy:1399-1447`), and HTML escaping (`signalbricksIntegration/app.groovy:315` vs `signalbricksTelemetry/app.groovy:3772`). Sibling drift in null-state page guards (`signalbricksTelemetry/app.groovy:1175,1436,1978`) is already detailed in `docs/audits/2026-12-agent-engineering.md` §2 and `docs/audits/2026-12-bug-tracing.md` §1.
- **Impact:** If a protocol change, UI fix, or edge-case patch lands in OAuth, Reconnect, retry backoff, or page rendering in one SignalBricks app, then the sibling app silently diverges until patched in a separate release.
- **Follow-up:** Open a follow-up issue to extract shared SignalBricks subsystems into a Hubitat Library (or a CI-verified source assembly step) for the next major version.

### [Medium] Competing conventions across the 6 packages: 3 SignalBricks namespaces, 4 logging styles, and mixed sync/async HTTP

- **Status:** Still present on `main` (`9f65e74`)
- **Evidence (at `9f65e74`):**
  - **Namespaces:** The three SignalBricks packages declare three distinct Hubitat namespaces: `com.signalbricks.hubitat` (`signalbricksIntegration/app.groovy:21`, introduced in `b9dafc8`, `2026-03-26`), `spinrag` (`signalbricksTelemetry/app.groovy:279`, introduced in `ffe2b43`, PR #4, `2026-10-23`), and `signalbricks` (`signalbricksYaleLock/driver.groovy:126`, introduced in `bc09211`, PR #107, `2026-12-07`).
  - **Logging styles (4 competing models across packages, beyond package-specific doc violations in §2):**
    1. `signalbricksTelemetry/app.groovy:501,834-837,3776` (`ffe2b43`, PR #4, `2026-10-23`) and `signalbricksYaleLock/driver.groovy:200-201,234,326-330,1848-1849` (`bc09211`, PR #107, `2026-12-07`): debug/trace toggles default `false` and schedule `logsOff` after 1,800 s.
    2. `signalbricksIntegration/app.groovy:559,599,2052` (`b9dafc8`, `2026-03-26` through `93efb11`, PR #99, `2026-11-23`): no debug-logging preference; emits 50 unconditional `log.debug` and 10 unconditional `log.trace` calls.
    3. `cloudflareDnsUpdater/driver.groovy:35` (`0fac884`, `2026-05-06`) and `dnsMadeEasyUpdater/driver.groovy:18,29,59` (`a0aeba8`, `2025-06-09`): `logEnable` defaults `true` with no scheduled auto-off (neither driver's README promises auto-off).
    4. `dmsMonitor/driver.groovy:26,36-40,79-81` (`a0aeba8`, `2025-06-09`): `enableDebugLogging` defaults `false` with no auto-off, while `httpGetCallback` bypasses `log()`.
  - **Sync vs. async HTTP:** `dmsMonitor/driver.groovy:71` (`a0aeba8`, `2025-06-09`) and `signalbricksTelemetry/app.groovy:967,1372,1900,3483,3765` use `asynchttpGet`/`asynchttpPost` (matching their package docs at `README.md:26,67`), whereas `dnsMadeEasyUpdater/driver.groovy:51,66` (`a0aeba8`, `2025-06-09`) and `cloudflareDnsUpdater/driver.groovy:108,169,245` (`0fac884`, `2026-05-06`) use synchronous `httpGet`/`httpPut` (note Cloudflare runs only `httpGet(ipSource)` on every tick at `cloudflareDnsUpdater/driver.groovy:169`; `lookupRecord()` at `cloudflareDnsUpdater/driver.groovy:71,208` and `pushUpdate()` at `cloudflareDnsUpdater/driver.groovy:215,245` run conditionally when the record ID is uncached or the IP changed, `cloudflareDnsUpdater/driver.groovy:197-215`).
  - **Competing state & test-stub patterns (already audited):** Mixed `state`/`atomicState` storage (`signalbricksIntegration/app.groovy:493,516-517,2180` vs `signalbricksIntegration/app.groovy:165,543,1854`) and 3-way `atomicState`/`runIn` stub drift across 17 harnesses (`signalbricksTelemetry/tests/LockManagementHarness.groovy:8,14-15`) are detailed in `docs/audits/2026-12-agent-engineering.md` §1–§2 and `docs/audits/2026-12-bug-tracing.md` §2.
- **Impact:** If contributors maintain six packages with four logging models, three SignalBricks namespaces, and mixed HTTP/state/stub conventions, then fixes and reviews face recurring cross-package inconsistency.
- **Follow-up:** Open a follow-up issue to add a default-off debug-logging toggle to `signalbricksIntegration/app.groovy` and evaluate async HTTP and logging consistency across the legacy drivers.

### [Low] Dead imports, stale markers, and leftover compatibility shims remain on `main`

- **Status:** Partially fixed — unused outbound webhook/registration in `signalbricksIntegration` was **Fixed in `46dfa92` (PR #87, `2026-11-18`, Integration `1.4.17`)**; items below are **Still present on `main` (`9f65e74`)**.
- **Evidence (at `9f65e74`):**
  - `cloudflareDnsUpdater/driver.groovy:2` (`0fac884`, `2026-05-06`): `import groovy.json.JsonSlurper` is never referenced in the file.
  - `signalbricksIntegration/app.groovy:2584` (`b9dafc8`, `2026-03-26`; `40005e2`, PR #35, `2026-10-27`): stale `// EOF` marker sits 492 lines before end of file (the OAuth/Connect/Reconnect section was appended below it).
  - `signalbricksIntegration/app.groovy:1085-1093` (`ba69ce7`, PR #25, `2026-10-27`): legacy pre-1.3.5 midnight-refresh upgrade stubs (`refreshDoorCodes`, `tryRefreshDoorCodes`) remain 18 releases later (whether any active hub still runs pre-1.3.5 is [Unverified](#unverified)).
  - **Already audited artifacts:** `codeLocks` compatibility shims across 6 Telemetry harnesses (`signalbricksTelemetry/tests/LockManagementHarness.groovy:8,14-15`, `ff84a6e`, PR #83, `2026-11-16`) and stale `.gitleaksignore:4` pre-squash SHA (`d6ff5a8`, PR #11, `2026-10-26`) are detailed in `docs/audits/2026-12-agent-engineering.md` §1–§2.
- **Impact:** If contributors read stale markers or carry dead imports and obsolete test shims across PRs, then maintenance noise accumulates without functional benefit.
- **Follow-up:** Open a follow-up issue to remove the unused `JsonSlurper` import, stale `// EOF` marker, and dead `.gitleaksignore:4` entry, and plan retirement of legacy shims and pre-1.3.5 stubs.

---

## 2. Policy & Doc Violations

> **Disclosure note:** Per `CONTRIBUTING.md:9-17` and `SECURITY.md:3-11`, any unfixed security findings on `main` are omitted from this public report, tracked privately, and cannot be verified from this repository.

### [Medium] `dmsMonitor/driver.groovy` references undeclared `deviceName`, contradicts its debug-logging and threshold docs, and lacks null/range guards

- **Status:** Still present on `main` (`9f65e74`)
- **Evidence (at `9f65e74`, all introduced in `a0aeba8`, `2025-06-09`):**
  - `dmsMonitor/driver.groovy:68,93`: both `sendEvent(name: "presence", ..., linkText: deviceName, descriptionText: descriptionText)` calls pass an undeclared property `deviceName` (`device.displayName` is used on `dmsMonitor/driver.groovy:66,91`; `deviceName` is not declared anywhere in the driver).
  - `dmsMonitor/driver.groovy:79-81`: `httpGetCallback()` calls `log.debug` three times unconditionally on every response, bypassing the driver's own `log(msg)` helper (`dmsMonitor/driver.groovy:36-40`) and contradicting `dmsMonitor/README.md:23` ("Optional debug logging").
  - `dmsMonitor/driver.groovy:63,65`: `refresh()` computes `state.tryCount = state.tryCount + 1` with no null guard (if `refresh()` runs before `updated()` sets `state.tryCount = 0` at `dmsMonitor/driver.groovy:52`), and the offline check is `state.tryCount > 3` (`dmsMonitor/driver.groovy:65`, i.e., after 4 consecutive attempts rather than the 3 stated in `dmsMonitor/CHANGELOG.md:7`).
  - `dmsMonitor/driver.groovy:56`: `schedule("0 */${snitchInterval} * ? * *", refresh)` interpolates `snitchInterval` directly into the cron minutes field with no range validation (live Hubitat scheduler behaviour for `<= 0` or `>= 60` is [Unverified](#unverified)).
- **Impact:** If `dmsMonitor/driver.groovy` runs on a hub, then every heartbeat response writes three debug lines regardless of `enableDebugLogging`, presence-change events reference an undeclared `deviceName` property, and offline marking requires `tryCount > 3` rather than 3 missed attempts.
- **Follow-up:** Open a follow-up issue to fix the undeclared `deviceName` reference, debug-logging gate, `tryCount` initialization/threshold, and schedule interval validation in `dmsMonitor/driver.groovy`.

### [Medium] `cloudflareDnsUpdater` and `dnsMadeEasyUpdater` contradict their `Notification` docs, and `dnsMadeEasyUpdater` skips neither unchanged updates nor error-body checks

- **Status:** Still present on `main` (`9f65e74`)
- **Evidence (at `9f65e74`):**
  - **Missing `deviceNotification` command:** Both `cloudflareDnsUpdater/driver.groovy:8,273` (`0fac884`, `2026-05-06`; `cloudflareDnsUpdater/README.md:119`) and `dnsMadeEasyUpdater/driver.groovy:5,74` (`a0aeba8`, `2025-06-09`; `dnsMadeEasyUpdater/README.md:87-88`) declare `capability "Notification"` and document firing `deviceNotification()`, yet neither driver defines a `deviceNotification` method; both call `sendNotificationEvent(...)` instead (live Hubitat `Notification` capability / Rule Machine behaviour is [Unverified](#unverified)).
  - **Unchanged-IP, response-body, and logging defects in `dnsMadeEasyUpdater` (`a0aeba8`, `2025-06-09`):** `dnsMadeEasyUpdater/driver.groovy:57-75` computes `ipChanged` (`dnsMadeEasyUpdater/driver.groovy:57`) only to guard `log.info` (`dnsMadeEasyUpdater/driver.groovy:59`) and `sendNotificationEvent` (`dnsMadeEasyUpdater/driver.groovy:72-74`); it does not skip `httpGet` to the DNS Made Easy update endpoint (`dnsMadeEasyUpdater/driver.groovy:66`) when the IP is unchanged. The success branch (`dnsMadeEasyUpdater/driver.groovy:67-75`) checks only `updateResp.status == 200` without inspecting `updateResp.data` before logging `"DNS update successful"` (`dnsMadeEasyUpdater/driver.groovy:68`) and updating `lastIP` (`dnsMadeEasyUpdater/driver.groovy:69`). Additionally, `updated()` (`dnsMadeEasyUpdater/driver.groovy:29`) calls `log.debug` unconditionally while `dnsMadeEasyUpdater/driver.groovy:59` gates `log.info` on `logEnable`.
  - **Cron minutes interpolation:** Both drivers call `schedule("0 0/${freq} * * * ?", updateDNS)` (`cloudflareDnsUpdater/driver.groovy:67`, `dnsMadeEasyUpdater/driver.groovy:38`) without an upper bound on `freq` (live Hubitat scheduler behaviour for `freq >= 60` is [Unverified](#unverified)).
- **Impact:** If a hub owner relies on `Notification` capability commands in either DDNS driver or runs `dnsMadeEasyUpdater` across unchanged IP ticks or non-success HTTP 200 replies, then `deviceNotification` is absent, redundant update requests are sent on every tick, and HTTP 200 response bodies are never validated.
- **Follow-up:** Open a follow-up issue to reconcile `Notification` capability implementation/docs, bound `updateFrequency`, skip unchanged-IP updates, fix `logEnable` gating, and validate response bodies in `cloudflareDnsUpdater/driver.groovy` and `dnsMadeEasyUpdater/driver.groovy`.

### [Low] Canonical READMEs, app UI copy, and driver fingerprints drifted behind current code and CI

- **Status:** Still present on `main` (`9f65e74`)
- **Evidence (at `9f65e74`):**
  1. **Root `README.md:109,117-118`** (`d6ff5a8`, PR #11, `2026-10-26`; `bc09211`, PR #107, `2026-12-07`): describes CI's Groovy compile check and local Docker command using only `groovy:4.0-jdk17`, omitting the `groovy:2.4-jdk8` compile step added in `82e092a` (PR #102, `2026-11-30`, `.github/workflows/ci.yml:19,76-80`).
  2. **`signalbricksTelemetry/README.md:244`** (`85d8211`, PR #67, `2026-11-05`): broken Troubleshooting anchor `[Locks with encrypted codes](#locks-with-encrypted-codes)` — no matching heading exists in the file.
  3. **`signalbricksTelemetry/app.groovy:64,447`** (`8661468`, PR #42, `2026-10-29`; `ff84a6e`, PR #83, `2026-11-16`): the header comment and UI help text list fewer booking-code prefixes than `signalbricksTelemetry/README.md:185` (updated in `2cd92ba`, PR #88, `2026-11-19`, Telemetry `1.9.2`).
  4. **`cloudflareDnsUpdater/README.md:82-94`** (`0fac884`, `2026-05-06`): Status attribute table omits `lookup exception: ...` and `update exception: ...` emitted at `cloudflareDnsUpdater/driver.groovy:148,219,278`.
  5. **`signalbricksYaleLock/driver.groovy:164,168`** (`bc09211`, PR #107, `2026-12-07`): ZW2 fingerprints `05D1` and `09D1` carry `deviceJoinName` typo `YRD10` / `YRD10-F` instead of `YRD410` / `YRD410-F` (contradicting `signalbricksYaleLock/README.md:12` and ZW3 lines `signalbricksYaleLock/driver.groovy:172,176`).
- **Impact:** If contributors or operators follow the README compile command, troubleshooting link, UI help text, status table, or fingerprint labels, then they run an incomplete local compile check, hit a dead link, or see stale copy and device names.
- **Follow-up:** Open a follow-up issue to bring root `README.md`, `signalbricksTelemetry/README.md`, `signalbricksTelemetry/app.groovy` UI copy, `cloudflareDnsUpdater/README.md`, and `signalbricksYaleLock/driver.groovy` fingerprint labels into alignment with current code and CI.

### [Info] Already-fixed security and HPM policy items on `main` (README-level summary)

- **Status:** Fixed on `main` (per commits below); see the top Disclosure note regarding any unfixed security items.
- **Evidence (at `9f65e74`):**
  - **Public-repo security governance:** `85d8211` (PR #67, `2026-11-05`) added `SECURITY.md:1-15` and `CONTRIBUTING.md:1-23`, neutralized test/doc fixtures, and shortened release notes.
  - **Already-fixed security items (README level):** Twelve fixed security-adjacent commits across `signalbricksIntegration` and `signalbricksTelemetry` landed on `main` — `76fb8c2` (PR #5, `2026-10-23`), `b93050d` (PR #7, `2026-10-26`), `488516d` (PR #21, `2026-10-27`), `fbb3a7a` (PR #39, `2026-10-29`), `2eb13fa` (PR #53, `2026-10-30`), `4bcc129` (PR #68, `2026-11-05`), `3807c9d` (PR #69, `2026-11-05`), `7afeb91` (PR #72, `2026-11-05`), `4715c6e` (PR #76, `2026-11-06`), `2cd92ba` (PR #88, `2026-11-19`), `7332115` (PR #94, `2026-11-20`), and `4799204` (PR #108, `2026-12-08`) — already catalogued in `docs/audits/2026-12-bug-tracing.md` §4.
  - **HPM manifest validation & release-process gap:** Missing Cloudflare index entry and basic manifest validation were fixed in `d6ff5a8` (PR #11, `2026-10-26`), and HPM schema/category/tag validation was fixed in `0e6b261` (PR #75, `2026-11-06`, `.github/scripts/check-manifests.py:31-55,136-160,219-226`). Remaining CI gaps — Groovy 4.0-only harness execution (`.github/workflows/ci.yml:24-59`), regex auto-stubbing (`.github/scripts/groovy-parse-check.groovy:21-25`), silent driver-version skips (`.github/scripts/check-manifests.py:178-182`), and the release-process gap where `2cd92ba` (PR #88, `2026-11-19`) edited Integration without bumping its version (not prohibited by `CONTRIBUTING.md:23` as written when #88 merged, followed by `bf06c8f` PR #89) — are detailed in `docs/audits/2026-12-agent-engineering.md` §1, §4 and `docs/audits/2026-12-bug-tracing.md` §1, §3.
- **Impact:** If contributors follow `CONTRIBUTING.md:9-23` and `SECURITY.md:3-11` consistently, then public history stays at README level while CI catches manifest and formatting drift.
- **Follow-up:** Open a follow-up issue to tighten `.github/scripts/check-manifests.py` for driver versions and un-bumped package source edits.

---

## 3. North-Star Alignment

Stated repository north star (`README.md:3`): *"enable capabilities not natively available in Hubitat — with a focus on **local execution**, **stability**, and **simplicity**."*

### [Medium] Recent PR mix shows substantial reactive fix and follow-up churn alongside north-star feature delivery

- **Status:** Ongoing pattern on `main` (`9f65e74`)
- **Classification criteria (for the 30 most recent non-audit PRs, `f86dc28` PR #54 on `2026-11-04` through `4799204` PR #108 on `2026-12-08`):**
  - **North-Star (`Y`):** Advances a stated repo/package goal (local execution, new native Hubitat capability, settings/code simplification, HPM/CI stability guardrails, or public-repo governance).
  - **Debt / Follow-Up (`Y`):** Patches a defect, sibling parity gap, same-day schema replacement, release follow-up, or structural/test debt in previously merged code. A PR may be marked `Y` in **both** columns.

| Date | SHA / PR | Package | Summary (README level) | North-Star | Debt / Follow-Up | Follow-Up / Debt Evidence (earlier commit/PR; merge-commit `file:line`) |
| --- | --- | --- | --- | :---: | :---: | --- |
| 2026-12-08 | `4799204` (#108) | Telemetry 1.9.7 | Security/retry fix | N | Y | Corrects `be128a0` (#8); `4799204:signalbricksTelemetry/app.groovy:2746` |
| 2026-12-07 | `bc09211` (#107) | Yale Lock 0.3.0 | Publish Yale lock driver & first-gen Assure | Y | N | — |
| 2026-11-30 | `82e092a` (#102) | Telemetry 1.9.6 + CI | Hub install fix & Groovy 2.4 compile gate | Y | Y | Fixes `1ce9e93` (#100); `82e092a:signalbricksTelemetry/app.groovy:252-254` |
| 2026-11-27 | `1ce9e93` (#100) | Telemetry 1.9.5 | Device states in daily hub report | Y | N | — |
| 2026-11-23 | `93efb11` (#99) | Integration 1.4.21 | Timed-out read fix (revises #25/#56) | N | Y | Revises `ba69ce7` (#25), `7119bb1` (#56); `93efb11:signalbricksIntegration/app.groovy:528` |
| 2026-11-22 | `5ea151f` (#96) | Integration 1.4.20 | Shared-code booking fix | N | Y | Fixes `b9dafc8`; `5ea151f:signalbricksIntegration/app.groovy:187` |
| 2026-11-20 | `7332115` (#94) | Integration 1.4.19 | Security fix | N | Y | Fixes `b9dafc8`; `7332115:signalbricksIntegration/app.groovy:1712` |
| 2026-11-20 | `9f0d2ae` (#92) | Telemetry 1.9.4 | Local endpoint registration | Y | N | — |
| 2026-11-19 | `fbe71df` (#90) | Telemetry 1.9.3 | Report managed/code-lock flags | Y | N | — |
| 2026-11-19 | `bf06c8f` (#89) | Integration 1.4.18 | Release follow-up for #88 help text | N | Y | Releases un-bumped edit from `2cd92ba` (#88); `bf06c8f:signalbricksIntegration/app.groovy:4` |
| 2026-11-19 | `2cd92ba` (#88) | Telemetry 1.9.2 | Security/coexistence update | Y | Y | Updates `8661468` (#42), `33be542` (#50), `7afeb91` (#72); `2cd92ba:signalbricksTelemetry/app.groovy:1549` |
| 2026-11-18 | `46dfa92` (#87) | Integration 1.4.17 | Remove unused outbound webhook/registration | Y | Y | Removes legacy code from `b9dafc8`; `46dfa92:signalbricksIntegration/app.groovy:508` |
| 2026-11-17 | `7ab2d03` (#85) | Telemetry 1.9.1 | Temperature scale, thermostat modes & live state read | Y | Y | Fixes cached read in `d421009` (#81); `7ab2d03:signalbricksTelemetry/app.groovy:3384` |
| 2026-11-16 | `ff84a6e` (#83) | Telemetry 1.9.0 | Unified Locks list & switches (replaces #81) | Y | Y | Replaces `d421009` (#81) schema; `ff84a6e:signalbricksTelemetry/app.groovy:353,657` |
| 2026-11-16 | `d421009` (#81) | Telemetry 1.8.0 | Opt-in lock and device control without Maker API | Y | N | — |
| 2026-11-15 | `0aa607b` (#78) | Telemetry 1.7.0 | Code-in-use check | Y | N | — |
| 2026-11-06 | `4715c6e` (#76) | Telemetry 1.6.6 | Security/confirmation fix | N | Y | Fixes `be128a0` (#8), `76fb8c2` (#5); `4715c6e:signalbricksTelemetry/app.groovy:2605` |
| 2026-11-06 | `0e6b261` (#75) | Repo-wide | HPM manifest schema & category/tag enforcement | Y | Y | Fixes `a0aeba8`, `0fac884` manifests; `0e6b261:.github/scripts/check-manifests.py:31-55` |
| 2026-11-06 | `d2910bf` (#74) | Telemetry tests | Regression test coverage | Y | N | — |
| 2026-11-06 | `ba948aa` (#73) | Integration 1.4.16 | Duplicate & hidden-code fix | N | Y | Fixes `b9dafc8`, `ab79b42` (#65); `ba948aa:signalbricksIntegration/app.groovy:1178` |
| 2026-11-05 | `7afeb91` (#72) | Telemetry 1.6.4/1.6.5 | Security fix & Select all/Clear UI | Y | Y | Fixes `8661468` (#42), `488516d` (#21); `7afeb91:signalbricksTelemetry/app.groovy:1588` |
| 2026-11-05 | `3807c9d` (#69) | Telemetry 1.6.3 | Security fix | N | Y | Fixes `34abf8b` (#10); `3807c9d:signalbricksTelemetry/app.groovy:350-355` |
| 2026-11-05 | `4bcc129` (#68) | Integration 1.4.15 | Security fix | N | Y | Fixes `40005e2` (#35); `4bcc129:signalbricksIntegration/app.groovy:2711-2716` |
| 2026-11-05 | `85d8211` (#67) | Docs / Tests | Add `SECURITY.md`, `CONTRIBUTING.md`, neutral fixtures | Y | N | — |
| 2026-11-05 | `ab79b42` (#65) | Integration 1.4.14 | Numeric code & ambiguous name fix | N | Y | Fixes `b9dafc8`, `264551c` (#62); `ab79b42:signalbricksIntegration/app.groovy:1169-1170` |
| 2026-11-05 | `264551c` (#62) | Integration 1.4.13 | Case-insensitive match & leading-zero warning | N | Y | Fixes `675eae5` (#60); `264551c:signalbricksIntegration/app.groovy:239-243` |
| 2026-11-05 | `675eae5` (#60) | Integration 1.4.12 | Write confirmation fix | N | Y | Fixes `908e4a2`; `675eae5:signalbricksIntegration/app.groovy:1122-1125` |
| 2026-11-05 | `a5d8895` (#58) | Integration 1.4.11 | Encrypted/unreadable lock-code handling | N | Y | Fixes `b9dafc8`, `7119bb1` (#56); `a5d8895:signalbricksIntegration/app.groovy:842-845` |
| 2026-11-04 | `7119bb1` (#56) | Integration 1.4.10 | Defer writes while lock codes unread | N | Y | Fixes `b9dafc8`, `ba69ce7` (#25); `7119bb1:signalbricksIntegration/app.groovy:1044` |
| 2026-11-04 | `f86dc28` (#54) | Integration 1.4.9 | Previous-prefix handling | N | Y | Fixes `b9dafc8`; `f86dc28:signalbricksIntegration/app.groovy:60-65` |

- **Evidence summary:** Across these 30 PRs (engineering effort/time per PR is not measured and is [Unverified](#unverified)), **8 PRs** are pure north-star feature, test, or governance advances (`#67`, `#74`, `#78`, `#81`, `#90`, `#92`, `#100`, `#107`), **7 PRs** combine north-star improvement with debt reduction or follow-up (`#72`, `#75`, `#83`, `#85`, `#87`, `#88`, `#102`), and **15 PRs** are purely reactive fixes or release follow-ups (`#54`, `#56`, `#58`, `#60`, `#62`, `#65`, `#68`, `#69`, `#73`, `#76`, `#89`, `#94`, `#96`, `#99`, `#108`).
- **Impact:** If new capabilities continue landing on top of two 3k–3.8k-line monoliths without Groovy 2.4 harness execution (`.github/workflows/ci.yml:24-59`) or shared test sandboxes (`docs/audits/2026-12-agent-engineering.md` §1–§2), then reactive patch chains and parity follow-ups will likely continue alongside feature work.
- **Follow-up:** Open a follow-up issue to prioritize the systemic CI and harness guardrails ahead of the next round of SignalBricks feature work.

### [Medium] Heavy repository ceremony coexists with missing compatibility and release-process guardrails

- **Status:** Still present on `main` (`9f65e74`)
- **Evidence (at `9f65e74`):**
  - **Beta-channel duplication on `main`:** `.github/scripts/check-manifests.py:121-135,187-204` (`61bd0b6`, PR #15, `2026-10-26`) actively supports a distinct `betaVersion`/`betaLocation` release workflow (`signalbricksTelemetry/README.md:80-114`), and requires `signalbricksTelemetry/beta/app.groovy` (3,778 lines) to remain byte-identical to `signalbricksTelemetry/app.groovy` whenever no beta is active (`.github/scripts/check-manifests.py:193-199`). In git history on `main`, across all **52 commits** from `61bd0b6` through `9f65e74`, `beta/app.groovy` differed from `app.groovy` in **0 commits**. At `9f65e74`, `.github/workflows/ci.yml` runs all 9 Telemetry harnesses against `beta/app.groovy` (`.github/workflows/ci.yml:38-57`) and compiles `beta/app.groovy` under both `GROOVY_IMAGE` (`.github/workflows/ci.yml:17,69-73`) and `GROOVY_24_IMAGE` (`.github/workflows/ci.yml:19,76-80`; see `2026-12-agent-engineering.md` §2–§3). Those checks arrived incrementally: `beta/` harness execution and the Groovy 4.0 compile check entered in `61bd0b6` (PR #15, `2026-10-26`) when Telemetry had 1 harness (`LockManagementHarness.groovy`, added in `b93050d`, PR #7, `2026-10-26`); the other 8 Telemetry harnesses arrived in `54affad` (PR #32, `2026-10-27`, `RelocateHarness`), `8661468` (PR #42, `2026-10-29`, `FullControlHarness`), `750b9e8` (PR #45, `2026-10-29`, `ConnectHarness`), `a233a77` (PR #47, `2026-10-29`, `ReconnectHarness`), `33be542` (PR #50, `2026-10-29`, `HubReportHarness`), `0aa607b` (PR #78, `2026-11-15`, `CodeInUseHarness`), and `d421009` (PR #81, `2026-11-16`, `DeviceControlHarness` and `SettingsMigrationHarness`); the Groovy 2.4 compile check arrived in `82e092a` (PR #102, `2026-11-30`). Historical CI cost per PR and whether beta releases are staged outside `main` or planned for future releases are [Unverified](#unverified).
  - **Boilerplate version-bump churn:** 12 of 17 harnesses hardcode app version strings, driving 146 version-only file edits across 36 of 60 PRs (see `2026-12-agent-engineering.md` §2).
  - **Missing guardrails:** CI still runs harnesses only on `GROOVY_IMAGE` (`groovy:4.0-jdk17`, `.github/workflows/ci.yml:17,47`), auto-stubs arbitrary `hubitat.*` names (`.github/scripts/groovy-parse-check.groovy:21-25`), skips drivers without a source version (`.github/scripts/check-manifests.py:178-182`), and does not warn when a package source file changes without a version bump (`2cd92ba` PR #88 -> `bf06c8f` PR #89).
- **Impact:** If CI duplicates work on identical `beta/app.groovy` copies and contributors maintain hardcoded version strings in 12 harnesses while Groovy 2.4 harness execution and source-bump checks remain absent, then CI overhead stays high while key hub-compatibility risks remain unchecked.
- **Follow-up:** Open a follow-up issue to skip identical `beta/` CI runs, read app versions dynamically in harnesses, run harnesses on Groovy 2.4, and flag un-bumped package source edits in CI.

### [Low] Legacy utility drivers remain listed in `repository.json` with zero automated tests and no functional commits since initial release

- **Status:** Still present on `main` (`9f65e74`)
- **Evidence (at `9f65e74`):** `cloudflareDnsUpdater` (`0fac884`, `2026-05-06`), `dmsMonitor` (`a0aeba8`, `2025-06-09`), and `dnsMadeEasyUpdater` (`a0aeba8`, `2025-06-09`) are listed in `repository.json:6-26` and root `README.md:9-40`, have 0 harnesses under `*/tests/`, are skipped by `.github/scripts/check-manifests.py:178-182` because their driver sources declare no version, and have 0 functional commits since initial release (only manifest metadata in `0e6b261`, PR #75, `2026-11-06`). Whether users have hit or reported the §2 defects externally is [Unverified](#unverified).
- **Impact:** If published HPM drivers carry zero harness coverage and zero version checks, then source-level bugs such as those in §2 can ship or remain on `main` without CI feedback.
- **Follow-up:** Open a follow-up issue to add minimal Groovy harnesses and version declarations for the three legacy drivers (or explicitly mark them legacy/archived).

---

## Top 10 Ranked Fixes

All 10 fixes are grounded in public repository evidence at `9f65e74`.

### Safe Quick Wins (Low Risk, Independent PRs)

| Rank | Fix | Target Area | Addresses |
| --- | --- | --- | --- |
| **1** | **Fix `dmsMonitor/driver.groovy` undeclared `deviceName`, unconditional `log.debug`, unguarded `state.tryCount`, `tryCount > 3` threshold mismatch, and cron bounds** | `dmsMonitor/driver.groovy`, `dmsMonitor/CHANGELOG.md` | Principles #2, #7, #9 |
| **2** | **Fix `cloudflareDnsUpdater` & `dnsMadeEasyUpdater` (`Notification` capability contract, `dnsMadeEasyUpdater` unchanged-IP skip, response-body check, `logEnable` gating, cron bounds, unused `JsonSlurper` import)** | `cloudflareDnsUpdater/`, `dnsMadeEasyUpdater/` | Principles #7, #9; dead code |
| **3** | **Sync canonical docs, app UI copy, and Yale fingerprint labels** (`README.md:109,117-118` Groovy 2.4 check, `signalbricksTelemetry/README.md:244` broken anchor, `signalbricksTelemetry/app.groovy:64,447` booking-prefix copy, `cloudflareDnsUpdater/README.md:82-94` status table, `signalbricksYaleLock/driver.groovy:164,168` `YRD410` typo, stale `// EOF` at `signalbricksIntegration/app.groovy:2584`) | Docs, `signalbricksTelemetry/app.groovy`, `signalbricksYaleLock/driver.groovy`, `signalbricksIntegration/app.groovy` | Principle #10; dead markers |
| **4** | **Add a default-off debug-logging toggle to `signalbricksIntegration/app.groovy`** (replacing 50 unconditional `log.debug` and 10 `log.trace` calls) | `signalbricksIntegration/app.groovy` | §1 competing logging patterns |
| **5** | **Remove dead `.gitleaksignore:4` pre-squash SHA (after `gitleaks` verification) and evaluate retiring pre-1.3.5 refresh stubs (`signalbricksIntegration/app.groovy:1085-1093`)** | `.gitleaksignore`, `signalbricksIntegration/app.groovy` | Principle #6; dead code |

### Major-Version / Structural Refactors

| Rank | Fix | Target Area | Addresses |
| --- | --- | --- | --- |
| **6** | **Harden CI guardrails** — run `jobs.harness` on `groovy:2.4-jdk8` in one container (skipping identical `beta/` copies), replace `.github/scripts/groovy-parse-check.groovy:21-25` regex auto-stubbing with an explicit Hubitat class allow-list, and require driver version checks plus source-change version-bump checks in `.github/scripts/check-manifests.py` | `.github/workflows/ci.yml`, `.github/scripts/*` | Principles #2, #3, #8 (also in `2026-12-agent-engineering.md` & `2026-12-bug-tracing.md`) |
| **7** | **Extract one shared Hubitat test sandbox per app** with unified `atomicState`/`runIn` contracts, dynamic version reads across the 12 hardcoded harnesses, and retirement of the `codeLocks` compatibility shim across 6 Telemetry harnesses | `*/tests/*Harness.groovy` | Principles #2, #3 (also in `2026-12-agent-engineering.md` & `2026-12-bug-tracing.md`) |
| **8** | **Add Groovy harnesses and version declarations for the 3 legacy drivers** (`dmsMonitor`, `dnsMadeEasyUpdater`, `cloudflareDnsUpdater`) and expand `signalbricksYaleLock/tests/ModelsHarness.groovy` coverage | `dmsMonitor/`, `dnsMadeEasyUpdater/`, `cloudflareDnsUpdater/`, `signalbricksYaleLock/tests/` | Principles #2, #8, #9 |
| **9** | **Deduplicate shared SignalBricks subsystems** (OAuth connect/reconnect flows, inline HTML/CSS pages, registration retry loops, HTML escaping, and null-state page guards) and standardize `state` vs. `atomicState` across Integration and Telemetry | `signalbricksIntegration/app.groovy`, `signalbricksTelemetry/app.groovy` | Principles #2, #3; monolith drift |
| **10** | **Rationalize long-term packaging & legacy I/O** — align HPM beta-channel usage with actual release cadence (use `beta/` for staged rollouts or skip/retire identical copies), consider migrating `cloudflareDnsUpdater` and `dnsMadeEasyUpdater` to non-blocking `asynchttp*`, and document one namespace convention for future packages (preserving existing HPM Match Up namespaces) | `signalbricksTelemetry/beta/`, legacy DDNS drivers, `CONTRIBUTING.md` | Principles #1, #3; north-star alignment |

---

## Unverified

The following items were **not available to this audit** from the local checkout and git history:

1. **Live Hubitat hub runtime behaviour and exception types:** No Hubitat Elevation hub was available to observe runtime exceptions from `dmsMonitor/driver.groovy:68,93` (`deviceName`) or `dmsMonitor/driver.groovy:63` (`state.tryCount`), Hubitat's `Notification` capability / Rule Machine invocation against `cloudflareDnsUpdater` and `dnsMadeEasyUpdater`, Quartz cron rejection for `snitchInterval`/`updateFrequency` `<= 0` or `>= 60`, or Hubitat `submitOnChange` timing for `includeDoorCodes` and `fullControlEnabled` in `signalbricksTelemetry/app.groovy`.
2. **External service response formats:** Live DNS Made Easy update responses (for example, exact HTTP 200 error-body strings returned on invalid credentials or record IDs) were not tested against `cp.dnsmadeeasy.com`.
3. **Groovy 2.4 / 4.0 harness and compile execution:** Docker daemon is unavailable and `groovy` is not installed locally, so neither `groovy-parse-check.groovy` nor the 17 test harnesses could be executed in this environment.
4. **Live `gitleaks` history scan:** `gitleaks` is not installed locally, so secret-scan status across full git history and safe removal of `.gitleaksignore:4` could not be verified by running `gitleaks`.
5. **Operational usage, beta staging, historical CI cost, defect reports, and engineering effort:** External user bug reports, whether beta releases are staged on non-`main` branches or planned operationally, whether any active hub still runs pre-1.3.5 `signalbricksIntegration`, historical CI cost per PR (GitHub Actions run history), GitHub PR review threads, and engineering time/effort per PR were not available to this audit.
