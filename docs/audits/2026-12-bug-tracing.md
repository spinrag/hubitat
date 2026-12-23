# Audit: Bug Tracing, Reversals, and High-Churn Defect Clusters

- **Repository:** `spinrag/hubitat`
- **Audit date:** 2026-12-22
- **Audited ref:** `main` at `9b7a08c` (`2026-12-22`, PR #110)
- **Audit window:** Full repository history (`a0aeba8` on `2025-06-09` through `9b7a08c` on `2026-12-22`), covering **76 commits** total (**32 `fix` commits**, **2 `feat`/`ci` commits with embedded fixes**, and **3 non-`fix` behavioral/schema reversals or release follow-ups** — **37 traced defect/reversal rows** in the timeline), including **62 GitHub squash-merged PRs** from `589927a` (PR #2, `2026-08-17`) onward.
- **Disclosure note:** Security findings are tracked privately under `SECURITY.md`.

## Scope Notes (Parts of the Brief That Do Not Apply)

- **No explicit `git revert` commits:** `git log --grep='[Rr]evert'` returns zero commits across all 76 commits. Reversals in this repository occur as forward-roll patch releases or same-day schema rewrites rather than git reverts.
- **Author / agent lane attribution:** Git history records only `ChrisOgden` (direct commits `2025-06-09` through `2026-05-06`) and `Christopher Ogden` (GitHub squash merges `2026-08-17` through `2026-12-22`), with no agent, model, or tool trailers in commit messages. Per-PR agent/tool lane attribution and GitHub PR review histories are not available to this audit (see [Unverified](#unverified)).
- **Legacy drivers have minimal history:** `dmsMonitor`, `dnsMadeEasyUpdater`, and `cloudflareDnsUpdater` were each touched in only 2–3 commits total, with a single manifest-format fix (`0e6b261`, PR #75, `2026-11-06`).
- **Yale lock driver is too new for post-release bug history:** `signalbricksYaleLock` was introduced in one commit (`bc09211`, PR #107, `2026-12-07`) and has zero subsequent bug-fix commits on `main`.

---

## Top 5 Systemic Guardrails

1. **Run the entire harness suite under Hubitat's Groovy 2.4 / JDK 8 runtime (not only Groovy 4.0) and require an explicit Hubitat class allow-list in `groovy-parse-check.groovy`** — Prevents hub-install outages like `1ce9e93` -> `82e092a` (PR #100 -> #102) and stops regex auto-stubbing (`bc09211`, PR #107) from masking misspelled hub classes.
2. **Require a shared lock-driver quirk and state-transition test matrix before merging changes to lock-code reconciliation** — Targets the 12-commit lock-reconcile fix-on-fix chain across `signalbricksIntegration/app.groovy` (encrypted/unreadable/empty/timed-out `lockCodes`, case-folded names, numeric vs string codes, dropped leading zeros, hidden codes, shared codes, lock-full).
3. **Add a null-state hub-save render test to every app's shared harness base and keep sibling helpers in parity** — Prevents HPM code-save rollback crashes like `ba69ce7` -> `f9260cd` (PR #25 -> #28) and closes sibling drift between `signalbricksIntegration` and `signalbricksTelemetry`.
4. **Gate major UI/settings schema changes and cross-app feature bundles behind a settled spec before merge, instead of rapid same-day merge bursts** — Addresses same-day reversals and immediate review follow-ups (`d421009` -> `ff84a6e` 3h 38m apart; `a233a77` -> `16381f6` 1h 39m apart; `33be542` -> `46116ff` 49m apart; 8-PR bursts on `2026-10-29` and `2026-11-05`).
5. **Enforce a CI check requiring a version and `packageManifest.json` update whenever a package's `app.groovy` or `driver.groovy` changes** — Stops silent HPM delivery gaps like `0fac884` -> `d6ff5a8` and `2cd92ba` -> `bf06c8f` (PR #88 -> #89).

---

## Timeline Table

> Fixed security-adjacent commits are listed strictly at their public commit-subject level per `CONTRIBUTING.md` and `SECURITY.md`. Author/lane reflects git metadata only; agent/tool lane is not available to this audit.

| Date | Bug/Fix PR | Introducing Commit/Date | Author/Lane | Root Cause | Pattern |
| --- | --- | --- | --- | --- | --- |
| 2025-06-09 | `080ad02` (direct; fix `repository.json`) | `a0aeba8` (`2025-06-09`) | ChrisOgden (direct) | Broken config/manifest format (`hpm-manifest.json` vs HPM `repository.json`) | Same-day post-release fix (+37m) |
| 2026-03-27 | `a405178` (direct; reconcile retry limit 10) | `b9dafc8` (`2026-03-26`) | ChrisOgden (direct) | Missing timeout/retry cap in `reconcileDoorCodes` | Unbounded retry loop on initial port |
| 2026-03-27 | `7b287c0` (direct; lower retry limit to 4) | `a405178` (`2026-03-27`) | ChrisOgden (direct) | Retry threshold tuning reversal | Same-day forward reversal (+3m) |
| 2026-03-28 | `791c4e2` (direct; retry delay 60s -> 180s) | `b9dafc8` (`2026-03-26`) | ChrisOgden (direct) | Insufficient backoff for slow Z-Wave lock queues | Iterative retry tuning in monolith |
| 2026-05-02 | `908e4a2` (direct; v1.3.1 preserve subscriptions, retry `setCode`) | `b9dafc8` (`2026-03-26`) | ChrisOgden (direct) | App-wide `unsubscribe()`/`unschedule()` tearing down lock confirmation; `state` vs `atomicState` mismatch in `btnReset` | Silent state/subscription teardown |
| 2026-05-05 | `d198cc9` (direct; v1.3.2 uncapped `setCode` retry) | `908e4a2` (`2026-05-02`) | ChrisOgden (direct) | Retry cap (`sbMaxSetCodeAttempts = 6`) gave up prematurely on slow locks | Forward reversal of prior fix (+3d) |
| 2026-08-17 | `589927a` (PR #2; v1.3.3 lock-full & hyphenated names) | `b9dafc8` (`2026-03-26`) | Christopher Ogden (PR; lane N/A) | Unguarded null-to-int cast on full lock; fragile `split('-')` string parsing | Edge-case blindness + broken string parsing |
| 2026-10-23 | `76fb8c2` (PR #5; match pin keys exactly, code only in lock context) | `ffe2b43` (PR #4, `2026-10-23`) | Christopher Ogden (PR; lane N/A) | Over-broad key filtering (commit-subject level) | Immediate post-merge follow-up (+14m) |
| 2026-10-26 | `b93050d` (PR #7; v1.1.1 match booking codes on upper-case ORB at start or after space) | `81508bc` (PR #6, `2026-10-25`) | Christopher Ogden (PR; lane N/A) | Broken regex/matching rule (commit-subject level) | Next-day refinement after feature merge |
| 2026-10-26 | `47ad302` (PR #9; v1.2.1 register only when needed, reconnect prompt) | `81508bc` (PR #6, `2026-10-25`) | Christopher Ogden (PR; lane N/A) | Unconditional registration on `updated()` broke pre-existing hubs with raw 403 | Rapid merge burst (10 commits on `10-26`) |
| 2026-10-26 | `d6ff5a8` (PR #11; embedded fix: list Cloudflare DNS Updater in `repository.json`) | `0fac884` (`2026-05-06`) | Christopher Ogden (PR; lane N/A) | Missing manifest index entry (no CI manifest check before PR #11) | Pre-CI config drift caught by CI rollout |
| 2026-10-27 | `488516d` (PR #21; embedded fix: Telemetry 1.3.4 treat ORB + digit anywhere as booking code) | `b93050d` (PR #7, `2026-10-26`) / `81508bc` (PR #6, `2026-10-25`) | Christopher Ogden (PR; lane N/A) | Pattern drift vs sibling Integration app (commit-subject level) | Fix-on-fix regex refinement across sibling apps |
| 2026-10-27 | `f9260cd` (PR #28; Integration 1.3.6 hub save null-state crash) | `ba69ce7` (PR #25, `2026-10-27`) | Christopher Ogden (PR; lane N/A) | Missing null guard on `atomicState` during Hubitat code-save page render | Same-day hotfix (+5h 44m); harness omitted hub-save contract |
| 2026-10-29 | `fbb3a7a` (PR #39; Integration 1.4.2, Telemetry 1.4.1 no exception messages with codes in logs/responses) | `b9dafc8` (`2026-03-26`), `81508bc` (`2026-10-25`), `be128a0` (`2026-10-26`) | Christopher Ogden (PR; lane N/A) | Unsanitized exception handling (commit-subject level) | Cross-app hardening pass |
| 2026-10-29 | `16381f6` (PR #49; Integration 1.4.5, Telemetry 1.5.3 Reconnect review follow-up) | `a233a77` (PR #47, `2026-10-29`), `b2a4ad8` (PR #41, `2026-10-29`), `750b9e8` (PR #45, `2026-10-29`) | Christopher Ogden (PR; lane N/A) | Premature merge before review settled UX, 24h retry tail, and local-IP back link removal | Immediate post-merge follow-up (+1h 39m) in 8-commit burst |
| 2026-10-29 | `46116ff` (PR #51; Integration 1.4.7, Telemetry 1.6.1 hub reporting review follow-up) | `33be542` (PR #50, `2026-10-29`) | Christopher Ogden (PR; lane N/A) | Unguarded `sbAnnounceAppInfo`/`sbScheduleAppInfo` ordering could block booking schedules; wrong initial report trigger | Immediate post-merge follow-up (+49m) in 8-commit burst |
| 2026-10-30 | `2eb13fa` (PR #53; Integration 1.4.8, Telemetry 1.6.2 reconnect lock state and window follow-up) | `a233a77` (PR #47, `2026-10-29`), `16381f6` (PR #49, `2026-10-29`), `81508bc` (PR #6, `2026-10-25`) | Christopher Ogden (PR; lane N/A) | Reconnect lock state and window follow-up (commit-subject level) | 3rd release in 11h on Reconnect |
| 2026-11-04 | `f86dc28` (PR #54; Integration 1.4.9 keep old-prefix codes managed) | `b9dafc8` (`2026-03-26`) | Christopher Ogden (PR; lane N/A) | Edge-case blindness: prefix change orphaned active codes on locks | Start of 9-release Integration reconcile burst |
| 2026-11-04 | `7119bb1` (PR #56; Integration 1.4.10 skip writes while lock code list unread or being read) | `b9dafc8` (`2026-03-26`), `ba69ce7` (PR #25, `2026-10-27`) | Christopher Ogden (PR; lane N/A) | Race/state bug: reconcile treated empty/unread `lockCodes` as an empty lock while refresh was in progress | Lock-reconcile fix-on-fix chain |
| 2026-11-05 | `a5d8895` (PR #58; Integration 1.4.11 read encrypted `lockCodes`, skip unreadable locks) | `b9dafc8` (`2026-03-26`), `7119bb1` (PR #56, `2026-11-04`) | Christopher Ogden (PR; lane N/A) | Missing `decrypt()` and per-lock error isolation on `parseJson(lockCodesRaw)` | Lock-reconcile fix-on-fix chain (8-commit day) |
| 2026-11-05 | `675eae5` (PR #60; Integration 1.4.12 confirm write only when slot name and code match) | `908e4a2` (`2026-05-02`) | Christopher Ogden (PR; lane N/A) | Optimistic confirmation on any `added`/`changed` event for slot without validating payload; unguarded `trySetCode` retries | Lock-reconcile fix-on-fix chain (8-commit day) |
| 2026-11-05 | `264551c` (PR #62; Integration 1.4.13 match ORB ids ignoring case, warn on dropped leading zeros) | `675eae5` (PR #60, `2026-11-05`) | Christopher Ogden (PR; lane N/A) | Partial fix: `helperTrackedVerdict` / guards stayed case-sensitive after `helperEventVerdict` went case-insensitive | Same-hour fix-on-fix (+38m) in 8-commit burst |
| 2026-11-05 | `ab79b42` (PR #65; Integration 1.4.14 keep unchanged numeric codes, leave ambiguous code names alone) | `b9dafc8` (`2026-03-26`), `264551c` (PR #62, `2026-11-05`) | Christopher Ogden (PR; lane N/A) | Dynamic Groovy numeric vs String inequality; ambiguous multi-ORB code names | Same-hour fix-on-fix (+32m) in 8-commit burst |
| 2026-11-05 | `4bcc129` (PR #68; Integration 1.4.15 replace access token when connection no longer accepted) | `40005e2` (PR #35, `2026-10-27`) | Christopher Ogden (PR; lane N/A) | Connection token replacement (commit-subject level) | 8-commit burst (`2026-11-05`) |
| 2026-11-05 | `3807c9d` (PR #69; Telemetry 1.6.3 replacing fingerprint key requires hub approval) | `34abf8b` (PR #10, `2026-10-26`) | Christopher Ogden (PR; lane N/A) | Missing hub-local approval gate (commit-subject level) | 8-commit burst (`2026-11-05`) |
| 2026-11-05 | `7afeb91` (PR #72; Telemetry 1.6.4/1.6.5 booking codes in any letter case, Select all & Clear) | `8661468` (PR #42, `2026-10-29`), `488516d` (PR #21, `2026-10-27`) | Christopher Ogden (PR; lane N/A) | Case-sensitivity drift across code paths (commit-subject level) | Sibling parity catch-up in 8-commit burst |
| 2026-11-06 | `ba948aa` (PR #73; Integration 1.4.16 duplicate codes on more locks, stop rewriting hidden codes) | `b9dafc8` (`2026-03-26`), `ab79b42` (PR #65, `2026-11-05`) | Christopher Ogden (PR; lane N/A) | Edge-case blindness: masked/hidden lock codes (`********`) caused repeated rewrites; `verifySetCode` retried stale bookings | Lock-reconcile fix-on-fix chain (4-commit burst) |
| 2026-11-06 | `0e6b261` (PR #75; valid HPM categories/tags and manifest format) | `a0aeba8` (`2025-06-09`), `0fac884` (`2026-05-06`), `ffe2b43` (`2026-10-23`), `488516d` (`2026-10-27`), `d6ff5a8` (PR #11, `2026-10-26`) | Christopher Ogden (PR; lane N/A) | Broken config/schema: non-HPM fields in manifests and invalid categories/tags unvalidated by `check-manifests.py` | Under-specified CI manifest checker |
| 2026-11-06 | `4715c6e` (PR #76; Telemetry 1.6.6 code confirmations ignore letter case, more secret fields removed) | `be128a0` (PR #8, `2026-10-26`), `76fb8c2` (PR #5, `2026-10-23`) | Christopher Ogden (PR; lane N/A) | Case-sensitive name confirmation; incomplete field list (commit-subject level) | Sibling parity catch-up in 4-commit burst |
| 2026-11-16 | `ff84a6e` (PR #83; Telemetry 1.9.0 one Locks list and one switch per feature) | `d421009` (PR #81, `2026-11-16`) | Christopher Ogden (PR; lane N/A) | Unsettled settings schema merged as 1.8.0 and immediately replaced with 1.9.0 | Same-day schema reversal (+3h 38m; +1,344/-868 lines) |
| 2026-11-19 | `2cd92ba` (PR #88; Telemetry 1.9.2 protect booking codes under OwnerRez `GO:` prefix) | `8661468` (PR #42, `2026-10-29`), `7afeb91` (PR #72, `2026-11-05`) | Christopher Ogden (PR; lane N/A) | Missing prefix rule (commit-subject level); also edited `signalbricksIntegration/app.groovy` without version bump | Cross-package edit gap |
| 2026-11-19 | `bf06c8f` (PR #89; Integration 1.4.18 release prefix help text) | `2cd92ba` (PR #88, `2026-11-19`) | Christopher Ogden (PR; lane N/A) | Cross-package source edit omitted version/manifest bump needed for HPM delivery | Same-day release follow-up (+2h 43m) |
| 2026-11-20 | `7332115` (PR #94; Integration 1.4.19 sync replies no longer include full door codes) | `b9dafc8` (`2026-03-26`) | Christopher Ogden (PR; lane N/A) | Unmasked reply payload (commit-subject level) | Legacy port hardening |
| 2026-11-22 | `5ea151f` (PR #96; Integration 1.4.20 bookings with same code share one slot) | `b9dafc8` (`2026-03-26`) | Christopher Ogden (PR; lane N/A) | Edge-case blindness: reconcile tried to write duplicate PINs into separate slots | Lock-reconcile fix-on-fix chain |
| 2026-11-23 | `93efb11` (PR #99; Integration 1.4.21 timed-out code read no longer counts as no codes) | `7119bb1` (PR #56, `2026-11-04`) | Christopher Ogden (PR; lane N/A) | Flawed completion heuristic: `codeRefreshLockDone` marked timed-out reads as empty via `getLastActivity()`, and ignored early `lockCodes` before `floorSec` | Forward reversal of PR #56 heuristic (+19d) |
| 2026-11-30 | `82e092a` (PR #102; Telemetry 1.9.6 install on hub again) | `1ce9e93` (PR #100, `2026-11-27`) | Christopher Ogden (PR; lane N/A) | Groovy 2.4 vs 4.0 compiler mismatch (`@Field` referencing another `@Field`) passed CI and broke hub install | CI runtime/compiler version gap (+3d) |
| 2026-12-08 | `4799204` (PR #108; Telemetry 1.9.7 check slot's code before re-sending to placeholder-named slot) | `be128a0` (PR #8, `2026-10-26`) | Christopher Ogden (PR; lane N/A) | Edge-case blindness on driver placeholder names during retry (commit-subject level) | Retry state verification hardening |

---

## Cluster Analysis

### 1. Chronological Windows & Rapid Merge Bursts

| Window | Commits | `fix` Commits | Key Events & Clusters |
| --- | ---: | ---: | --- |
| **2025-06-09** (Initial drivers) | 4 | 1 | Initial HPM repo; `hpm-manifest.json` replaced by `repository.json` 37m after initial release (`a0aeba8` -> `080ad02`). |
| **2026-03-26 – 2026-08-17** (Pre-CI Integration port) | 11 | 6 | Direct commits to `main` (until PR #2 on `2026-08-17`). No CI or harnesses. Produced the app-wide `unsubscribe()` outage (`908e4a2`), 4 retry-parameter reversals (`a405178`, `7b287c0`, `791c4e2`, `d198cc9`), and the un-indexed Cloudflare manifest (`0fac884`). |
| **2026-10-23 – 2026-10-30** (Telemetry launch & CI rollout) | 30 | 8 | Highest-velocity window: **10 commits on `10-26`**, **7 on `10-27`**, **8 on `10-29`**. CI added mid-burst (`d6ff5a8`, PR #11, `10-26`). High rate of same-day follow-ups: PR #4 -> #5 (+14m), PR #25 -> #28 (+5h 44m), PR #47 -> #49 (+1h 39m) -> #53 (+9h 14m), PR #50 -> #51 (+49m). |
| **2026-11-04 – 2026-11-06** (Lock-reconcile & parity stabilization) | 14 | 12 | **85.7% fix commits** (8 commits on `11-05`, 4 on `11-06`). Seven consecutive `signalbricksIntegration` lock-code releases (`1.4.9`–`1.4.16`, including two same-hour fix-on-fix patches: PR #60 -> #62 +38m -> #65 +32m), plus Telemetry parity fixes (`1.6.3`–`1.6.6`) and HPM manifest schema enforcement (`0e6b261`). |
| **2026-11-15 – 2026-11-23** (Device control, schema reversal & Integration tail) | 12 | 3 | Same-day Telemetry schema reversal `1.8.0` -> `1.9.0` (`d421009` -> `ff84a6e`, +3h 38m); cross-package edit without version bump (`2cd92ba` -> `bf06c8f`, +2h 43m); Integration `1.4.19`–`1.4.21` including reversal of PR #56's timed-out empty-read heuristic (`93efb11`, PR #99). |
| **2026-11-27 – 2026-12-22** (Groovy 2.4 outage & Yale rollout) | 5 | 2 | Groovy 4.0 CI passed `@Field`-to-`@Field` reference (`1ce9e93`, PR #100), breaking hub install until `82e092a` (PR #102, +3d); Yale driver added (`bc09211`, PR #107) with regex auto-stubbing in `groovy-parse-check.groovy`; Telemetry placeholder-name retry fix (`4799204`, PR #108). |

### 2. Tooling & CI Rollout Inflection Points

- **Pre-CI (`2025-06-09` – `2026-10-26 12:00`, 22 commits):** Zero automated compile, harness, or manifest checks. Structural bugs (`b9dafc8` subscription teardown, `0fac884` missing `repository.json` entry, `a0aeba8` non-HPM manifest fields) survived weeks or months before discovery.
- **CI introduction (`d6ff5a8`, PR #11, `2026-10-26 12:40`):** Added Groovy 4.0 harness execution, Groovy 4.0 compile check, basic JSON/version manifest check, and `gitleaks`. Immediately caught `cloudflareDnsUpdater` missing from `repository.json`.
- **Beta channel duplication (`61bd0b6`, PR #15, `2026-10-26 17:18`):** Added `signalbricksTelemetry/beta/app.groovy` and required byte-identical copies when no beta is active. Across 50 subsequent commits through `9b7a08c`, `beta/app.groovy` differed from `app.groovy` in 0 commits, doubling Telemetry diff volume (+4,371 / -593 lines) and CI harness runs.
- **Strict HPM manifest validation (`0e6b261`, PR #75, `2026-11-06`):** Closed the schema-validation gap in `.github/scripts/check-manifests.py` after 5 earlier packages shipped non-HPM keys or invalid categories/tags.
- **Groovy 2.4 compile gate (`82e092a`, PR #102, `2026-11-30`):** Added `groovy:2.4-jdk8` to `jobs.groovy-compile` after PR #100 broke hub installation, but left `jobs.harness` on `groovy:4.0-jdk17`.
- **Compile-check relaxation (`bc09211`, PR #107, `2026-12-07`):** Replaced fail-closed compilation in `.github/scripts/groovy-parse-check.groovy` with regex auto-stubbing of any `hubitat.*` / `com.hubitat.*` identifier to accommodate `signalbricksYaleLock/driver.groovy`.

### 3. Subsystem Breakdown & High-Churn Monolith Files

Measured directly from `git log --numstat` across all 76 commits (`a0aeba8`..`9b7a08c`):

| File / Subsystem | Commits | `fix` Commits | Lines Added | Lines Deleted | Current Size (`main`) |
| --- | ---: | ---: | ---: | ---: | ---: |
| `signalbricksIntegration/app.groovy` | 36 | 22 (61%) | +3,845 | -769 | 3,076 lines |
| `signalbricksTelemetry/app.groovy` | 34 | 12 (35%) | +4,467 | -689 | 3,778 lines |
| `signalbricksTelemetry/beta/app.groovy` | 26 | 9 (35%) | +4,371 | -593 | 3,778 lines |
| `signalbricksTelemetry/tests/LockManagementHarness.groovy` | 32 | 11 | +2,104 | -126 | 1,978 lines |
| `signalbricksIntegration/tests/RefreshHarness.groovy` | 25 | 16 | +535 | -29 | 506 lines |
| `signalbricksIntegration/tests/BookingsHarness.groovy` | 24 | 15 | +354 | -52 | 302 lines |
| `signalbricksIntegration/tests/ConnectHarness.groovy` | 23 | 15 | +602 | -183 | 419 lines |
| `signalbricksIntegration/tests/IntegrationHarness.groovy` | 15 | 9 | +1,757 | -61 | 1,696 lines |
| `signalbricksYaleLock/driver.groovy` | 1 | 0 | +1,849 | -0 | 1,849 lines |
| Legacy drivers (`dmsMonitor`, `dnsMadeEasyUpdater`, `cloudflareDnsUpdater`) | 2–3 each | 1 each (manifest) | — | — | 97 / 88 / 288 lines |

Two single-file monoliths (`signalbricksIntegration/app.groovy` at 3,076 lines and `signalbricksTelemetry/app.groovy` at 3,778 lines) account for **34 of 37** traced defect/reversal rows (the remaining 3 are HPM manifest/index fixes). `signalbricksIntegration` has nearly twice the `fix`-commit ratio of `signalbricksTelemetry` (59.5% vs 31.6% across all subsystem commits), driven by Z-Wave/Zigbee lock-driver variability and state-machine edge cases in door-code reconciliation.

---

## 1. Platform & Runtime Compatibility Failures

### [High] Groovy 4.0 CI passed a `@Field`-to-`@Field` reference that broke Hubitat Groovy 2.4 installation

- **Status:** Fixed in `82e092a` (PR #102, `2026-11-30`)
- **Introducing commit:** `1ce9e93` (PR #100, `2026-11-27`) at `signalbricksTelemetry/app.groovy:252` (duplicated in `signalbricksTelemetry/beta/app.groovy:252`)
- **Evidence:** `1ce9e93` initialized `@Field static final Map<String, Object> DEVICE_STATE_ATTRS` with `lock: REPORT_LOCK_STATES` (`L252`), referencing `@Field` `REPORT_LOCK_STATES` (`L244`). Hubitat hubs run Groovy 2.4, which rejects cross-`@Field` references in field initializers, whereas `.github/workflows/ci.yml` compiled and tested only on `groovy:4.0-jdk17`. Fixed 3 days later in `82e092a` (`signalbricksTelemetry/app.groovy:252-254`, `.github/workflows/ci.yml:19,75-80`).
- **Root cause:** Compiler/runtime version mismatch between CI (Groovy 4.0 / JDK 17) and production Hubitat hubs (Groovy 2.4 / JDK 8).
- **Impact:** If an app uses Groovy 4.0 syntax or semantics rejected by Groovy 2.4, then CI passes while installing or updating the app on production hubs fails completely.
- **Follow-up:** Open a follow-up issue to run `jobs.harness` under `GROOVY_24_IMAGE` (`groovy:2.4-jdk8`) in `.github/workflows/ci.yml` as well as `jobs.groovy-compile`.

### [High] Hub code-save evaluation with null `state`/`atomicState` broke HPM updates to Integration 1.3.5

- **Status:** Fixed in `f9260cd` (PR #28, `2026-10-27`)
- **Introducing commit:** `ba69ce7` (PR #25, `2026-10-27`) at `signalbricksIntegration/app.groovy:579`
- **Evidence:** `signalbricksIntegration/app.groovy` uses an inline static `preferences { page(name: 'main', ...) }` block (`L34-35`), which Hubitat evaluates with null `state`/`atomicState` when saving app code. `ba69ce7` called `codeRefreshStatus()` from the main page (`L65`), reading `atomicState.codeRefresh` (`L579`) without a null guard, causing HPM updates to fail with `Cannot get property 'codeRefresh' on null object` and roll back. Fixed 5h 44m later in `f9260cd` (now `signalbricksIntegration/app.groovy:1042-1044`) and pinned with a null-state render check in `RefreshHarness.groovy`.
- **Root cause:** Missing null-state guard and harness gap (harnesses initialized non-null `state`/`atomicState`, masking hub code-save lifecycle behaviour).
- **Impact:** If a page helper reads `state` or `atomicState` during Hubitat's code-save pass without guarding for null, then HPM package upgrades fail and roll back on hubs.
- **Follow-up:** Open a follow-up issue to run a mandatory null-state page-render test inside a shared harness base for every Hubitat app.

### [Medium] CI harness suite remains Groovy 4.0-only and `groovy-parse-check.groovy` auto-stubs arbitrary `hubitat.*` names

- **Status:** Still present on `main` (`9b7a08c`)
- **Introducing commits:** `d6ff5a8` (PR #11, `2026-10-26`) at `.github/workflows/ci.yml:32-57` (Groovy 4.0-only harness job, left unchanged in `82e092a` PR #102); `bc09211` (PR #107, `2026-12-07`) at `.github/scripts/groovy-parse-check.groovy:18-25` (regex auto-stubbing).
- **Evidence:** `.github/workflows/ci.yml:32-57` runs all 17 harnesses only on `GROOVY_IMAGE` (`groovy:4.0-jdk17`), leaving Groovy 2.4 / JDK 8 runtime incompatibilities untested. Meanwhile `.github/scripts/groovy-parse-check.groovy:20-24` synthesizes empty classes with varargs constructors for any token matching `(?:com\.)?hubitat(?:\.[a-z]\w*)*\.[A-Z]\w*`, silencing misspelled Hubitat class names or bad constructor arity across both compile jobs.
- **Root cause:** Incomplete CI remediation after the Groovy 2.4 incident and over-permissive compile-check stubbing.
- **Impact:** If code relies on JDK 9–17 APIs, Groovy 4 runtime semantics, or a misspelled `hubitat.*` class/constructor, then CI passes and the defect surfaces only on a live hub.
- **Follow-up:** Open a follow-up issue to execute harnesses under `GROOVY_24_IMAGE` and replace regex auto-stubbing in `.github/scripts/groovy-parse-check.groovy` with an explicit Hubitat class allow-list.

### [Low] Sibling Telemetry page-status helpers still omit the null-state guard added to Integration

- **Status:** Still present on `main` (`9b7a08c`)
- **Introducing commits:** `a233a77` (PR #47, `2026-10-29`) and `33be542` (PR #50, `2026-10-29`) at `signalbricksTelemetry/app.groovy:1175-1182` (`connectLinkUntil`), `L1436-1444` (`registerRetryStatus`), and `L1978-1986` (`reportStatus`).
- **Evidence:** After `f9260cd` (PR #28, `2026-10-27`), `signalbricksIntegration/app.groovy` guards `state == null || atomicState == null` in page helpers (`L163`, `L1044`, `L2838`, `L3004`), whereas `signalbricksTelemetry/app.groovy`'s corresponding helpers read `atomicState` and `state` directly (`L1176`, `L1437`, `L1980-1984`). Telemetry uses a dynamic `mainPage()` (`L364`), so live hub behaviour on code save differs from Integration's static `preferences` block and was not verified on a hub (see [Unverified](#unverified)).
- **Root cause:** Copy-paste drift across sibling apps.
- **Impact:** If Hubitat or a harness invokes Telemetry page-status helpers when `state` or `atomicState` is null, then rendering fails with a `NullPointerException`.
- **Follow-up:** Open a follow-up issue to add consistent `state == null || atomicState == null` guards to Telemetry's page-status helpers.

---

## 2. Lock-Code Reconciliation, Async Ordering & Retry Loops

### [High] App-wide `unsubscribe()`/`unschedule()` silently broke lock confirmation, followed by four retry-cap reversals

- **Status:** Fixed in `908e4a2` (`2026-05-02`) and `d198cc9` (`2026-05-05`); dormant outbound webhook later removed in `46dfa92` (PR #87, `2026-11-18`)
- **Introducing commits:** `b9dafc8` (`2026-03-26`) at `signalbricksIntegration/app.groovy:117,279,289,484`; `a405178` (`2026-03-27`) at `L485`; `908e4a2` (`2026-05-02`) at `L487,519,672`.
- **Evidence:** The initial port (`b9dafc8`) called app-wide `unsubscribe()` and `unschedule()` in `SyncState()` and `webhook()` whenever `state.sbId` was unset, tearing down `codeChangedHandler` and pending `trySetCode`/`tryDeleteCode` timers on every lock event in dispatcher-only deployments; `btnReset` also cleared `state.bookings` instead of `atomicState.bookings` without re-subscribing. Before that root cause was fixed in `908e4a2` (`2026-05-02`), three symptom patches tuned `reconcileDoorCodes` retries (`a405178` cap=10 -> `7b287c0` cap=4 three minutes later -> `791c4e2` delay 60s to 180s next day), and `908e4a2`'s new `sbMaxSetCodeAttempts = 6` cap was reversed 3 days later in `d198cc9` (`2026-05-05`) because slow locks needed uncapped retries with a 600s delay ceiling.
- **Root cause:** Misunderstanding of app-wide Hubitat lifecycle APIs (`unsubscribe`/`unschedule`), `state` vs `atomicState` mismatch, and unvalidated retry parameters patched without tests.
- **Impact:** If app-wide `unsubscribe()`/`unschedule()` runs on lock events or retry caps give up too early, then guest door codes are never confirmed or written to locks while app state drifts optimistically.
- **Follow-up:** Open a follow-up issue to keep lifecycle teardown (`unsubscribe`/`unschedule`) and retry-termination invariants covered by explicit tests in `IntegrationHarness.groovy`.

### [High] Unread, encrypted, and timed-out `lockCodes` reads disrupted reconciliation across a 19-day fix-and-reversal chain

- **Status:** Fixed in `7119bb1` (PR #56, `2026-11-04`), `a5d8895` (PR #58, `2026-11-05`), and `93efb11` (PR #99, `2026-11-23`)
- **Introducing commits:** `b9dafc8` (`2026-03-26`) at `signalbricksIntegration/app.groovy:416`; `ba69ce7` (PR #25, `2026-10-27`) at `codeRefreshOnLockCodes`; `7119bb1` (PR #56, `2026-11-04`) at `codeRefreshLockDone` (`L810,827-844`).
- **Evidence:** Initially `reconcileDoorCodes` called `parseJson(lockCodesRaw)` directly (`b9dafc8:L416`), treating empty/unread `lockCodes` as an empty lock and crashing the whole reconcile on encrypted or unreadable JSON. `7119bb1` (PR #56, `2026-11-04`) deferred writes until a read completed, and `a5d8895` (PR #58, `2026-11-05`) added `decrypt()` and per-lock unreadable isolation (`helperParseLockCodes`, now `signalbricksIntegration/app.groovy:1143`). However, `7119bb1`'s `codeRefreshLockDone` inferred a completed empty read via `lock.getLastActivity() >= stepAt` even when the read timed out, and `codeRefreshOnLockCodes` ignored early `lockCodes` events before `floorSec` — requiring `93efb11` (PR #99, `2026-11-23`) to reverse that heuristic and add `codeReadEmptyRecheck()` (`signalbricksIntegration/app.groovy:581-595`) to clear erroneous empty-read marks on upgraded hubs.
- **Root cause:** Incomplete state modeling of asynchronous Z-Wave/Zigbee `getCodes()` reads, encrypted driver payloads, and timeout vs completion semantics.
- **Impact:** If `reconcileDoorCodes` mistakes an unread, encrypted, or timed-out `lockCodes` attribute for an empty lock, then it either crashes across all locks or writes booking codes into slots already occupied by other codes.
- **Follow-up:** Open a follow-up issue to maintain an explicit state-transition matrix for `lockCodes` read states (unread, reading, settled-empty, timed-out, encrypted, unreadable) in `RefreshHarness.groovy` and `IntegrationHarness.groovy`.

### [High] Lock-full crash, hyphenated guest-name parse crash, and duplicate-code slot failures in `reconcileDoorCodes`

- **Status:** Fixed in `589927a` (PR #2, `2026-08-17`) and `5ea151f` (PR #96, `2026-11-22`)
- **Introducing commit:** `b9dafc8` (`2026-03-26`) at `signalbricksIntegration/app.groovy:454` (`availableCodePositions[index++]`), `L1137` (`split('-')`), and `reconcileDoorCodes` (`L415-485`).
- **Evidence:** In `b9dafc8`, `int codePosition = availableCodePositions[index++]` (`L454`) threw `GroovyCastException` when a lock had no free slot above `minCodePosition`, aborting reconciliation for all remaining bookings/locks; `helperHasDuplicateCode` (`L1137`) used `split('-')`/`substring(indexOf('ORB'))`, which threw on hyphenated guest names and constructed mismatched map keys (`589927a`, PR #2). Separately, `reconcileDoorCodes` tried to write one slot per booking even when two concurrent bookings on the same lock shared the same code, which locks reject as duplicate — fixed in `5ea151f` (PR #96, `2026-11-22`) via `helperSharedSlots` (`signalbricksIntegration/app.groovy:2233`).
- **Root cause:** Edge-case blindness in the inherited OwnerRez port (full locks, hyphenated names, shared booking codes) and fragile delimiter-based parsing.
- **Impact:** If a lock fills up, a guest name contains hyphens, or two active bookings share a code, then reconciliation throws or fails to keep the code active on the lock.
- **Follow-up:** Open a follow-up issue to keep boundary fixtures (full lock, hyphenated names, shared codes) as permanent regression cases in `IntegrationHarness.groovy`.

### [Medium] Seven-PR fix-on-fix chain for lock-driver naming, case-folding, numeric types, hidden codes, and prefix changes

- **Status:** Fixed in `f86dc28` (PR #54, `2026-11-04`), `675eae5` (PR #60, `2026-11-05`), `264551c` (PR #62, `2026-11-05`), `ab79b42` (PR #65, `2026-11-05`), `ba948aa` (PR #73, `2026-11-06`), and `4715c6e` (PR #76, `2026-11-06`)
- **Introducing commits:** `b9dafc8` (`2026-03-26`, `signalbricksIntegration/app.groovy:460`), `908e4a2` (`2026-05-02`, `codeChangedHandler`), `be128a0` (PR #8, `2026-10-26`, `signalbricksTelemetry/app.groovy:1094` `codeChangeApplied`), `675eae5` (PR #60, `2026-11-05`), and `264551c` (PR #62, `2026-11-05`).
- **Evidence:** Between `2026-11-04` and `2026-11-06`, real lock-driver quirks triggered a rapid cascade of patch releases, including two same-hour fix-on-fix commits on `2026-11-05`:
  - `f86dc28` (PR #54): changing `codeNamePrefix` orphaned active codes written under the old prefix (`previousPrefixInUse`, now `signalbricksIntegration/app.groovy:2562`).
  - `675eae5` (PR #60, `19:22`): `codeChangedHandler` confirmed writes on any event for the slot without matching reported name/code.
  - `264551c` (PR #62, `20:01`, +38m): `helperTrackedVerdict`, `trySetCode` guard, and duplicate checks remained case-sensitive after PR #60 made `helperEventVerdict` case-insensitive.
  - `ab79b42` (PR #65, `20:33`, +32m): `sbCodes[bookingId].code != booking.code` triggered spurious rewrites when drivers reported numeric codes vs String booking codes (`helperCodeText`, now `L2439`), and `helperCodeNameId` did not reject ambiguous multi-ID names (`helperCodeNameIds`, now `L2430`).
  - `ba948aa` (PR #73, `11-06`): locks that mask/hide codes (`********`) caused repeated rewrites on every reconcile, and `verifySetCode` retried bookings that were no longer current (`helperRetryWanted`, now `L1486`).
  - `4715c6e` (PR #76, `11-06`): brought Telemetry's `codeChangeApplied` (`sameName`, now `signalbricksTelemetry/app.groovy:3235`) into case-insensitive parity with Integration.
- **Root cause:** Real-world lock-driver variability (case-folding, truncation, numeric JSON codes, dropped leading zeros, masked codes) discovered incrementally in production rather than captured in a shared driver-quirk test matrix across both apps.
- **Impact:** If lock-code matching or confirmation logic is patched per incident in one app without checking sibling helpers and driver-quirk variants, then each fix leaves adjacent paths broken and causes repeated rewrite loops or missed confirmations.
- **Follow-up:** Open a follow-up issue to codify one shared lock-driver quirk test matrix (case-folding, numeric codes, dropped leading zeros, masked codes, placeholder names, truncation) exercised by both Integration and Telemetry harnesses.

### [Low] `apiGetInfo()` still falls back to `state.bookings` via `helperFindNextBooking(null)` while sync endpoints write `atomicState.bookings`

- **Status:** Still present on `main` (`9b7a08c`)
- **Introducing commit:** `b9dafc8` (`2026-03-26`), left unchanged in `7332115` (PR #94, `2026-11-20`)
- **Evidence:** `signalbricksIntegration/app.groovy:1707-1708` reads `bookings: atomicState.bookings` alongside `nextBooking: helperFindNextBooking(null)`. At `signalbricksIntegration/app.groovy:2176-2181`, `helperFindNextBooking(null)` falls back to `state.bookings`, whereas `apiSync`, `apiSyncPatch`, and `apiSyncBooking` write `atomicState.bookings`.
- **Root cause:** Incomplete migration from `state` to `atomicState` in the original OwnerRez port (the same bug class that broke `btnReset` in `b9dafc8` -> `908e4a2`).
- **Impact:** If `state` and `atomicState` views diverge during or immediately after a sync on a Hubitat hub, then `GET /info` can return a `nextBooking` that disagrees with `bookings` (live hub runtime behaviour not verified; see [Unverified](#unverified)).
- **Follow-up:** Open a follow-up issue to pass `atomicState.bookings` explicitly in `apiGetInfo()` and audit `state` vs `atomicState` mixing across both apps.

---

## 3. Rapid Merge Bursts, Reversals & Review Follow-Up Clusters

### [Medium] Same-day `1.8.0` -> `1.9.0` Telemetry settings-schema reversal discarded freshly written code and tests 3h 38m after merge

- **Status:** Replaced in `ff84a6e` (PR #83, `2026-11-16`); 6 Telemetry harnesses still retain a `codeLocks` compatibility shim on `main` (`9b7a08c`)
- **Introducing commit:** `d421009` (PR #81, `2026-11-16 14:43`, +2,035 / -135 lines across 15 files)
- **Evidence:** `d421009` shipped `signalbricksTelemetry` `1.8.0` with a new `managedLocks` / `fullControlLocks` multi-list settings model and a 269-line `SettingsMigrationHarness.groovy`. Three hours and 38 minutes later (`2026-11-16 18:21`), `ff84a6e` (PR #83, +1,344 / -868 lines across 13 files) replaced that entire model with a single `locks` list and per-feature toggles (`migrateSettings` / `syncFeatures`, now `signalbricksTelemetry/app.groovy:365-367,680`), rewriting 504 lines (+386 / -118) of `SettingsMigrationHarness.groovy` and inserting `codeLocks` compatibility shims into 6 existing harnesses.
- **Root cause:** Large settings-schema and migration PR merged before the operator UX and settings contract had settled.
- **Impact:** If a multi-thousand-line settings schema merges before UX/contract alignment, then hubs that pick up the intermediate version require multi-hop migration code (`MIGRATION_MAX_RUNS`, `app.groovy:187`) and test harnesses accumulate long-lived compatibility shims.
- **Follow-up:** Open a follow-up issue to retire the legacy `codeLocks` test shim in the 6 Telemetry harnesses and require an approved settings contract before merging schema migrations.

### [Medium] Immediate post-merge follow-up bursts on Reconnect, Hub Reporting, and initial Telemetry registration

- **Status:** Fixed in `47ad302` (PR #9, `2026-10-26`), `16381f6` (PR #49, `2026-10-29`), `46116ff` (PR #51, `2026-10-29`), and `2eb13fa` (PR #53, `2026-10-30`)
- **Introducing commits:** `81508bc` (PR #6, `2026-10-25`) at `signalbricksTelemetry/app.groovy:199`; `a233a77` (PR #47, `2026-10-29`) at `signalbricksIntegration/app.groovy:93` and `signalbricksTelemetry/app.groovy:264`; `33be542` (PR #50, `2026-10-29`) at `signalbricksIntegration/app.groovy:513,641` and `signalbricksTelemetry/app.groovy:808`.
- **Evidence:** During the `2026-10-26` (10 commits) and `2026-10-29` (8 commits) merge bursts, three features required immediate post-merge fixes:
  - `81508bc` (PR #6) called `registerWithPlatform()` unconditionally on `updated()`, triggering raw `403 TOKEN_NOT_BOUND_TO_APP` errors on hubs with lock management off until `47ad302` (PR #9, `10-26`).
  - `a233a77` (PR #47, `19:29`) shipped a two-step Reconnect button and local-IP back link before review completed; `16381f6` (PR #49, `21:08`, +1h 39m) replaced it with a single `/reconnect` endpoint, added the 24h registration retry tail, and removed the back link; `2eb13fa` (PR #53, `10-30 06:22`, +9h 14m) followed up again on reconnect lock state and window handling.
  - `33be542` (PR #50, `21:40`) called unguarded `sbAnnounceAppInfo()`/`sbScheduleAppInfo()` ahead of booking scheduling and reported `'updated'` on first Connect; `46116ff` (PR #51, `22:29`, +49m) moved both after booking setup, wrapped them in `try/catch`, and fixed the initial `'installed'` trigger.
- **Root cause:** Merging feature PRs ahead of review completion during rapid same-day bursts (the `16381f6` commit body explicitly notes: `#47 shipped 1.4.4 and 1.5.2 before the review fixes`).
- **Impact:** If feature PRs are merged and released to HPM before review completes, then hubs receive intermediate broken/superseded versions and churn cascades across both apps and all 17 harnesses.
- **Follow-up:** Open a follow-up issue to require review sign-off before releasing HPM versions on `main` (or use the existing HPM beta channel for unreviewed trials).

### [Low] HPM manifest schema drift and cross-package edits without version bumps delayed HPM delivery

- **Status:** Manifest schema fixed in `d6ff5a8` (PR #11, `2026-10-26`) and `0e6b261` (PR #75, `2026-11-06`); cross-package edit fixed in `bf06c8f` (PR #89, `2026-11-19`); no CI check for un-bumped source edits on `main` (`9b7a08c`)
- **Introducing commits:** `a0aeba8` (`2025-06-09`), `0fac884` (`2026-05-06`, omitted `cloudflareDnsUpdater` from `repository.json`), `d6ff5a8` (PR #11, `2026-10-26`, `.github/scripts/check-manifests.py` did not validate HPM schema keys/categories/tags), and `2cd92ba` (PR #88, `2026-11-19 14:27`, edited `signalbricksIntegration/app.groovy:44,56,61-62` without bumping its version or manifest).
- **Evidence:** `080ad02` (`2025-06-09`) fixed `hpm-manifest.json` -> `repository.json`; `d6ff5a8` (PR #11, `2026-10-26`) discovered `cloudflareDnsUpdater` had been missing from `repository.json` for 5.5 months; `0e6b261` (PR #75, `2026-11-06`) fixed non-HPM manifest keys and invalid categories/tags across all three legacy drivers and `repository.json`, adding strict validation in `.github/scripts/check-manifests.py:31-58,136-154`. Later, `2cd92ba` (PR #88, `2026-11-19`) modified `signalbricksIntegration/app.groovy` in a Telemetry PR without bumping Integration's version, requiring a follow-up release PR `bf06c8f` (PR #89, +2h 43m) to deliver the change via HPM.
- **Root cause:** Missing CI enforcement for HPM manifest schema fields (until PR #75) and for source-change-requires-version-bump (still absent).
- **Impact:** If a package's source file changes without a corresponding version and `packageManifest.json` update, then HPM does not offer the update to hubs until a manual follow-up release PR is merged.
- **Follow-up:** Open a follow-up issue to add a CI check warning or failing when a PR modifies a package's `app.groovy` or `driver.groovy` without bumping its version and `packageManifest.json`.

---

## 4. Fixed Security-Adjacent Defect History (Commit-Subject Level Only)

> Per `CONTRIBUTING.md` and `SECURITY.md`, fixed security-adjacent commits are summarized strictly at their public commit-subject level. Security findings are tracked privately under `SECURITY.md`.

### [Info] Twelve fixed security-adjacent commits traced to introducing commits and root-cause clusters

- **Status:** All 12 commits are fixed on `main` (`9b7a08c`)
- **Evidence:**
  1. `76fb8c2` (PR #5, `2026-10-23`, `signalbricksTelemetry/app.groovy:983`) — *"match pin keys exactly, code only in lock context"* — introduced by `ffe2b43` (PR #4, `2026-10-23`, `L174,199`); fixed 14m post-merge.
  2. `b93050d` (PR #7, `2026-10-26`, `signalbricksTelemetry/app.groovy:2092`) — *"match booking codes on upper-case ORB at start or after a space"* — introduced by `81508bc` (PR #6, `2026-10-25`, `L599`).
  3. `488516d` (PR #21, `2026-10-27`, `signalbricksTelemetry/app.groovy:2092`, embedded Telemetry `1.3.4` fix) — *"treat ORB followed by a digit anywhere as a booking code"* — introduced by `b93050d` (PR #7, `2026-10-26`, `L610`) / `81508bc` (PR #6, `2026-10-25`, `L599`).
  4. `fbb3a7a` (PR #39, `2026-10-29`, `signalbricksIntegration/app.groovy:1686`, `signalbricksTelemetry/app.groovy:3170`) — *"no exception messages with codes in logs or responses"* — introduced by `b9dafc8` (`2026-03-26`, `L607,695`), `81508bc` (PR #6, `2026-10-25`), and `be128a0` (PR #8, `2026-10-26`).
  5. `2eb13fa` (PR #53, `2026-10-30`, `signalbricksIntegration/app.groovy:2992`, `signalbricksTelemetry/app.groovy:567,1082`) — *"reconnect lock state and window follow-up"* — introduced by `a233a77` (PR #47, `2026-10-29`), `16381f6` (PR #49, `2026-10-29`), and `81508bc` (PR #6, `2026-10-25`).
  6. `4bcc129` (PR #68, `2026-11-05`, `signalbricksIntegration/app.groovy:2776-2785,2854`) — *"replace the access token when SignalBricks no longer accepts the connection"* — introduced by `40005e2` (PR #35, `2026-10-27`, `L2055`).
  7. `3807c9d` (PR #69, `2026-11-05`, `signalbricksTelemetry/app.groovy:459,910-922`) — *"replacing the fingerprint key requires approval on the hub"* — introduced by `34abf8b` (PR #10, `2026-10-26`, `L223,864`).
  8. `7afeb91` (PR #72, `2026-11-05`, `signalbricksTelemetry/app.groovy:2123`) — *"booking codes in any letter case, Select all and Clear"* — introduced by `8661468` (PR #42, `2026-10-29`) and `488516d` (PR #21, `2026-10-27`).
  9. `4715c6e` (PR #76, `2026-11-06`, `signalbricksTelemetry/app.groovy:147-152,3235`) — *"code confirmations ignore letter case, more secret fields removed from events"* — introduced by `be128a0` (PR #8, `2026-10-26`, `L1094`) and `76fb8c2` (PR #5, `2026-10-23`).
  10. `2cd92ba` (PR #88, `2026-11-19`, `signalbricksTelemetry/app.groovy:2103`) — *"protect booking codes under the OwnerRez app's GO: prefix"* — extended `8661468` (PR #42, `2026-10-29`) and `7afeb91` (PR #72, `2026-11-05`).
  11. `7332115` (PR #94, `2026-11-20`, `signalbricksIntegration/app.groovy:1863-1896`) — *"sync replies no longer include full door codes"* — introduced by `b9dafc8` (`2026-03-26`).
  12. `4799204` (PR #108, `2026-12-08`, `signalbricksTelemetry/app.groovy:2117,2746,3180`) — *"check the slot's code before re-sending to a placeholder-named slot"* — introduced by `be128a0` (PR #8, `2026-10-26`, `L887`).
- **Root cause:** Same recurring structural drivers seen in non-security defects: incremental rule refinement across sibling apps (5 commits touching booking-code naming/prefix matching across `2026-10-26`–`2026-11-19`), legacy port defaults from `b9dafc8`, and post-merge hardening during high-velocity bursts.
- **Impact:** If shared naming, retry, and error-handling conventions are evolved incrementally across two separate monolithic apps rather than from a unified contract and shared test matrix, then parity gaps recur across releases.
- **Follow-up:** Open a follow-up issue to keep a shared cross-app test fixture matrix covering naming/case/placeholder parity across `signalbricksIntegration` and `signalbricksTelemetry`.

---

## Unverified

The following items were **not available to this audit** from the local checkout and git history:

1. **Agent, model, and tooling lane attribution per commit/PR:** Git commit metadata contains only the human author/committer (`ChrisOgden` / `Christopher Ogden` / `GitHub`) and no agent-lane trailers or workflow labels. Whether specific merge bursts corresponded to particular agent/model rollouts could not be verified.
2. **GitHub PR review threads, approvals, and branch-protection history:** PR descriptions, reviewer comments, approval timestamps, and whether PRs in rapid merge bursts (such as `2026-10-26`, `2026-10-29`, and `2026-11-05`) were merged without review live on GitHub and were not accessible locally.
3. **Linked GitHub issue bodies (`#1`–`#108` and `signalbricks/platform#*`):** Full issue descriptions, customer/hub incident reports, and production impact timelines referenced in commit messages were not available to this audit.
4. **Live Hubitat hub runtime behaviour:** No live Hubitat hub was available to verify runtime behaviour of Telemetry's `mainPage()` null-state paths or `apiGetInfo()`'s `state.bookings` vs `atomicState.bookings` lookup.
5. **Local CI runtime execution where tools are absent:** Manifest validation (`check-manifests.py`) was executed locally, while any CI steps requiring unavailable local services (Docker daemon / Groovy images / `gitleaks`) could not be executed locally.
