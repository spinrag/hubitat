# Audit: Bug Tracing, Reversals, and High-Churn Defect Clusters

- **Repository:** `spinrag/hubitat`
- **Audit date:** 2026-12-22
- **Audited ref:** `main` at `9b7a08c` (`2026-12-22`, PR #110)
- **Audit window:** Full repository history (`a0aeba8` on `2025-06-09` through `9b7a08c` on `2026-12-22`), covering **76 commits** total (**32 `fix` commits**, **2 `feat`/`ci` commits with embedded fixes**, and **3 non-`fix` behavioral/schema replacements or release follow-ups** — **37 traced defect/change rows** in the timeline), including **62 GitHub squash-merged PRs** from `589927a` (PR #2, `2026-08-17`) onward.
- **Disclosure note:** Security findings are tracked privately under `SECURITY.md`. Lock-code and booking-code defects in this public report are described only by user-visible symptom, release version, SHA, PR, and date; code-level details and line pointers for those paths are withheld under `CONTRIBUTING.md`.

## Scope Notes (Parts of the Brief That Do Not Apply)

- **No explicit `git revert` commits:** `git log --grep='[Rr]evert'` returns zero commits across all 76 commits. Behavioral and schema reversals in this repository occur as forward-roll patch releases or same-day replacement PRs rather than git reverts.
- **Author / agent lane attribution:** Git history records only `ChrisOgden` (direct commits `2025-06-09` through `2026-05-06`) and `Christopher Ogden` (GitHub squash merges `2026-08-17` through `2026-12-22`), with no agent, model, or tool trailers in commit messages. Per-PR agent/tool lane attribution and GitHub PR review histories are not available to this audit (see [Unverified](#unverified)).
- **Legacy drivers have minimal history:** `dmsMonitor`, `dnsMadeEasyUpdater`, and `cloudflareDnsUpdater` were each touched in only 2–3 commits total, with a single manifest-format fix (`0e6b261`, PR #75, `2026-11-06`).
- **Yale lock driver is too new for post-release bug history:** `signalbricksYaleLock` was introduced in one commit (`bc09211`, PR #107, `2026-12-07`) and has zero subsequent bug-fix commits on `main`.

---

## Top 5 Systemic Guardrails

1. **Run the entire harness suite under Hubitat's Groovy 2.4 / JDK 8 runtime (not only Groovy 4.0) and require an explicit Hubitat class allow-list in `groovy-parse-check.groovy`** — Prevents Groovy 2.4 compatibility regressions like `1ce9e93` -> `82e092a` (PR #100 -> #102) and stops regex auto-stubbing (`bc09211`, PR #107) from masking misspelled hub classes.
2. **Require a shared lock-driver variability and read-lifecycle test matrix before merging changes to lock-code syncing** — Targets the multi-release lock-code fix chain in `signalbricksIntegration` (unreadable/encrypted/timed-out reads, driver name-formatting differences, numeric vs text codes, dropped leading zeros, hidden codes, shared codes, full locks).
3. **Add a null-state hub-save render test to every app's shared harness base and keep sibling helpers in parity** — Prevents HPM code-save rollback crashes like `ba69ce7` -> `f9260cd` (PR #25 -> #28) and closes sibling parity drift between `signalbricksIntegration` and `signalbricksTelemetry`.
4. **Stage multi-PR feature bundles and settings-schema changes on the HPM beta channel before cutting stable HPM releases** — Limits fleet exposure to intermediate releases during rapid merge bursts where same-day replacements or follow-ups occurred (`d421009` -> `ff84a6e` 3h 38m apart; `a233a77` -> `16381f6` 1h 39m apart; `33be542` -> `46116ff` 49m apart).
5. **Enforce a CI check requiring a version and `packageManifest.json` update whenever a package's `app.groovy` or `driver.groovy` changes** — Stops silent HPM delivery gaps like `0fac884` -> `d6ff5a8` and `2cd92ba` -> `bf06c8f` (PR #88 -> #89).

---

## Timeline Table

> **Author/Lane note:** The `Introducing Author/Lane` column records the git author and merge lane of the **introducing** commit (not the fixing commit); agent/tool lane is not available to this audit. **Disclosure note:** For lock-code, booking-code, and security-adjacent rows, code-level details and line pointers are omitted (`evidence withheld under the disclosure policy`).

| Date | Bug/Fix PR | Introducing Commit/Date | Introducing Author/Lane | Root Cause | Pattern |
| --- | --- | --- | --- | --- | --- |
| 2025-06-09 | `080ad02` (direct; fix `repository.json`; see §3) | `a0aeba8` (`2025-06-09`) | ChrisOgden (direct) | Non-HPM repository filename/format (`hpm-manifest.json` vs `repository.json`) | Same-day post-release fix (+37m) |
| 2026-03-27 | `a405178` (direct; add outer reconcile retry cap of 10; see §2; evidence withheld under the disclosure policy) | `b9dafc8` (`2026-03-26`) | ChrisOgden (direct) | Initial port lacked an outer reconcile retry limit | Initial retry-cap addition (+19h) |
| 2026-03-27 | `7b287c0` (direct; lower outer reconcile retry cap from 10 to 4; see §2; evidence withheld under the disclosure policy) | `a405178` (`2026-03-27`) | ChrisOgden (direct) | Outer retry cap lowered immediately after introduction | Same-day cap adjustment (+3m) |
| 2026-03-28 | `791c4e2` (direct; raise outer reconcile retry delay from 60s to 180s; see §2; evidence withheld under the disclosure policy) | `b9dafc8` (`2026-03-26`) | ChrisOgden (direct) | Retry delay change (triggering cause not recorded in commit; see Unverified) | Iterative retry-parameter tuning |
| 2026-05-02 | `908e4a2` (direct; Integration 1.3.1 preserve subscriptions, add per-write retries, raise outer cap 4 -> 20; see §2; evidence withheld under the disclosure policy) | `b9dafc8` (`2026-03-26`) | ChrisOgden (direct) | App-wide subscription/schedule teardown prevented lock confirmations (per `908e4a2` commit message) | Lifecycle teardown fix |
| 2026-05-05 | `d198cc9` (direct; Integration 1.3.2 uncapped per-write retries with 600s delay ceiling; see §2; evidence withheld under the disclosure policy) | `908e4a2` (`2026-05-02`) | ChrisOgden (direct) | Separate 6-attempt per-write cap stopped retrying too early on slow locks (per `d198cc9` commit message) | Forward removal of per-write cap (+3d) |
| 2026-08-17 | `589927a` (PR #2; Integration 1.3.3 full-lock and hyphenated-name handling; see §2; evidence withheld under the disclosure policy) | `b9dafc8` (`2026-03-26`) | ChrisOgden (direct) | Full-lock crash and hyphenated-name parse error (per `589927a` commit message) | Edge-case blindness on initial port |
| 2026-10-23 | `76fb8c2` (PR #5; event payload filtering fix; see §4; evidence withheld under the disclosure policy) | `ffe2b43` (PR #4, `2026-10-23`) | Christopher Ogden (PR; lane N/A) | Over-broad event-field filtering | Immediate post-merge follow-up (+14m) |
| 2026-10-26 | `b93050d` (PR #7; Telemetry 1.1.1 booking-code matching fix; see §4; evidence withheld under the disclosure policy) | `81508bc` (PR #6, `2026-10-25`) | Christopher Ogden (PR; lane N/A) | Booking-code matching refinement | Next-day follow-up after feature merge |
| 2026-10-26 | `47ad302` (PR #9; Telemetry 1.2.1 register only when needed, reconnect prompt; see §3) | `81508bc` (PR #6, `2026-10-25`) | Christopher Ogden (PR; lane N/A) | Unconditional registration on `updated()` produced a 403 error on pre-existing hubs (per `47ad302` commit message) | Rapid merge burst (10 commits on `10-26`) |
| 2026-10-26 | `d6ff5a8` (PR #11; embedded fix: list Cloudflare DNS Updater in `repository.json`; see §3) | `0fac884` (`2026-05-06`) | ChrisOgden (direct) | Missing manifest index entry (no CI manifest check before PR #11) | Pre-CI config drift caught by CI rollout |
| 2026-10-27 | `488516d` (PR #21; embedded fix: Telemetry 1.3.4 booking-code matching parity; see §4; evidence withheld under the disclosure policy) | `b93050d` (PR #7, `2026-10-26`); `81508bc` (PR #6, `2026-10-25`) | Christopher Ogden (PR; lane N/A) | Booking-code matching drift across sibling apps | Iterative matching refinement |
| 2026-10-27 | `f9260cd` (PR #28; Integration 1.3.6 hub save null-state crash; see §1) | `ba69ce7` (PR #25, `2026-10-27`) | Christopher Ogden (PR; lane N/A) | Missing null guard on `atomicState` during Hubitat code-save page render (per `f9260cd` commit message) | Same-day hotfix (+5h 44m); harness omitted hub-save contract |
| 2026-10-29 | `fbb3a7a` (PR #39; Integration 1.4.2, Telemetry 1.4.1 exception-handling hardening; see §4; evidence withheld under the disclosure policy) | `b9dafc8` (`2026-03-26`); `81508bc` (PR #6, `2026-10-25`); `be128a0` (PR #8, `2026-10-26`) | ChrisOgden (direct); Christopher Ogden (PR; lane N/A) | Exception-handling hardening in logs and responses | Cross-app hardening pass |
| 2026-10-29 | `16381f6` (PR #49; Integration 1.4.5, Telemetry 1.5.3 Reconnect review follow-up; see §3) | `a233a77` (PR #47, `2026-10-29`); `b2a4ad8` (PR #41, `2026-10-29`); `750b9e8` (PR #45, `2026-10-29`) | Christopher Ogden (PR; lane N/A) | Observed pattern: #47 shipped before review fixes (per `16381f6` commit message); review process details unverified | Immediate post-merge follow-up (+1h 39m) in 8-commit burst |
| 2026-10-29 | `46116ff` (PR #51; Integration 1.4.7, Telemetry 1.6.1 hub reporting review follow-up; see §3) | `33be542` (PR #50, `2026-10-29`) | Christopher Ogden (PR; lane N/A) | Unguarded announcement ordering before booking schedules and wrong initial report trigger; observed pattern: rapid post-merge follow-up | Immediate post-merge follow-up (+49m) in 8-commit burst |
| 2026-10-30 | `2eb13fa` (PR #53; Integration 1.4.8, Telemetry 1.6.2 reconnect lock-state and window follow-up; see §4; evidence withheld under the disclosure policy) | `a233a77` (PR #47, `2026-10-29`); `16381f6` (PR #49, `2026-10-29`); `81508bc` (PR #6, `2026-10-25`) | Christopher Ogden (PR; lane N/A) | Reconnect lock-state and window follow-up | 3rd release in 11h on Reconnect |
| 2026-11-04 | `f86dc28` (PR #54; Integration 1.4.9 code-name prefix handling; see §2; evidence withheld under the disclosure policy) | `b9dafc8` (`2026-03-26`) | ChrisOgden (direct) | Edge-case blindness on code-name prefix changes | Start of 9-release Integration lock-code burst |
| 2026-11-04 | `7119bb1` (PR #56; Integration 1.4.10 defer code writes during unread/in-progress reads; see §2; evidence withheld under the disclosure policy) | `b9dafc8` (`2026-03-26`); `ba69ce7` (PR #25, `2026-10-27`) | ChrisOgden (direct); Christopher Ogden (PR; lane N/A) | Code writes ran before a lock's code read finished | Lock-code fix-on-fix chain |
| 2026-11-05 | `a5d8895` (PR #58; Integration 1.4.11 encrypted and unreadable lock-code lists; see §2; evidence withheld under the disclosure policy) | `b9dafc8` (`2026-03-26`); `7119bb1` (PR #56, `2026-11-04`) | ChrisOgden (direct); Christopher Ogden (PR; lane N/A) | Separate parse-error failure path for encrypted/unreadable lock-code lists vs early return on missing lists | Lock-code fix-on-fix chain (8-commit day) |
| 2026-11-05 | `675eae5` (PR #60; Integration 1.4.12 write confirmation verification; see §2; evidence withheld under the disclosure policy) | `908e4a2` (`2026-05-02`) | ChrisOgden (direct) | Write confirmation accepted events without verifying slot data (introduced in `908e4a2`) | Lock-code fix-on-fix chain (8-commit day) |
| 2026-11-05 | `264551c` (PR #62; Integration 1.4.13 code-name matching and leading-zero warning; see §2; evidence withheld under the disclosure policy) | `675eae5` (PR #60, `2026-11-05`) | Christopher Ogden (PR; lane N/A) | Partial fix across sibling matching paths after PR #60 | Same-hour fix-on-fix (+38m) in 8-commit burst |
| 2026-11-05 | `ab79b42` (PR #65; Integration 1.4.14 numeric code comparison and ambiguous code-name handling; see §2; evidence withheld under the disclosure policy) | `b9dafc8` (`2026-03-26`); `264551c` (PR #62, `2026-11-05`) | ChrisOgden (direct); Christopher Ogden (PR; lane N/A) | Numeric vs text code comparison mismatch; ambiguous code-name handling | Same-hour fix-on-fix (+32m) in 8-commit burst |
| 2026-11-05 | `4bcc129` (PR #68; Integration 1.4.15 connection token replacement; see §4; evidence withheld under the disclosure policy) | `40005e2` (PR #35, `2026-10-27`) | Christopher Ogden (PR; lane N/A) | Connection token replacement on rejected connection | 8-commit burst (`2026-11-05`) |
| 2026-11-05 | `3807c9d` (PR #69; Telemetry 1.6.3 fingerprint-key approval; see §4; evidence withheld under the disclosure policy) | `34abf8b` (PR #10, `2026-10-26`) | Christopher Ogden (PR; lane N/A) | Missing hub-local approval gate for key replacement | 8-commit burst (`2026-11-05`) |
| 2026-11-05 | `7afeb91` (PR #72; Telemetry 1.6.4/1.6.5 booking-code matching fix, Select all & Clear; see §4; evidence withheld under the disclosure policy) | `8661468` (PR #42, `2026-10-29`); `488516d` (PR #21, `2026-10-27`) | Christopher Ogden (PR; lane N/A) | Booking-code matching drift across code paths | Sibling parity catch-up in 8-commit burst |
| 2026-11-06 | `ba948aa` (PR #73; Integration 1.4.16 duplicate-code checks and hidden-code handling; see §2; evidence withheld under the disclosure policy) | `b9dafc8` (`2026-03-26`); `ab79b42` (PR #65, `2026-11-05`) | ChrisOgden (direct); Christopher Ogden (PR; lane N/A) | Repeated rewrites on locks that hide codes; stale retries for ended bookings | Lock-code fix-on-fix chain (4-commit burst) |
| 2026-11-06 | `0e6b261` (PR #75; valid HPM categories/tags and manifest format; see §3) | `a0aeba8` (`2025-06-09`); `0fac884` (`2026-05-06`); `ffe2b43` (`2026-10-23`); `488516d` (`2026-10-27`); `d6ff5a8` (PR #11, `2026-10-26`) | ChrisOgden (direct); Christopher Ogden (PR; lane N/A) | Non-HPM manifest keys and invalid categories/tags unvalidated by `check-manifests.py` | Under-specified CI manifest checker |
| 2026-11-06 | `4715c6e` (PR #76; Telemetry 1.6.6 code confirmation matching and event filtering; see §4; evidence withheld under the disclosure policy) | `be128a0` (PR #8, `2026-10-26`); `76fb8c2` (PR #5, `2026-10-23`) | Christopher Ogden (PR; lane N/A) | Confirmation matching and event-field filtering updates | Sibling parity catch-up in 4-commit burst |
| 2026-11-16 | `ff84a6e` (PR #83; Telemetry 1.9.0 one Locks list and one switch per feature; see §3) | `d421009` (PR #81, `2026-11-16`) | Christopher Ogden (PR; lane N/A) | Observed pattern: settings schema replaced 3h 38m after 1.8.0 merge (decision process unverified) | Same-day schema replacement (+3h 38m; +1,344/-868 lines) |
| 2026-11-19 | `2cd92ba` (PR #88; Telemetry 1.9.2 code-name prefix handling; see §3, §4; evidence withheld under the disclosure policy) | `8661468` (PR #42, `2026-10-29`); `7afeb91` (PR #72, `2026-11-05`) | Christopher Ogden (PR; lane N/A) | Booking-code prefix handling update; also edited `signalbricksIntegration/app.groovy` without version bump | Cross-package edit gap |
| 2026-11-19 | `bf06c8f` (PR #89; Integration 1.4.18 release prefix help text; see §3) | `2cd92ba` (PR #88, `2026-11-19`) | Christopher Ogden (PR; lane N/A) | Cross-package source edit omitted version/manifest bump needed for HPM delivery | Same-day release follow-up (+2h 43m) |
| 2026-11-20 | `7332115` (PR #94; Integration 1.4.19 sync reply payload hardening; see §4; evidence withheld under the disclosure policy) | `b9dafc8` (`2026-03-26`) | ChrisOgden (direct) | Sync reply payload hardening | Legacy port hardening |
| 2026-11-22 | `5ea151f` (PR #96; Integration 1.4.20 bookings with same code share one slot; see §2; evidence withheld under the disclosure policy) | `b9dafc8` (`2026-03-26`) | ChrisOgden (direct) | Concurrent bookings sharing one code failed to sync on locks rejecting duplicate codes | Lock-code fix-on-fix chain |
| 2026-11-23 | `93efb11` (PR #99; Integration 1.4.21 timed-out code read no longer counts as no codes; see §2; evidence withheld under the disclosure policy) | `ba69ce7` (PR #25, `2026-10-27`); `7119bb1` (PR #56, `2026-11-04`) | Christopher Ogden (PR; lane N/A) | Early-event cutoff (`ba69ce7`) and timed-out empty-read inference (`7119bb1`) misclassified incomplete code reads | Forward reversal of PR #56 heuristic (+19d) and PR #25 cutoff (+27d) |
| 2026-11-30 | `82e092a` (PR #102; Telemetry 1.9.6 install on hub again; see §1) | `1ce9e93` (PR #100, `2026-11-27`) | Christopher Ogden (PR; lane N/A) | Groovy 2.4 vs 4.0 compiler mismatch (`@Field` referencing another `@Field`; per `82e092a` comments/subject) | CI compiler version gap (+3d) |
| 2026-12-08 | `4799204` (PR #108; Telemetry 1.9.7 retry check for placeholder-named slots; see §4; evidence withheld under the disclosure policy) | `be128a0` (PR #8, `2026-10-26`) | Christopher Ogden (PR; lane N/A) | Retry verification hardening for placeholder-named slots | Retry state verification hardening |

---

## Cluster Analysis

### 1. Chronological Windows & Rapid Merge Bursts

| Window | Commits | `fix` Commits | Key Events & Clusters |
| --- | ---: | ---: | --- |
| **2025-06-09** (Initial drivers) | 4 | 1 | Initial HPM repo; `hpm-manifest.json` replaced by `repository.json` 37m after initial release (`a0aeba8` -> `080ad02`). |
| **2026-03-26 – 2026-08-17** (Pre-CI Integration port) | 11 | 6 | Direct commits to `main` (until PR #2 on `2026-08-17`). No CI or harnesses. Included the app-wide subscription-teardown fix (`908e4a2`), retry cap and delay updates (`a405178`, `7b287c0`, `791c4e2`, `d198cc9`), and the un-indexed Cloudflare manifest (`0fac884`). |
| **2026-10-23 – 2026-10-30** (Telemetry launch & CI rollout) | 30 | 8 | Highest-velocity window: **10 commits on `10-26`**, **7 on `10-27`**, **8 on `10-29`**. CI added mid-burst (`d6ff5a8`, PR #11, `10-26`). Several rapid same-day follow-ups: PR #4 -> #5 (+14m), PR #25 -> #28 (+5h 44m), PR #47 -> #49 (+1h 39m) -> #53 (+9h 14m), PR #50 -> #51 (+49m). |
| **2026-11-04 – 2026-11-06** (Lock-code & parity stabilization) | 14 | 12 | **85.7% fix commits** (8 commits on `11-05`, 4 on `11-06`). Seven consecutive `signalbricksIntegration` lock-code releases (`1.4.9`–`1.4.16`, including two same-hour follow-up patches: PR #60 -> #62 +38m -> #65 +32m), plus Telemetry parity fixes (`1.6.3`–`1.6.6`) and HPM manifest schema enforcement (`0e6b261`). |
| **2026-11-15 – 2026-11-23** (Device control, schema replacement & Integration tail) | 12 | 3 | Same-day Telemetry settings replacement `1.8.0` -> `1.9.0` (`d421009` -> `ff84a6e`, +3h 38m); cross-package edit without version bump (`2cd92ba` -> `bf06c8f`, +2h 43m); Integration `1.4.19`–`1.4.21` including timed-out code-read fix (`93efb11`, PR #99). |
| **2026-11-27 – 2026-12-22** (Groovy 2.4 hub-install fix & Yale rollout) | 5 | 2 | `@Field`-to-`@Field` reference (`1ce9e93`, PR #100) fixed for Groovy 2.4 hub installation in `82e092a` (PR #102, +3d); Yale driver added (`bc09211`, PR #107) with regex auto-stubbing in `groovy-parse-check.groovy`; Telemetry retry verification fix (`4799204`, PR #108). |

### 2. Tooling & CI Rollout Inflection Points

- **Pre-CI (`2025-06-09` – `2026-10-26 12:00`, 22 commits):** Zero automated compile, harness, or manifest checks. Structural bugs (`b9dafc8` subscription teardown, `0fac884` missing `repository.json` entry, `a0aeba8` non-HPM manifest fields) survived weeks or months before discovery.
- **CI introduction (`d6ff5a8`, PR #11, `2026-10-26 12:40`):** Added Groovy 4.0 harness execution, Groovy 4.0 compile check, basic JSON/version manifest check, and `gitleaks`. Immediately caught `cloudflareDnsUpdater` missing from `repository.json`.
- **Beta channel duplication (`61bd0b6`, PR #15, `2026-10-26 17:18`):** Added `signalbricksTelemetry/beta/app.groovy` and required byte-identical copies when no beta is active. Across 50 subsequent commits through `9b7a08c`, `beta/app.groovy` differed from `app.groovy` in 0 commits, doubling Telemetry diff volume (+4,371 / -593 lines) and CI harness runs.
- **Strict HPM manifest validation (`0e6b261`, PR #75, `2026-11-06`):** Closed the schema-validation gap in `.github/scripts/check-manifests.py` after 5 earlier packages shipped non-HPM keys or invalid categories/tags.
- **Groovy 2.4 compile gate (`82e092a`, PR #102, `2026-11-30`):** Added `groovy:2.4-jdk8` to `jobs.groovy-compile` after `1ce9e93` (PR #100) required a hub-install fix, but left `jobs.harness` on `groovy:4.0-jdk17`.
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

Two single-file monoliths (`signalbricksIntegration/app.groovy` at 3,076 lines and `signalbricksTelemetry/app.groovy` at 3,778 lines) account for **34 of 37** traced defect/change rows (the remaining 3 are HPM manifest/index fixes). `signalbricksIntegration` has nearly twice the `fix`-commit ratio of `signalbricksTelemetry` (59.5% vs 31.6% across all subsystem commits).

---

## 1. Platform & Runtime Compatibility Failures

### [High] `@Field`-to-`@Field` reference broke Hubitat Groovy 2.4 installation while CI compiled only on Groovy 4.0

- **Status:** Fixed in `82e092a` (PR #102, `2026-11-30`)
- **Introducing commit:** `1ce9e93` (PR #100, `2026-11-27`) at `1ce9e93:signalbricksTelemetry/app.groovy:244,252` (duplicated in `1ce9e93:signalbricksTelemetry/beta/app.groovy:252`)
- **Evidence:** `1ce9e93` initialized `@Field static final Map<String, Object> DEVICE_STATE_ATTRS` with `lock: REPORT_LOCK_STATES` (`1ce9e93:L252`), referencing `@Field` `REPORT_LOCK_STATES` (`1ce9e93:L244`). At `1ce9e93`, `.github/workflows/ci.yml` compiled and tested only on `groovy:4.0-jdk17` (PR #100's actual GitHub Actions run status and the extent of any production install outage were not available to this audit; see [Unverified](#unverified)). Per the `82e092a` commit subject (*"install on the hub again (1.9.6)"*) and comments added in `82e092a:signalbricksTelemetry/app.groovy:253` and `82e092a:.github/workflows/ci.yml:74-75`, Hubitat's Groovy 2.4 rejects cross-`@Field` references in field initializers. Fixed 3 days later in `82e092a` (`82e092a:signalbricksTelemetry/app.groovy:252-254`, `82e092a:.github/workflows/ci.yml:19,74-80`).
- **Root cause:** Compiler version mismatch between CI (Groovy 4.0 / JDK 17) and Hubitat hubs (Groovy 2.4 / JDK 8).
- **Impact:** If an app uses Groovy 4.0 syntax or semantics rejected by Groovy 2.4, then CI can pass while installing or updating the app on Hubitat hubs fails.
- **Follow-up:** Open a follow-up issue to run `jobs.harness` under `GROOVY_24_IMAGE` (`groovy:2.4-jdk8`) in `.github/workflows/ci.yml` as well as `jobs.groovy-compile`.

### [High] Hub code-save evaluation with null `state`/`atomicState` broke HPM updates to Integration 1.3.5

- **Status:** Fixed in `f9260cd` (PR #28, `2026-10-27`)
- **Introducing commit:** `ba69ce7` (PR #25, `2026-10-27`) at `ba69ce7:signalbricksIntegration/app.groovy:29-30,65,579-581`
- **Evidence:** At `ba69ce7`, `signalbricksIntegration/app.groovy` declares an inline static `preferences { page(name: 'main', ...) }` block (`ba69ce7:L29-30`) that calls `codeRefreshStatus()` (`ba69ce7:L65`), which dereferenced `atomicState.codeRefresh` at `ba69ce7:L581` without a null guard. Per the `f9260cd` commit message, Hubitat evaluates the main page with no state when saving app code, causing HPM updates to fail with `Cannot get property 'codeRefresh' on null object` and roll back. Fixed 5h 44m later in `f9260cd` (`f9260cd:signalbricksIntegration/app.groovy:581`; `main` at `9b7a08c`: `L1044`) and pinned with a null-state render check in `RefreshHarness.groovy`.
- **Root cause:** Missing null-state guard and harness gap (harnesses initialized non-null `state`/`atomicState`, masking hub code-save lifecycle behaviour).
- **Impact:** If a page helper reads `state` or `atomicState` during Hubitat's code-save pass without guarding for null, then HPM package upgrades fail and roll back on hubs.
- **Follow-up:** Open a follow-up issue to run a mandatory null-state page-render test inside a shared harness base for every Hubitat app.

### [Medium] CI harness suite remains Groovy 4.0-only and `groovy-parse-check.groovy` auto-stubs arbitrary `hubitat.*` names

- **Status:** Still present on `main` (`9b7a08c`)
- **Introducing commits:** `d6ff5a8` (PR #11, `2026-10-26`) at `d6ff5a8:.github/workflows/ci.yml:30-52` (on `main` at `9b7a08c`: `ci.yml:32-57`, left on Groovy 4.0 in `82e092a` PR #102); `bc09211` (PR #107, `2026-12-07`) at `bc09211:.github/scripts/groovy-parse-check.groovy:18-25` (same lines on `main` at `9b7a08c`).
- **Evidence:** On `main` (`9b7a08c`), `.github/workflows/ci.yml:32-57` runs all 17 harnesses only on `GROOVY_IMAGE` (`groovy:4.0-jdk17`), leaving Groovy 2.4 / JDK 8 runtime incompatibilities untested. Meanwhile `.github/scripts/groovy-parse-check.groovy:20-24` synthesizes empty classes with varargs constructors for any token matching `(?:com\.)?hubitat(?:\.[a-z]\w*)*\.[A-Z]\w*`, silencing misspelled Hubitat class names or bad constructor arity across both compile jobs.
- **Root cause:** Incomplete CI remediation after the Groovy 2.4 compile failure and over-permissive compile-check stubbing.
- **Impact:** If code relies on JDK 9–17 APIs, Groovy 4 runtime semantics, or a misspelled `hubitat.*` class/constructor, then CI passes and the defect surfaces only on a live hub.
- **Follow-up:** Open a follow-up issue to execute harnesses under `GROOVY_24_IMAGE` and replace regex auto-stubbing in `.github/scripts/groovy-parse-check.groovy` with an explicit Hubitat class allow-list.

### [Low] Sibling Telemetry page-status helpers still omit the null-state guard added to Integration

- **Status:** Still present on `main` (`9b7a08c`)
- **Introducing commits:** `a233a77` (PR #47, `2026-10-29`) at `a233a77:signalbricksTelemetry/app.groovy:644-652` (`connectLinkUntil`) and `a233a77:L889-897` (`registerRetryStatus`); `33be542` (PR #50, `2026-10-29`) at `33be542:signalbricksTelemetry/app.groovy:1335-1344` (`reportStatus`).
- **Evidence:** On `main` (`9b7a08c`), `signalbricksIntegration/app.groovy` guards `state == null || atomicState == null` in page helpers (`main:L163`, `L1044`, `L2838`, `L3004`), whereas `signalbricksTelemetry/app.groovy`'s corresponding helpers read `atomicState` and `state` directly (`main:L1175-1182`, `L1436-1444`, `L1978-1986`). Telemetry uses a dynamic `mainPage()` (`main:L364`), and live hub code-save behaviour for Telemetry was not verified on a hub (see [Unverified](#unverified)).
- **Root cause:** Copy-paste drift across sibling apps.
- **Impact:** If Hubitat or a harness invokes Telemetry page-status helpers when `state` or `atomicState` is null, then rendering fails with a `NullPointerException`.
- **Follow-up:** Open a follow-up issue to add consistent `state == null || atomicState == null` guards to Telemetry's page-status helpers.

---

## 2. Lock-Code Syncing, Read Lifecycle & Retry History

> Per `CONTRIBUTING.md`, all findings in this section are described only by user-visible symptom, release version, SHA, PR, and date; code-level details and line pointers are omitted (`evidence withheld under the disclosure policy`).

### [High] App-wide subscription teardown prevented lock-code confirmation, alongside multi-step retry tuning

- **Status:** Fixed in `908e4a2` (`2026-05-02`, Integration `1.3.1`) and `d198cc9` (`2026-05-05`, Integration `1.3.2`); unused outbound webhook later removed in `46dfa92` (PR #87, `2026-11-18`, Integration `1.4.17`)
- **Introducing commits:** `b9dafc8` (`2026-03-26`, direct by `ChrisOgden`); `a405178` (`2026-03-27`, direct by `ChrisOgden`); `908e4a2` (`2026-05-02`, direct by `ChrisOgden`)
- **Evidence:** Evidence withheld under the disclosure policy. Observed commit history and commit messages record five distinct retry/lifecycle changes:
  1. `a405178` (`2026-03-27`): introduced an outer reconcile retry limit of 10 attempts (absent in `b9dafc8`).
  2. `7b287c0` (`2026-03-27`, +3m): lowered that outer retry limit from 10 to 4 attempts.
  3. `791c4e2` (`2026-03-28`): changed only the outer retry delay from 60s to 180s per code (no commit body stating the cause; see [Unverified](#unverified)).
  4. `908e4a2` (`2026-05-02`, Integration `1.3.1`): per its commit message, fixed app-wide subscription and schedule teardown on dispatcher-only hubs that prevented lock confirmations, introduced a separate 6-attempt per-write retry limit, and raised the outer reconcile retry limit from 4 to 20.
  5. `d198cc9` (`2026-05-05`, Integration `1.3.2`): per its commit message, removed the separate 6-attempt per-write retry limit introduced in `908e4a2` (adding a 600s retry-delay ceiling) so writes continue retrying until confirmed.
- **Root cause:** App-wide subscription/schedule teardown in the initial port and iterative retry-parameter tuning before automated test harnesses existed.
- **Impact:** If app-wide teardown clears lock-confirmation listeners or retry caps stop retrying too early, then guest door codes are not confirmed or written reliably to locks.
- **Follow-up:** Open a follow-up issue to keep lifecycle subscription and retry-termination invariants covered by regression tests in `IntegrationHarness.groovy`.

### [High] Three distinct lock-code read behaviours (unreadable/encrypted lists, early read events, and timed-out reads) disrupted syncing

- **Status:** Fixed in `7119bb1` (PR #56, `2026-11-04`, Integration `1.4.10`), `a5d8895` (PR #58, `2026-11-05`, Integration `1.4.11`), and `93efb11` (PR #99, `2026-11-23`, Integration `1.4.21`)
- **Introducing commits:** `b9dafc8` (`2026-03-26`, direct by `ChrisOgden`); `ba69ce7` (PR #25, `2026-10-27`, Integration `1.3.5`); `7119bb1` (PR #56, `2026-11-04`, Integration `1.4.10`)
- **Evidence:** Evidence withheld under the disclosure policy. Three separate behaviours traced to their distinct introducing commits:
  1. **Missing vs encrypted/unreadable lock-code lists (`b9dafc8` -> PR #56 `7119bb1` and PR #58 `a5d8895`):** In the initial port (`b9dafc8`), a missing lock-code list returned early while an encrypted or unparseable list failed on a separate error path. Integration `1.4.10` (`7119bb1`, PR #56, `2026-11-04`) deferred writes until a read completed, and Integration `1.4.11` (`a5d8895`, PR #58, `2026-11-05`) added encrypted code-list reading and isolated unreadable locks so other locks continue syncing.
  2. **Early code-read events ignored before the minimum read window (`ba69ce7` -> PR #99 `93efb11`):** Integration `1.3.5` (`ba69ce7`, PR #25, `2026-10-27`) introduced an early-event cutoff during one-lock-at-a-time refreshes, which was revised in Integration `1.4.21` (`93efb11`, PR #99, `2026-11-23`).
  3. **Timed-out reads counted as empty code lists (`7119bb1` -> PR #99 `93efb11`):** Integration `1.4.10` (`7119bb1`, PR #56, `2026-11-04`) introduced a heuristic that could treat a timed-out read as having no codes; Integration `1.4.21` (`93efb11`, PR #99, `2026-11-23`) reversed that heuristic and added a one-time recheck on upgrade.
- **Root cause:** Incomplete state modeling of asynchronous lock-code reads, encrypted payloads, early completion events, and timeouts.
- **Impact:** If door-code syncing acts on unreadable, encrypted, or timed-out lock-code reads, then syncing fails across locks or codes are not written reliably until a clean read completes.
- **Follow-up:** Open a follow-up issue to maintain an explicit read-lifecycle state matrix in `RefreshHarness.groovy` and `IntegrationHarness.groovy`.

### [High] Full-lock crash, hyphenated guest-name parse error, and shared-code sync failures

- **Status:** Fixed in `589927a` (PR #2, `2026-08-17`, Integration `1.3.3`) and `5ea151f` (PR #96, `2026-11-22`, Integration `1.4.20`)
- **Introducing commit:** `b9dafc8` (`2026-03-26`, direct by `ChrisOgden`)
- **Evidence:** Evidence withheld under the disclosure policy. Per the `589927a` commit message, Integration `1.3.3` fixed a crash when a lock had no free slots and a parse failure on hyphenated guest names; Integration `1.4.20` (`5ea151f`, PR #96, `2026-11-22`) fixed syncing when concurrent bookings on the same lock share one code.
- **Root cause:** Edge-case blindness in the initial port (full locks, hyphenated guest names, concurrent bookings sharing a code).
- **Impact:** If a lock fills up, a guest name contains hyphens, or two active bookings share a code, then syncing throws an error or fails to write the code to the lock.
- **Follow-up:** Open a follow-up issue to keep full-lock, hyphenated-name, and shared-code boundary fixtures as permanent regression cases in `IntegrationHarness.groovy`.

### [Medium] Six-PR fix-on-fix chain for lock-driver naming, numeric types, hidden codes, write confirmations, and prefix changes

- **Status:** Fixed in `f86dc28` (PR #54, `2026-11-04`, Integration `1.4.9`), `675eae5` (PR #60, `2026-11-05`, Integration `1.4.12`), `264551c` (PR #62, `2026-11-05`, Integration `1.4.13`), `ab79b42` (PR #65, `2026-11-05`, Integration `1.4.14`), `ba948aa` (PR #73, `2026-11-06`, Integration `1.4.16`), and `4715c6e` (PR #76, `2026-11-06`, Telemetry `1.6.6`)
- **Introducing commits:** `b9dafc8` (`2026-03-26`, direct by `ChrisOgden`); `908e4a2` (`2026-05-02`, direct by `ChrisOgden`, introduced the earlier write-confirmation behaviour fixed by PR #60); `be128a0` (PR #8, `2026-10-26`, Telemetry `1.2.0`); `675eae5` (PR #60, `2026-11-05`); `264551c` (PR #62, `2026-11-05`)
- **Evidence:** Evidence withheld under the disclosure policy. Between `2026-11-04` and `2026-11-06`, lock-driver differences produced a rapid sequence of patch releases, including two same-hour follow-ups on `2026-11-05`:
  - `f86dc28` (PR #54, Integration `1.4.9`): added previous-prefix support when an operator changes the code-name prefix (introduced by `b9dafc8`).
  - `675eae5` (PR #60, `19:22`, Integration `1.4.12`): tightened write-confirmation checks (replacing confirmation behaviour introduced in `908e4a2`).
  - `264551c` (PR #62, `20:01`, +38m, Integration `1.4.13`): aligned remaining matching paths with PR #60 and added a warning when drivers drop leading zeros.
  - `ab79b42` (PR #65, `20:33`, +32m, Integration `1.4.14`): stopped repeated code rewrites when drivers report numeric codes (introduced in `b9dafc8`) and updated ambiguous code-name handling (after PR #62).
  - `ba948aa` (PR #73, `11-06`, Integration `1.4.16`): stopped repeated code rewrites on locks whose drivers hide reported codes and stopped retrying ended bookings.
  - `4715c6e` (PR #76, `11-06`, Telemetry `1.6.6`): aligned Telemetry write-confirmation matching (introduced in `be128a0`) with Integration.
- **Root cause:** Real-world lock-driver variability (name-formatting differences, numeric code values, dropped leading zeros, hidden codes) addressed per release rather than through one shared driver-quirk test matrix across both apps.
- **Impact:** If lock-code matching or confirmation logic is patched per incident in one app without checking sibling paths and driver-quirk variants, then codes are rewritten repeatedly or fail to confirm.
- **Follow-up:** Open a follow-up issue to codify one shared lock-driver quirk test matrix exercised by both Integration and Telemetry harnesses.

### [Low] Mixed booking-state lookup path remains on `main` in `signalbricksIntegration`

- **Status:** Still present on `main` (`9b7a08c`)
- **Introducing commit:** `b9dafc8` (`2026-03-26`, direct by `ChrisOgden`), left unchanged in `7332115` (PR #94, `2026-11-20`, Integration `1.4.19`)
- **Evidence:** Evidence withheld under the disclosure policy. The hub info endpoint in `signalbricksIntegration` still mixes two different Hubitat state storage views when reading booking summary data versus the booking list written during sync (live hub runtime behaviour was not verified; see [Unverified](#unverified)).
- **Root cause:** Incomplete migration between Hubitat state APIs from the initial port.
- **Impact:** If Hubitat's cached and atomic state views diverge immediately after a booking sync, then hub info responses can report a next-booking summary that disagrees with the synced bookings.
- **Follow-up:** Open a follow-up issue to align state-storage reads and writes consistently across both SignalBricks apps.

---

## 3. Rapid Merge Bursts, Replacements & Review Follow-Up Clusters

### [Medium] Same-day `1.8.0` -> `1.9.0` Telemetry settings-schema replacement rewrote code and tests 3h 38m after merge

- **Status:** Replaced in `ff84a6e` (PR #83, `2026-11-16`, Telemetry `1.9.0`); 6 Telemetry harnesses still retain a `codeLocks` compatibility shim on `main` (`9b7a08c`)
- **Introducing commit:** `d421009` (PR #81, `2026-11-16 14:43`, Telemetry `1.8.0`, +2,035 / -135 lines across 15 files; `d421009:signalbricksTelemetry/app.groovy:350`)
- **Evidence:** `d421009` shipped `signalbricksTelemetry` `1.8.0` with a `managedLocks` / `fullControlLocks` multi-list settings model and a 269-line `SettingsMigrationHarness.groovy`. Three hours and 38 minutes later (`2026-11-16 18:21`), `ff84a6e` (PR #83, +1,344 / -868 lines across 13 files) replaced that model with a single `locks` list and per-feature toggles (`ff84a6e:signalbricksTelemetry/app.groovy:179` defines the `MIGRATION_MAX_RUNS` retry limit; on `main` at `9b7a08c`: `L187,365-367` and `L671-725`, where `migrateSettings()` converts both earlier layouts straight to the `1.9.0` layout), rewriting 504 lines (+386 / -118) of `SettingsMigrationHarness.groovy` and inserting `codeLocks` compatibility shims into 6 existing harnesses. Why the schema changed the same day is not recorded in git history (see [Unverified](#unverified)).
- **Root cause:** Observed pattern: a large settings-schema and migration PR was merged directly to `main` and replaced 3h 38m later (whether the settings contract had been reviewed or settled prior to #81 is unverified).
- **Impact:** If an intermediate settings schema is published on `main` and replaced hours later, then the app must carry migration code converting both earlier layouts directly to the current layout (which may take several runs to confirm read-back, `main:signalbricksTelemetry/app.groovy:187,671-725`) and test harnesses accumulate compatibility shims.
- **Follow-up:** Open a follow-up issue to retire the legacy `codeLocks` test shim in the 6 Telemetry harnesses and stage major settings-schema changes on the HPM beta channel before stable release.

### [Medium] Immediate post-merge follow-up bursts on Reconnect, Hub Reporting, and initial Telemetry registration

- **Status:** Fixed in `47ad302` (PR #9, `2026-10-26`, Telemetry `1.2.1`), `16381f6` (PR #49, `2026-10-29`, Integration `1.4.5` / Telemetry `1.5.3`), `46116ff` (PR #51, `2026-10-29`, Integration `1.4.7` / Telemetry `1.6.1`), and `2eb13fa` (PR #53, `2026-10-30`, Integration `1.4.8` / Telemetry `1.6.2`)
- **Introducing commits:** `81508bc` (PR #6, `2026-10-25`) at `81508bc:signalbricksTelemetry/app.groovy:199`; `a233a77` (PR #47, `2026-10-29`) at `a233a77:signalbricksIntegration/app.groovy:93` and `a233a77:signalbricksTelemetry/app.groovy:264`; `33be542` (PR #50, `2026-10-29`) at `33be542:signalbricksIntegration/app.groovy:513,641` and `33be542:signalbricksTelemetry/app.groovy:808`.
- **Evidence:** During the `2026-10-26` (10 commits) and `2026-10-29` (8 commits) merge bursts, three features received immediate post-merge follow-ups:
  - `81508bc` (PR #6) called `registerWithPlatform()` unconditionally on `updated()` (`81508bc:L199`), triggering a 403 error on hubs with lock management off (per the `47ad302` commit message) until `47ad302` (PR #9, `10-26`).
  - `a233a77` (PR #47, `19:29`) shipped a two-step Reconnect button (`a233a77:Integration:L93`, `Telemetry:L264`) and local-IP back link; `16381f6` (PR #49, `21:08`, +1h 39m) replaced it with a single `/reconnect` endpoint, added the 24h registration retry tail, and removed the back link (its commit message states `#47 shipped 1.4.4 and 1.5.2 before the review fixes`); `2eb13fa` (PR #53, `10-30 06:22`, +9h 14m) followed up again on reconnect lock-state and window handling.
  - `33be542` (PR #50, `21:40`) called unguarded `sbAnnounceAppInfo()` ahead of `SyncState()` (`33be542:Integration:L513,641`) and sent `sendHubReport('updated')` on first Connect (`33be542:Telemetry:L808`); `46116ff` (PR #51, `22:29`, +49m) moved announcements after scheduling, wrapped them in `try/catch`, and fixed the initial `'installed'` trigger.
- **Root cause:** Observed pattern: rapid same-day post-merge follow-up releases across both apps (PR #49's commit message notes #47 shipped before review fixes; review timing, approval rules, and whether PR #50 shared that cause are not available in git history; see [Unverified](#unverified)).
- **Impact:** If intermediate feature versions are cut on `main` and superseded within hours, then hubs receive short-lived releases and patch churn cascades across both apps and all 17 harnesses.
- **Follow-up:** Open a follow-up issue to use the existing HPM beta channel for multi-PR feature rollouts before promoting stable versions on `main`.

### [Low] HPM manifest schema drift and cross-package edits without version bumps delayed HPM delivery

- **Status:** Missing Cloudflare index entry and basic manifest validation fixed in `d6ff5a8` (PR #11, `2026-10-26`); HPM manifest schema, category, and tag validation fixed in `0e6b261` (PR #75, `2026-11-06`); cross-package edit fixed in `bf06c8f` (PR #89, `2026-11-19`, Integration `1.4.18`); no CI check for un-bumped source edits on `main` (`9b7a08c`)
- **Introducing commits:** `a0aeba8` (`2025-06-09`, direct by `ChrisOgden`); `0fac884` (`2026-05-06`, direct by `ChrisOgden`, omitted `cloudflareDnsUpdater` from `repository.json`); `d6ff5a8` (PR #11, `2026-10-26`, `.github/scripts/check-manifests.py` did not validate HPM schema keys/categories/tags); `2cd92ba` (PR #88, `2026-11-19 14:27`, edited `signalbricksIntegration/app.groovy` and `signalbricksIntegration/README.md` without bumping Integration's version or manifest).
- **Evidence:** `080ad02` (`2025-06-09`) fixed `hpm-manifest.json` -> `repository.json`; `d6ff5a8` (PR #11, `2026-10-26`) added `cloudflareDnsUpdater` to `repository.json` 5.5 months after `0fac884` and introduced basic JSON, version, and index validation in `.github/scripts/check-manifests.py`; `0e6b261` (PR #75, `2026-11-06`) fixed non-HPM manifest keys and invalid categories/tags across all three legacy drivers and `repository.json`, adding HPM manifest schema validation at `0e6b261:.github/scripts/check-manifests.py:31-55,136-160` and category/tag validation at `0e6b261:.github/scripts/check-manifests.py:219-226` (same lines on `main` at `9b7a08c`). Later, `2cd92ba` (PR #88, `2026-11-19`) modified `signalbricksIntegration/app.groovy` in a Telemetry PR without bumping Integration's version, requiring a follow-up release PR `bf06c8f` (PR #89, +2h 43m) to deliver the change via HPM.
- **Root cause:** Missing CI enforcement for HPM manifest schema fields (until PR #75) and for source-change-requires-version-bump (still absent).
- **Impact:** If a package's source file changes without a corresponding version and `packageManifest.json` update, then HPM does not offer the update to hubs until a manual follow-up release PR is merged.
- **Follow-up:** Open a follow-up issue to add a CI check warning or failing when a PR modifies a package's `app.groovy` or `driver.groovy` without bumping its version and `packageManifest.json`.

---

## 4. Fixed Security-Adjacent Defect History

> Per `CONTRIBUTING.md` and `SECURITY.md`, fixed security-adjacent commits are summarized generically without implementation details or pointers into protection code (`evidence withheld under the disclosure policy`). Security findings are tracked privately under `SECURITY.md`.

### [Info] Twelve fixed security-adjacent commits traced to introducing commits and root-cause clusters

- **Evidence (per-entry status; evidence withheld under the disclosure policy):**
  1. `76fb8c2` (PR #5, `2026-10-23`) — event payload filtering fix — introduced by `ffe2b43` (PR #4, `2026-10-23`); fixed 14m post-merge. **Status:** Fixed on `main` in `76fb8c2` (PR #5, `2026-10-23`).
  2. `b93050d` (PR #7, `2026-10-26`, Telemetry `1.1.1`) — booking-code matching fix — introduced by `81508bc` (PR #6, `2026-10-25`). **Status:** Fixed on `main` in `b93050d` (PR #7, `2026-10-26`).
  3. `488516d` (PR #21, `2026-10-27`, embedded Telemetry `1.3.4` fix) — booking-code matching parity across sibling apps — introduced by `b93050d` (PR #7, `2026-10-26`) and `81508bc` (PR #6, `2026-10-25`). **Status:** Fixed on `main` in `488516d` (PR #21, `2026-10-27`).
  4. `fbb3a7a` (PR #39, `2026-10-29`, Integration `1.4.2` / Telemetry `1.4.1`) — exception-handling hardening in logs and responses — introduced by `b9dafc8` (`2026-03-26`), `81508bc` (PR #6, `2026-10-25`), and `be128a0` (PR #8, `2026-10-26`). **Status:** Fixed on `main` in `fbb3a7a` (PR #39, `2026-10-29`).
  5. `2eb13fa` (PR #53, `2026-10-30`, Integration `1.4.8` / Telemetry `1.6.2`) — reconnect lock-state and window follow-up — introduced by `a233a77` (PR #47, `2026-10-29`), `16381f6` (PR #49, `2026-10-29`), and `81508bc` (PR #6, `2026-10-25`). **Status:** Fixed on `main` in `2eb13fa` (PR #53, `2026-10-30`).
  6. `4bcc129` (PR #68, `2026-11-05`, Integration `1.4.15`) — connection token replacement on rejected connection — introduced by `40005e2` (PR #35, `2026-10-27`). **Status:** Fixed on `main` in `4bcc129` (PR #68, `2026-11-05`).
  7. `3807c9d` (PR #69, `2026-11-05`, Telemetry `1.6.3`) — hub-side approval for fingerprint-key replacement — introduced by `34abf8b` (PR #10, `2026-10-26`). **Status:** Fixed on `main` in `3807c9d` (PR #69, `2026-11-05`).
  8. `7afeb91` (PR #72, `2026-11-05`, Telemetry `1.6.4` / `1.6.5`) — booking-code matching fix and lock-selection UI helpers — introduced by `8661468` (PR #42, `2026-10-29`) and `488516d` (PR #21, `2026-10-27`). **Status:** Fixed on `main` in `7afeb91` (PR #72, `2026-11-05`).
  9. `4715c6e` (PR #76, `2026-11-06`, Telemetry `1.6.6`) — code-confirmation matching and event payload filtering update — introduced by `be128a0` (PR #8, `2026-10-26`) and `76fb8c2` (PR #5, `2026-10-23`). **Status:** Fixed on `main` in `4715c6e` (PR #76, `2026-11-06`).
  10. `2cd92ba` (PR #88, `2026-11-19`, Telemetry `1.9.2`) — code-name prefix handling update — extended `8661468` (PR #42, `2026-10-29`) and `7afeb91` (PR #72, `2026-11-05`). **Status:** Fixed on `main` in `2cd92ba` (PR #88, `2026-11-19`).
  11. `7332115` (PR #94, `2026-11-20`, Integration `1.4.19`) — sync reply payload hardening — introduced by `b9dafc8` (`2026-03-26`). **Status:** Fixed on `main` in `7332115` (PR #94, `2026-11-20`).
  12. `4799204` (PR #108, `2026-12-08`, Telemetry `1.9.7`) — retry verification hardening for placeholder-named slots — introduced by `be128a0` (PR #8, `2026-10-26`). **Status:** Fixed on `main` in `4799204` (PR #108, `2026-12-08`).
- **Root cause:** Same recurring structural drivers seen in non-security defects: incremental refinement across sibling apps (5 commits touching booking-code naming/prefix matching across `2026-10-26`–`2026-11-19`), legacy port defaults from `b9dafc8`, and post-merge hardening during high-velocity bursts.
- **Impact:** If shared naming, retry, and error-handling conventions are evolved incrementally across two separate monolithic apps rather than from a unified contract and shared test matrix, then parity gaps recur across releases.
- **Follow-up:** Open a follow-up issue to keep a shared cross-app test fixture matrix covering naming and retry-verification parity across `signalbricksIntegration` and `signalbricksTelemetry`.

---

## Unverified

The following items were **not available to this audit** from the local checkout and git history:

1. **Agent, model, and tooling lane attribution per commit/PR:** Git commit metadata contains only the human author/committer (`ChrisOgden` / `Christopher Ogden` / `GitHub`) and no agent-lane trailers or workflow labels. Whether specific merge bursts corresponded to particular agent/model rollouts could not be verified.
2. **GitHub PR review threads, approval rules, and pre-merge decision context:** PR descriptions, reviewer comments, review completion timestamps, branch-protection / required-approval rules, why PR #81 (`1.8.0`) was replaced by PR #83 (`1.9.0`) 3h 38m later, and whether PR #50 (`33be542`) or other rapid-burst PRs shipped ahead of review completion live on GitHub and were not accessible locally.
3. **GitHub Actions run logs and PR #100's actual check status:** CI run outcomes (including PR #100's actual check result) are stored on GitHub and were not available locally.
4. **Production incident scope and root-cause details absent from commit messages:** The fleet extent of the `1.9.5` hub-install failure (`1ce9e93` -> `82e092a`), the triggering cause of the `2026-03-28` retry-delay increase (`791c4e2`, which has no commit body), and linked issue descriptions (`#1`–`#108` and `signalbricks/platform#*`) were not available to this audit.
5. **Live Hubitat hub runtime behaviour:** No live Hubitat hub was available to verify Telemetry's code-save behaviour for `mainPage()` or the runtime behaviour of mixed state-storage lookups in `signalbricksIntegration`.
6. **Local CI runtime execution where tools are absent:** Manifest validation (`check-manifests.py`) was executed locally, while any CI steps requiring unavailable local services (Docker daemon / Groovy images / `gitleaks`) could not be executed locally.
