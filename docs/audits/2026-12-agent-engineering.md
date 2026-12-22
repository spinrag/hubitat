# Audit: AI-Agent Engineering, Silenced Checks, and Guardrail Erosion

- **Repository:** `spinrag/hubitat`
- **Audit date:** 2026-12-22
- **Audited ref:** `main` at `4799204` (`2026-12-08`, PR #108)
- **Audit window:** Last 90 days (`2026-09-23` to `2026-12-22`), which reaches further back than the last 50 PRs and covers **60 commits/PRs** on `main` (`ffe2b43`, PR #4 on `2026-10-23` through `4799204`, PR #108 on `2026-12-08`) out of 75 total repository commits.
- **Disclosure note:** Per `CONTRIBUTING.md` and `SECURITY.md`, unfixed security findings are omitted from this public report and tracked privately.

## Scope Notes (Parts of the Brief That Do Not Apply)

- **No linter/compiler pragma suppression system or `continue-on-error`:** This repository contains Groovy Hubitat apps/drivers, one Python manifest validator, and one GitHub Actions workflow (`.github/workflows/ci.yml`). There is no C#/TypeScript/ESLint/package-lockfile toolchain (`NoWarn`, linter disable comments, or `continue-on-error` steps are absent).
- **Three legacy drivers barely touched in window:** `cloudflareDnsUpdater`, `dmsMonitor`, and `dnsMadeEasyUpdater` have no test harnesses and were modified only once in the 90-day window (`0e6b261`, PR #75, `2026-11-06`) to update `packageManifest.json` metadata.
- **Local suite timing unavailable:** Neither a running Docker daemon nor a local `groovy` runtime was available in this audit environment, and GitHub Actions run logs were not available locally (see [Unverified](#unverified)). Only directly counted structural setup repetitions are reported; no timing savings are estimated.

---

## Top 5 Highest-Leverage Fixes

1. **Fix the three security findings tracked privately (see `SECURITY.md`).**
2. **Consolidate CI harness execution into one Groovy 2.4 container (skipping identical `beta/`), and compile scripts once per harness** — Eliminates 25 redundant Docker+JVM cold starts per CI run, 9 redundant `beta/app.groovy` harness runs, 32 redundant script compilations per run in `SettingsMigrationHarness.groovy` (65 across stable+beta), and 18 in `ModelsHarness.groovy`, while closing the Groovy 2.4 runtime test gap.
3. **Replace `groovy-parse-check.groovy`'s blanket regex auto-stubbing with an explicit Hubitat class allow-list** — Stops CI from silently passing misspelled `hubitat.*` / `com.hubitat.*` class names, package paths, and constructor signatures.
4. **Extract a shared Hubitat test sandbox per app with consistent `atomicState`, accurate `runIn` overwrite semantics, and dynamic app version reads** — Eliminates 17-way stub drift, removes the `codeLocks` compatibility shim, and eliminates the 146 pure version-bump harness edits observed across 36 of 60 PRs.
5. **Audit `state` vs `atomicState` mixing (including `GET /info` `nextBooking`'s `state.bookings` fallback) and align sibling page-state and lock-code helpers** — Removes inconsistent storage-API mixing and brings the two apps back into parity on hub-save guards and code comparison.

---

## 1. Silenced or Gamed Checks

### [Medium] Blanket regex auto-stubbing in `groovy-parse-check.groovy` silences Hubitat class-name compile errors

- **Classification:** `[Rule-bypassing]`
- **Status:** Still present on `main` (`4799204`)
- **Evidence:** `.github/scripts/groovy-parse-check.groovy:18-25`, introduced in `bc09211` (PR #107, `2026-12-07`), replacing the fail-closed compile check introduced in `d6ff5a8` (PR #11, `2026-10-26`).
- **What is wrong:** When `signalbricksYaleLock/driver.groovy` was added in PR #107, `groovy-parse-check.groovy` was changed to scan raw file text with `/\b((?:com\.)?hubitat(?:\.[a-z]\w*)*\.[A-Z]\w*)/` and dynamically synthesize an empty class with a varargs constructor (`ClassName(Object... a) {}`) for every matched token (including tokens inside comments or string literals). Unlike `signalbricksYaleLock/tests/ModelsHarness.groovy:11-23`, which defines an explicit list of real Hubitat classes, this blanket generator accepts any misspelled class name, nonexistent package path, or invalid constructor arity.
- **Impact:** If an app or driver misspells a `hubitat.*` or `com.hubitat.*` class name or passes wrong constructor arguments, then both the Groovy 4 and Groovy 2.4 compile jobs in CI silently pass and the failure only appears when installed on a hub.
- **Follow-up:** Open a follow-up issue to replace regex auto-stubbing in `.github/scripts/groovy-parse-check.groovy` with an explicit allow-list of real Hubitat classes and constructors.

### [Medium] CI harness suite runs only on Groovy 4 while Hubitat hubs run Groovy 2.4

- **Classification:** `[Carelessness]`
- **Status:** Still present on `main` (`4799204`)
- **Evidence:** `.github/workflows/ci.yml:17-19,37-49,74-80`. `GROOVY_24_IMAGE` (`groovy:2.4-jdk8`) was added to `jobs.groovy-compile` in `82e092a` (PR #102, `2026-11-30`) after `1ce9e93` (PR #100, `2026-11-27`) shipped a `@Field` initializer reference that broke installation of `signalbricksTelemetry` 1.9.5 on hubs. `jobs.harness` (`ci.yml:32-57`) still executes exclusively on `GROOVY_IMAGE` (`groovy:4.0-jdk17`).
- **What is wrong:** Dynamic Groovy resolves method invocations, JDK library methods, and closure semantics at runtime rather than compile time. Compiling under Groovy 2.4 catches syntax/AST incompatibilities, but running all 17 harnesses only on Groovy 4 / JDK 17 leaves Groovy 2.4 / JDK 8 runtime incompatibilities untested.
- **Impact:** If an app or driver relies on a JDK 9–17 API or Groovy 4 runtime behaviour that parses cleanly in Groovy 2.4, then CI passes and the code fails at runtime on Hubitat hubs.
- **Follow-up:** Open a follow-up issue to run the harness suite on `GROOVY_24_IMAGE` (or both Groovy 2.4 and 4.0) in `.github/workflows/ci.yml`.

### [Medium] Divergent `atomicState`, `runIn`, and settings contracts across 17 copy-pasted harness stubs

- **Classification:** `[Carelessness]`
- **Status:** Still present on `main` (`4799204`)
- **Evidence:**
  - `atomicState` stub drift:
    - Plain in-memory `Map atomicState = [:]` in `signalbricksIntegration/tests/IntegrationHarness.groovy:10` (`488516d`, PR #21, `2026-10-27`), `ConnectHarness.groovy:21` (`40005e2`, PR #35, `2026-10-27`), and `ReconnectHarness.groovy:24` (`a233a77`, PR #47, `2026-10-29`).
    - JSON round-trip `JsonStateMap` introduced in `signalbricksIntegration/tests/RefreshHarness.groovy:13-20` (`ba69ce7`, PR #25, `2026-10-27`) and copied into `BookingsHarness.groovy:15-22` (`aa7e203`, PR #30, `2026-10-27`), `LogsHarness.groovy:14-21` (`d55443f`, PR #37, `2026-10-28`), and `AppInfoHarness.groovy:14-21` (`33be542`, PR #50, `2026-10-29`).
    - Plain in-memory alias `Map getAtomicState() { state }` introduced in `signalbricksTelemetry/tests/LockManagementHarness.groovy:10` (`4f7f8b4`, PR #14, `2026-10-26`) and copied into all remaining Telemetry harnesses (`RelocateHarness.groovy:14` `54affad` PR #32 `2026-10-27`; `FullControlHarness.groovy:16` `8661468` PR #42 `2026-10-29`; `ConnectHarness.groovy:17` `750b9e8` PR #45 `2026-10-29`; `ReconnectHarness.groovy:19` `a233a77` PR #47 `2026-10-29`; `HubReportHarness.groovy:22` `33be542` PR #50 `2026-10-29`; `CodeInUseHarness.groovy:11` `0aa607b` PR #78 `2026-11-15`; `DeviceControlHarness.groovy:13` and `SettingsMigrationHarness.groovy:12` `d421009` PR #81 `2026-11-16`).
  - `runIn` overwrite drift:
    - `if (opts?.overwrite != false)` introduced in `signalbricksTelemetry/tests/LockManagementHarness.groovy:48` (`be128a0`, PR #8, `2026-10-26`) and copied into `RelocateHarness.groovy:60`, `FullControlHarness.groovy:62`, `ReconnectHarness.groovy:65`, `HubReportHarness.groovy:65`, `CodeInUseHarness.groovy:49`, and `DeviceControlHarness.groovy:48`.
    - `if (opts?.overwrite)` (inverted default) introduced in `signalbricksIntegration/tests/RefreshHarness.groovy:50` (`ba69ce7`, PR #25, `2026-10-27`) and copied into `ConnectHarness.groovy:61` (`40005e2`, PR #35, `2026-10-27`), `ReconnectHarness.groovy:58` (`a233a77`, PR #47, `2026-10-29`), and `AppInfoHarness.groovy:55` (`33be542`, PR #50, `2026-10-29`).
    - `overwrite` ignored completely in `signalbricksIntegration/tests/IntegrationHarness.groovy:36` (`488516d`, PR #21, `2026-10-27`), `BookingsHarness.groovy:58` (`aa7e203`, PR #30, `2026-10-27`), `LogsHarness.groovy:45` (`d55443f`, PR #37, `2026-10-28`), `signalbricksTelemetry/tests/SettingsMigrationHarness.groovy:49` (`d421009`, PR #81, `2026-11-16`), and `signalbricksYaleLock/tests/ModelsHarness.groovy:72` (`bc09211`, PR #107, `2026-12-07`), and stubbed as a no-op in `signalbricksTelemetry/tests/ConnectHarness.groovy:51` (`750b9e8`, PR #45, `2026-10-29`).
  - Pre-1.9.0 settings shim: 6 Telemetry harnesses (`CodeInUseHarness.groovy:9,18-23`, `FullControlHarness.groovy:15,24-29`, `HubReportHarness.groovy:20,25-34`, `LockManagementHarness.groovy:8,17-22`, `ReconnectHarness.groovy:17,26-31`, `RelocateHarness.groovy:13,22-27`) pre-populate `state = [settingsMigration: [done: true]]` and intercept `app.codeLocks = ...` into `getLocks()` (introduced in `ff84a6e`, PR #83, `2026-11-16`) instead of migrating test setup to the 1.9.0 settings contract.
- **Impact:** If code mutates nested `atomicState` collections in place, depends on Hubitat's default `runIn` overwrite semantics, or breaks against the 1.9.0 settings shape, then harnesses with inconsistent stubs risk passing even if live hub behaviour differs (see [Unverified](#unverified)).
- **Follow-up:** Open a follow-up issue to extract one shared sandbox base class per app with consistent `atomicState`/`runIn` semantics and remove the `codeLocks` compatibility shim.

### [Low] Silent driver-version skip in `check-manifests.py` and broad silent `catch (Exception)` blocks in production apps

- **Classification:** `[Carelessness]`
- **Status:** Still present on `main` (`4799204`)
- **Evidence:**
  - `.github/scripts/check-manifests.py:178-188` (introduced in `d6ff5a8`, PR #11, `2026-10-26`; extended in `0e6b261`, PR #75, `2026-11-06`): when `source_version(src)` returns `None`, `apps` fail CI, but `drivers` execute `continue` — silently skipping both version verification and any downstream `betaLocation` checks. The three legacy drivers (`cloudflareDnsUpdater/driver.groovy`, `dmsMonitor/driver.groovy`, `dnsMadeEasyUpdater/driver.groovy`) currently pass with no version check.
  - `signalbricksTelemetry/app.groovy` contains 49 `catch (Exception e)` blocks, 14 of which silently return `null` or `false` with no logging (`L989`, `L1382`, `L1454`, `L1610`, `L1646`, `L1665`, `L1683`, `L2057`, `L2362`, `L2370`, `L3581`, `L3589`, `L3683`, `L3704`); `signalbricksIntegration/app.groovy` has 24 `catch` blocks including silent `return null` / `return fallback` catches (`L284`, `L2082`, `L2093`, `L2657`, `L3041`).
- **Impact:** If a driver's version declaration is accidentally broken or removed, or a Groovy runtime bug (such as `MissingMethodException` or `NullPointerException`) is introduced inside a bare `catch (Exception) { return null }` helper, then CI or runtime silently ignores the defect.
- **Follow-up:** Open a follow-up issue to enforce explicit version checks (or an explicit legacy opt-out list) for drivers in `.github/scripts/check-manifests.py` and narrow silent `catch (Exception)` blocks in both apps.

### [Low] `ModelsHarness.groovy` leaves 13 of 31 public Yale driver methods unexercised and stubs `SupervisionGet` to `null`

- **Classification:** `[Carelessness]`
- **Status:** Still present on `main` (`4799204`)
- **Evidence:** `signalbricksYaleLock/tests/ModelsHarness.groovy:21,89-98,104-271` vs `signalbricksYaleLock/driver.groovy` (1,848 lines, 31 unique public `def`/`void` method names), introduced in `bc09211` (PR #107, `2026-12-07`). `SupervisionGet.encapsulatedCommand(Map m)` is stubbed to `{ null }` at `ModelsHarness.groovy:21`. Accounting for both direct calls (12 methods) and scheduled jobs fired via `advance(...)` at `ModelsHarness.groovy:89-98` (6 methods: `configLater`, `ecoCheck`, `getCodes`, `readSlotNow`, `codeReadTimeout`, and `verifyPending` scheduled at `driver.groovy:1179` and fired at `ModelsHarness.groovy:223,240`), **13 of 31** unique public methods remain unexercised: `uninstalled`, `ping`, `logsOff`, `maxCodesLater`, `recheckConfig`, `tamperClear`, `sendPendingChange`, `checkSlotLater`, `resumeRead`, `setCodeLength`, `expirePending`, `lock`, and `unlock`.
- **Impact:** If Z-Wave Supervision unwrapping, quiet-gap write queueing (`sendPendingChange`), pending-change expiry (`expirePending`), paused-read resumption (`resumeRead`), or `lock`/`unlock`/`setCodeLength`/`tamperClear`/`recheckConfig` regresses in `signalbricksYaleLock/driver.groovy`, then `ModelsHarness.groovy` still passes.
- **Follow-up:** Open a follow-up issue to add harness tests for Supervision unwrapping and the unexercised command, queueing, expiry, and read-resume paths in `signalbricksYaleLock/tests/`.

### [Info] Dead `.gitleaksignore` entry referencing a commit SHA absent from repository history

- **Classification:** `[Carelessness]`
- **Status:** Still present on `main` (`4799204`)
- **Evidence:** `.gitleaksignore:4`, added in `d6ff5a8` (PR #11, `2026-10-26`), suppresses fingerprint `0c80a7d85847a0ca1d57c0041556dfb62f826f79:signalbricksTelemetry/app.groovy:generic-api-key:29`. Commit `0c80a7d85847a0ca1d57c0041556dfb62f826f79` does not exist in `main`'s git object database (`git cat-file -t` fails), and `OAUTH_CLIENT_SECRET` appears nowhere in git history outside `.gitleaksignore` (likely left over from a pre-squash feature branch).
- **Impact:** If a maintainer audits secret-scanner exceptions, then a stale pre-squash fingerprint adds dead suppression configuration.
- **Follow-up:** Open a follow-up issue to verify with `gitleaks git --redact .` and remove the dead line from `.gitleaksignore`.

---

## 2. Copy-Paste Drift & Churn

### [Medium] Sibling page-state and lock-code helpers diverged across `signalbricksIntegration` and `signalbricksTelemetry`

- **Classification:** `[Carelessness]`
- **Status:** Still present on `main` (`4799204`)
- **Evidence:** Both apps independently implement page-status rendering and lock-code comparison (`signalbricksIntegration/app.groovy:163,2439-2441,2496-2499,2836,2985` vs `signalbricksTelemetry/app.groovy:1175-1182,1436-1444,1978-1986,3214-3220`), updated across `f9260cd` (PR #28, `2026-10-27`), `264551c` (PR #62, `2026-11-05`), and `ba948aa` (PR #73, `2026-11-06`). Concrete drifts still on `main`:
  1. **Hub-save null-state guard (`f9260cd`, PR #28, `2026-10-27`):** `signalbricksIntegration/app.groovy:163,2836,2985` guards against `state == null || atomicState == null` during hub code saves; `signalbricksTelemetry/app.groovy:1175-1182,1436-1444,1978-1986` (`connectLinkUntil`, `registerRetryStatus`, `reportStatus`) do not.
  2. **Lock-code comparison:** `signalbricksIntegration/app.groovy:2439-2441,2496-2499` (`264551c` PR #62 & `ba948aa` PR #73) trims spaces and handles dropped leading zeros whether reported as a JSON number or string (including all-zero codes); `signalbricksTelemetry/app.groovy:3214-3220` (`sameCode`) only strips leading zeros when `actual instanceof Number` and does not trim whitespace.

  Further security-relevant parity gaps are tracked privately.
- **Impact:** If a compatibility fix lands in one SignalBricks app, then the sibling app continues to exhibit the unfixed failure mode or divergence.
- **Follow-up:** Open a follow-up issue to bring `signalbricksTelemetry/app.groovy` and `signalbricksIntegration/app.groovy` into parity on hub-save null-state guards and lock-code comparison.

### [Medium] Unused `signalbricksTelemetry/beta/app.groovy` duplicates 3,778 lines on every commit and doubles Telemetry CI work

- **Classification:** `[Over-engineering]`
- **Status:** Still present on `main` (`4799204`)
- **Evidence:** `signalbricksTelemetry/beta/app.groovy` was introduced in `61bd0b6` (PR #15, `2026-10-26`) alongside `.github/workflows/ci.yml:39-48` and `.github/scripts/check-manifests.py:187-206`. Across all **50 commits** on `main` from `61bd0b6` through `4799204` (`2026-12-08`), `beta/app.groovy` differed from `app.groovy` in **0 commits**. Every Telemetry release duplicates 100% of its `app.groovy` diff into `beta/app.groovy` (3,778 lines on `main`), and CI runs all 9 Telemetry harnesses and both Groovy compilers against the byte-identical copy.
- **Impact:** If any Telemetry PR is opened, then PR diffs carry a full duplicate copy of `app.groovy` and CI executes 9 redundant harness runs and 2 redundant compile checks.
- **Follow-up:** Open a follow-up issue to skip `beta/` harness and compile runs in `.github/workflows/ci.yml` whenever `cmp -s` confirms `beta/app.groovy` is identical to `app.groovy` (or retire the unused beta channel copy).

### [Low] Inconsistent `state`/`atomicState` mixing in both apps, including `GET /info` `nextBooking` reading `state.bookings`

- **Classification:** `[Carelessness]`
- **Status:** Still present on `main` (`4799204`)
- **Evidence:**
  - `signalbricksIntegration/app.groovy:493,517,1708,1854,2176-2181`: `apiGetInfo()` calls `helperFindNextBooking(null)` (`L1708`, left unchanged in `7332115`, PR #94, `2026-11-20`), which falls back to `state.bookings` (`L2180`), while `apiSync`, `apiSyncPatch`, and `apiSyncBooking` write `atomicState.bookings` (`L1854,1874,1938`).
  - Both apps mix `state` and `atomicState` extensively within the same app (`signalbricksIntegration/app.groovy`: 147 `atomicState` references alongside `state.*` keys; `signalbricksTelemetry/app.groovy`: 51 `atomicState` references introduced in `4f7f8b4` PR #14 `2026-10-26`, `a233a77` PR #47 `2026-10-29`, `d421009` PR #81 `2026-11-16`, and `ff84a6e` PR #83 `2026-11-16` alongside `state.*` keys). Hubitat documents `state` and `atomicState` as views of the same stored data with different caching/flush semantics; live hub runtime behaviour was not verified (see [Unverified](#unverified)).
- **Impact:** If an execution mixes `state` reads or end-of-run `state` flushes with `atomicState` writes, then reads such as `helperFindNextBooking(null)` or concurrent updates risk observing stale values or conflicting with cached `state` flushes.
- **Follow-up:** Open a follow-up issue to pass `atomicState.bookings` explicitly in `apiGetInfo()` and audit `state` vs `atomicState` consistency across both apps.

### [Low] Hardcoded app version literals in 12 of 17 harnesses drove 146 version-only file edits across 36 of 60 PRs

- **Classification:** `[Carelessness]`
- **Status:** Still present on `main` (`4799204`)
- **Evidence:** Across the 60 commits in the 90-day window, **36 commits (60%)** modified **146 harness files** solely to bump hardcoded version strings (e.g., `bf06c8f`, PR #89, `2026-11-19`, changed 32 lines across 5 Integration harnesses for a 1-line version bump; `4799204`, PR #108, `2026-12-08`, touched 6 Telemetry harnesses purely for `'1.9.6'` -> `'1.9.7'`). By contrast, `signalbricksIntegration/tests/IntegrationHarness.groovy:85` already reads `app.sbAppVersion` dynamically and `.github/scripts/check-manifests.py:178-186` already enforces source-to-manifest version parity.
- **Impact:** If a PR bumps either app's version, then it incurs boilerplate edits across 5–6 unrelated test harnesses, inflating PR diffs and conflict surface without adding test signal.
- **Follow-up:** Open a follow-up issue to replace hardcoded version literals in the 12 harnesses with dynamic reads of the app's version constant.

### [Low] High-churn fix-on-fix chains and same-day schema reversals across lock-code and migration features

- **Classification:** `[Over-engineering]`
- **Status:** Historical churn (resulting multi-layer logic remains on `main`)
- **Evidence:**
  - **Integration lock-code reconciliation chain:** 9 consecutive bug-fix releases in 19 days (`f86dc28` PR #54 `1.4.9`, `7119bb1` PR #56 `1.4.10`, `a5d8895` PR #58 `1.4.11`, `675eae5` PR #60 `1.4.12`, `264551c` PR #62 `1.4.13`, `ab79b42` PR #65 `1.4.14`, `ba948aa` PR #73 `1.4.16`, `5ea151f` PR #96 `1.4.20`, `93efb11` PR #99 `1.4.21` between `2026-11-04` and `2026-11-23`), with PR #99 (`93efb11`) reversing 8 checks added in PR #56 (`7119bb1`).
  - **Same-day settings-migration reversal:** `d421009` (PR #81, `1.8.0`, `2026-11-16`, +2,035 lines) introduced `managedLocks`/`fullControlLocks` and a 269-line `SettingsMigrationHarness.groovy`; later the same day, `ff84a6e` (PR #83, `1.9.0`, `2026-11-16`, +1,344 / -868 lines) replaced that schema with a single `locks` list, changing 84 harness checks and rewriting 504 lines of `SettingsMigrationHarness.groovy`.
  - **Same-day review follow-up churn:** Reconnect (`a233a77` PR #47 `2026-10-29` -> `16381f6` PR #49 `2026-10-29` -> `2eb13fa` PR #53 `2026-10-30`) and hub reporting (`33be542` PR #50 `2026-10-29` -> `46116ff` PR #51 `2026-10-29`) required immediate multi-file follow-up releases across both apps.
  - **Telemetry booking-name / confirmation chain:** 6 incremental releases (`81508bc` PR #6, `b93050d` PR #7, `7afeb91` PR #72, `4715c6e` PR #76, `2cd92ba` PR #88, `4799204` PR #108 from `2026-10-25` to `2026-12-08`).
- **Impact:** If complex state transitions or settings schemas are implemented incrementally before settling the invariant matrix, then repeated patch-on-patch releases accumulate complex branches and discard freshly written tests.
- **Follow-up:** Open a follow-up issue to establish a brief pre-implementation state-transition checklist for lock-code and settings-migration changes.

---

## 3. Repeated Expensive Setup in Tests and CI

> **Timing note:** Local execution and wall-clock timings could not be measured in this environment (Docker daemon not running, no local `groovy` binary, no GitHub Actions logs available). Structural repetition counts below are verified directly from code; no wall-clock savings are estimated.

### [Medium] CI `harness` job launches 26 sequential `docker run` containers (one container + JVM cold start per harness per file)

- **Classification:** `[Carelessness]`
- **Status:** Still present on `main` (`4799204`)
- **Evidence:** `.github/workflows/ci.yml:32-57` (introduced in `d6ff5a8`, PR #11, `2026-10-26`; expanded for `beta/` in `61bd0b6`, PR #15, `2026-10-26`). Across 17 harnesses (7 Integration, 9 Telemetry × 2 copies, 1 Yale Lock), the nested `for` loop executes `docker run --rm --network none ... "$GROOVY_IMAGE" groovy ...` **26 times sequentially**. Each iteration pays full Docker container startup, JVM startup, and Groovy compiler bootstrap, and 9 of the 26 invocations test byte-identical `signalbricksTelemetry/beta/app.groovy`.
- **Impact:** If CI runs on a PR or push to `main`, then harness runtime grows linearly with 26 separate container+JVM cold starts instead of reusing one container and skipping identical `beta/` copies.
- **Follow-up:** Open a follow-up issue to run all harnesses inside a single `docker run` session (skipping identical `beta/` copies) in `.github/workflows/ci.yml`.

### [Medium] `SettingsMigrationHarness.groovy` and `ModelsHarness.groovy` re-parse and re-compile full Groovy sources on every test case

- **Classification:** `[Carelessness]`
- **Status:** Still present on `main` (`4799204`)
- **Evidence:**
  - `signalbricksTelemetry/tests/SettingsMigrationHarness.groovy:120-121,142-155,170-525` (introduced in `d421009` PR #81, rewritten in `ff84a6e` PR #83, `2026-11-16`): `newHub()` calls `shell.parse(source)` on every call. Across direct calls (`hub17()` 9×, `hub18()` 15×, direct `shell.parse` 1×) and loop calls (`L387` 2×, `L403` 2×, `L419` 4×), a single run performs **33 full Groovy compilations** of the 3,778-line `signalbricksTelemetry/app.groovy` — and **66 compilations per CI run** including `beta/app.groovy`.
  - `signalbricksYaleLock/tests/ModelsHarness.groovy:109-115,127-266` (introduced in `bc09211`, PR #107, `2026-12-07`): `load(...)` allocates a fresh `GroovyShell` and calls `shell.parse(source)` on every call — **19 full Groovy compilations** (11 direct + 4 in `models.each` + 4 in the `deviceType` loop) of the 1,848-line `signalbricksYaleLock/driver.groovy` in a single run.
- **Impact:** If either harness executes locally or in CI, then it repeats full Groovy AST parsing and bytecode generation 19–33 times per run (66 times in CI for `SettingsMigrationHarness.groovy`) instead of compiling the `Script` class once (`parseClass`) and instantiating it per test case.
- **Follow-up:** Open a follow-up issue to compile the target `Script` class once per harness run and instantiate fresh instances per test case in `SettingsMigrationHarness.groovy` and `ModelsHarness.groovy`.

---

## 4. Security & Guardrail Erosion

> **Disclosure note:** Per `CONTRIBUTING.md` and `SECURITY.md`, unfixed security findings from this audit are omitted from this public report and tracked privately.

### [Info] Security findings tracked privately

Three unfixed security findings (one High, two Medium) from this audit are tracked privately under `SECURITY.md`.

### [Low] Cross-package edit without version bump in PR #88 (`2cd92ba`) caused a follow-up release PR

- **Classification:** `[Carelessness]`
- **Status:** Fixed in `bf06c8f` (PR #89, `2026-11-19`)
- **Evidence:** `2cd92ba` (PR #88, `2026-11-19`) modified `signalbricksIntegration/app.groovy:44,56,61-62` and `signalbricksIntegration/README.md:40-41` in a `signalbricksTelemetry`-scoped commit without bumping `signalbricksIntegration`'s version or `packageManifest.json`. At `2cd92ba`, `CONTRIBUTING.md:23` required a manifest update only when an app's version changed (not a version bump for every source edit); whether the cross-package edit was within the linked issue's scope was not available to this audit (see [Unverified](#unverified)). A separate follow-up PR (`bf06c8f`, PR #89, `2026-11-19`) was merged three hours later to ship those changes via HPM as `1.4.18`.
- **Impact:** If a PR modifies a second package's source without bumping its version and manifest, then HPM does not deliver the update to hubs until a follow-up release PR is cut.
- **Follow-up:** Open a follow-up issue to add a CI check or PR reminder when a PR modifies a package's `app.groovy` or `driver.groovy` without updating its version.

---

## Unverified

The following items were **not available to this audit** from the local checkout and git history:

1. **Suite and CI wall-clock timings:** Neither a running Docker daemon nor a local `groovy` binary was available in this environment, and GitHub Actions run logs/timings were not accessible locally. As a result, actual runtime duration of the 26 CI harness runs, the 33/66 script compilations in `SettingsMigrationHarness.groovy`, and the 19 script compilations in `ModelsHarness.groovy` could not be measured.
2. **GitHub PR review threads, approvals, and review-gate bypasses:** PR bodies, review comments, reviewer approvals, and branch-protection / required-status-check settings live on GitHub and were not available to this audit.
3. **Linked GitHub issue bodies and PR scoping:** Scope checks (including whether PR #88's edits to `signalbricksIntegration` were requested in its PR body or linked issue) could not be verified against GitHub issue or PR descriptions.
4. **Live Hubitat hub runtime behaviour for `state`/`atomicState` and `runIn`:** No live Hubitat hub was available to verify how mixed `state`/`atomicState` access behaves at runtime (including `GET /info` `nextBooking`'s `state.bookings` fallback) or whether any harness stub discrepancy (`atomicState` serialization, `runIn` `overwrite` default) currently causes divergent hub behaviour.
5. **Live `gitleaks` scan against current history:** `gitleaks` is not installed locally, so whether `.gitleaksignore:4` can be removed cleanly without triggering any other rule was not verified by running `gitleaks`.
6. **Groovy 2.4 runtime compatibility of all 17 harnesses:** Because neither `GROOVY_IMAGE` nor `GROOVY_24_IMAGE` could be executed locally, whether any existing harness or app path currently fails under Groovy 2.4 / JDK 8 at runtime was not tested.
