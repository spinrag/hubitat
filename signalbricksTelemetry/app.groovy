/**
 * SignalBricks Telemetry
 *
 * Telemetry sender for SignalBricks. Forwards lock, contact, temperature,
 * humidity and battery events (and the state of devices selected for control)
 * to the SignalBricks ingestion API. Telemetry itself sends no device commands
 * and never reads or sends lock codes (PINs): the `lockCodes` attribute is
 * deliberately not subscribed to.
 *
 * "Include door codes (hashed by SignalBricks)" (off by default,
 * signalbricks/platform#388): the hub half of a two-key opt-in. When on, the
 * code used for a `lock` event (the `code` in its data) is sent over the same
 * authenticated ingestion channel; every other secret is still stripped.
 * SignalBricks keeps it only if the organization's admin-only "Hash door
 * codes from Hubitat telemetry" policy is also on, and then only as a keyed
 * hash; otherwise it redacts it. Codes are still never logged.
 *
 * Optional "Manage door codes" (lock code management, off by default,
 * signalbricks/platform#472): when enabled, the selected locks get access-token gated endpoints
 * that let SignalBricks list slots (never codes), set and delete codes and
 * reveal one code at a time. The hub enforces which slots may be touched:
 * admin/managed ranges and adopted slots come from SignalBricks (/lockConfig),
 * but only up to a ceiling set in this app's UI; adopted slots above it need
 * the operator's approval in the UI. Slots with booking-code names are always
 * refused, in any letter case, and created names must carry SBA:/SBM: and
 * never look like a booking code.
 * So neither the platform nor anyone holding its token can reach booking
 * codes. Codes are never logged or put in events.
 *
 * Fingerprints (signalbricks/platform#532): SignalBricks may push a per-org
 * fingerprint key in /lockConfig; /locks/:id/fingerprints then returns a
 * truncated HMAC-SHA256 of each allowed slot's code (never the code), so
 * SignalBricks can see which slots share a code across locks and hubs. The key
 * is write-only: never returned, never logged, cleared on disable/disconnect.
 * /fingerprints (#17) returns the same for several locks in one call.
 * Once a key is held, a different one waits for the operator's approval in
 * the app UI (#19).
 *
 * Code in use (#77): POST /locks/:id/codeInUse answers only whether the lock
 * holds a code with the given fingerprint.
 *
 * Each set/delete is verified on the hub (signalbricks/platform#520): the app
 * keeps one pending change per lock and slot, re-reads the slot from
 * lockCodes, re-sends the command up to 3 times and reports the outcome as a
 * `lock_code_result` event (never the code). A pending set keeps its code in
 * app state only, until it is confirmed, superseded, cleared or 24h old.
 *
 * Relocate (#31): /locks/:id/codes/:slot/relocate renames a code or moves it
 * to another slot entirely on the hub. The code is read from the lock's own
 * lockCodes and never appears in the request, response, logs or events. A move
 * writes the new slot first and deletes the old one only once a re-read shows
 * the new slot holding the same code, so the code is never in neither slot.
 *
 * Registered slots and full lock control (signalbricks/platform#684): a lock
 * in /lockConfig may list `registered` slots, each a slot plus the exact name
 * SignalBricks expects there (and, during a rename, a `pendingName`). Unlike
 * adopted slots, the hub only lets SignalBricks touch a registered slot while
 * the lock shows one of those names, so custom names without SBA:/SBM: stay
 * safe. `fullControl` on a lock lets new codes go into empty registered slots
 * outside the admin/managed ranges (never above the ceiling), and lets
 * SignalBricks reach registered codes above the ceiling only on locks the hub
 * operator also allowed here. A stricter booking rule guards these paths:
 * names with "orb" + digit in any case, an upper-case "ORB" starting a word,
 * or a G:/GT: prefix, and unnamed slots, are never registered or touched.
 * Without these fields everything works exactly as before.
 *
 * Devices (#80, #82): every device is picked once, under Devices, and every
 * selected lock is managed. Full control above the ceiling is one switch
 * (`fullControlEnabled`); SignalBricks still turns it on per lock. Earlier
 * lists (`managedLocks`, `fullControlLocks`, and `codeLocks` before 1.8.0) are
 * folded in once by migrateSettings; code-only devices (keypads) stay in
 * `codeLocks`.
 *
 * What SignalBricks may do (#82): manage door codes, lock and unlock, and
 * control the selected devices, each off by default and independent of the
 * others: POST /locks/:id/lock|unlock|refresh and GET /locks/:id/state on the
 * selected locks, and GET /devices and POST /devices/:id/command on devices
 * selected for control, with a fixed command list per capability. Each takes
 * effect on Done, which replaces the access token first; the token is
 * registered while any of them is on. Every command is logged (device and
 * command only) and reported as a `device_command` event.
 *
 * Updates (#13): a daily check-in at a random per-hub time re-registers when
 * the version changed, since an HPM update doesn't run updated().
 *
 * Local endpoint (#91): registration also sends the app's local endpoint
 * (`getFullLocalApiServerUrl()`), which SignalBricks may call through a site
 * connection, with Hubitat cloud as the fallback. The daily check-in, and a
 * check shortly after the hub restarts, re-register when it changed.
 *
 * Hub report (signalbricks/platform#692): booking apps on the hub announce
 * their version and slot settings with a hub-local `signalbricksAppInfo`
 * location event; the app keeps the latest per app. At the daily check-in,
 * and on install, Done and Connect, it posts a report to the ingestion
 * service's /report: its version and ceiling, those app infos, the hub's
 * firmware, uptime and time zone, and per lock its battery, lock state,
 * maxCodes, code length, driver and the NUMBER of occupied code slots. Never
 * a code, code name, token or guest name. Since 1.9.5 it also carries the
 * current state of each device the app sends events for (allow-listed
 * attributes only, no names), so SignalBricks can repair a lost event
 * (signalbricks/platform#1533). Contract: the platform's
 * docs/hub-reporting.md.
 *
 * Device activity (1.10.0): every hour, at a per-hub minute, it posts each
 * subscribed device's last activity on the hub (any message the hub received
 * from it) to /activity: device ids, epoch ms and whether the app checks the
 * device when it is quiet. No names, attributes or codes. SignalBricks uses it
 * to tell when a device stops responding. Before each post, selected locks
 * with a ping or refresh command that have been quiet for 4 hours are checked
 * (ping, else refresh), one every 20 seconds and at most once per 4 hours per
 * lock, so an unused but healthy lock still shows activity.
 *
 * Setup uses Hubitat's documented OAuth "stateredirect" pattern with
 * SignalBricks as the OAuth provider: "Connect to SignalBricks" opens the
 * SignalBricks portal, the user picks the organization/property/hub, and
 * Hubitat cloud forwards the authorization code to this app's /oauthCallback
 * mapping, which exchanges it for an ingestion token. The app is a public
 * OAuth client and uses PKCE (S256); there is no client secret.
 *
 * Reconnect (#46) opens the app's own /reconnect, which starts a 10-minute
 * window and forwards to the sign-in, so it is available while lock code
 * management is on: the callback, or the window's expiry, replaces the access
 * token the link carried and registers the new one. Only the token changes.
 * Opening /reconnect again while the window is open keeps that window: it
 * never runs longer than 10 minutes from the first click.
 *
 * While the app holds lock code management state (slot rules, fingerprint
 * key, approvals or full control), the sign-in link says so
 * (`lock_state=1`, signalbricks/platform#699), and SignalBricks only lets it
 * reconnect to the organization and hub it manages locks for. Turning door
 * code management off wipes that state on the hub, whether or not
 * SignalBricks can be reached, so the hub can always be moved after that.
 *
 * Runs alongside the SignalBricks Integration (lock-code) app; the two are
 * independent.
 *
 * Copyright (c) 2026 Spinrag, LLC. MIT License.
 */

import groovy.json.JsonOutput
import groovy.transform.Field
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

@Field static final String APP_NAME = 'SignalBricks Telemetry'
@Field static final String APP_VERSION = '1.10.0'
@Field static final String SB_PORTAL_URL = 'https://app.signalbricks.co'
// Public OAuth client (this source is public): no client secret. Each connect
// is protected by PKCE (S256) plus a signed-in SignalBricks admin's consent.
@Field static final String OAUTH_CLIENT_ID = 'signalbricks-hubitat-telemetry'
@Field static final String HUBITAT_STATE_REDIRECT = 'https://cloud.hubitat.com/oauth/stateredirect'
@Field static final String DOCS_URL = 'https://github.com/spinrag/hubitat/blob/main/signalbricksTelemetry/README.md'
// Door-code (PIN) keys, matched exactly on the whole key, case-insensitively
// (never substrings: errorCode, statusCode, codeNumber, codeName pass through).
// Same rules as the platform's redactSecrets (signalbricks/platform#387).
@Field static final Set<String> ALWAYS_SECRET_KEYS = [
    'pin', 'passcode', 'lockcodes', 'usedpin', 'door_codes', 'doorcodes',
    'authentication_value', 'authenticationvalue', 'pin_code', 'pincode',
    'door_code', 'doorcode', 'lock_code', 'lockcode', 'access_code', 'accesscode',
    'entry_code', 'entrycode',
] as Set
// `code` is ambiguous (PIN vs an error code), so it is only removed in lock
// context: lock events, or a per-slot lock-code map {"3":{"name":"Guest","code":"1234"}}.
@Field static final Set<String> LOCK_CONTEXT_SECRET_KEYS = ['code', 'usedcode'] as Set
@Field static final Set<String> LOCK_EVENT_NAMES = ['lock', 'unlock', 'codechanged', 'lastcodename', 'lockcodes'] as Set
// "Include door codes" (#388): the only event whose `code` may be sent, and only that key.
@Field static final String CODE_PASSTHROUGH_EVENT = 'lock'
@Field static final String CODE_PASSTHROUGH_KEY = 'code'

// Lock code management (#472)
@Field static final int MAX_SLOT = 1000
@Field static final int MAX_ADOPTED_PER_LOCK = 250
@Field static final int MAX_NAME_LENGTH = 64
// Default hub-local ceiling for admin + managed ranges (layout: admin 1-10,
// managed 11-25, bookings from 26). Only the app UI can change it.
@Field static final int DEFAULT_MAX_MANAGED_SLOT = 25
@Field static final int REVEAL_LIMIT_PER_MIN = 10
// Fingerprints (#532): HMAC-SHA256(fingerprintKey, code), first 16 hex chars.
@Field static final int FINGERPRINT_LIMIT_PER_MIN = 10
// Batch fingerprints (#17): one call reads many locks, so its own small limit.
@Field static final int FINGERPRINT_BATCH_LIMIT_PER_MIN = 4
@Field static final int FINGERPRINT_BATCH_MAX_IDS = 100
@Field static final int FINGERPRINT_HEX_LENGTH = 16
@Field static final int FINGERPRINT_KEY_BYTES = 32
// Code in use (#77)
@Field static final int CODE_IN_USE_LIMIT_PER_MIN = 20
@Field static final int CODE_IN_USE_LOCK_LIMIT_PER_MIN = 10
@Field static final int CODE_IN_USE_LOCK_LIMIT_PER_DAY = 100
// Lock and device control (#80)
@Field static final int LOCK_COMMAND_LIMIT_PER_MIN = 20
@Field static final int LOCK_COMMAND_LOCK_LIMIT_PER_MIN = 6
@Field static final int DEVICE_COMMAND_LIMIT_PER_MIN = 30
@Field static final int DEVICE_COMMAND_DEVICE_LIMIT_PER_MIN = 10
// The settings migration finishes after this many runs even if a setting it
// wrote never reads back (e.g. a device removed meanwhile)
@Field static final int MIGRATION_MAX_RUNS = 5
// Rate-limit state of door code management, dropped when it is turned off
@Field static final List<String> CODE_LIMIT_KEYS = ['revealTimes', 'retryTimes', 'writeTimes', 'fingerprintTimes', 'fingerprintBatchTimes',
    'codeInUseTimes', 'codeInUseLockTimes', 'codeInUseLockDaily']
// Device control: each selection input opts its devices in for these
// capabilities (only those the device has), each with a fixed command list.
@Field static final Map<String, List<String>> CONTROL_INPUTS = [
    controlSwitches: ['switch', 'level'], controlGarageDoors: ['garageDoor'], controlDoors: ['door'],
    controlThermostats: ['thermostat'], controlValves: ['valve'],
]
@Field static final Map<String, String> CONTROL_CAPABILITIES = [
    switch: 'Switch', level: 'SwitchLevel', garageDoor: 'GarageDoorControl', door: 'DoorControl', thermostat: 'Thermostat', valve: 'Valve',
]
@Field static final Map<String, List<String>> CONTROL_COMMANDS = [
    switch: ['on', 'off'], level: ['setLevel'], garageDoor: ['open', 'close'], door: ['open', 'close'],
    thermostat: ['setHeatingSetpoint', 'setCoolingSetpoint', 'setThermostatMode'], valve: ['open', 'close'],
]
// Reported in GET /devices and sent as telemetry
@Field static final Map<String, List<String>> CONTROL_ATTRIBUTES = [
    switch: ['switch'], level: ['level'], garageDoor: ['door'], door: ['door'],
    thermostat: ['thermostatMode', 'heatingSetpoint', 'coolingSetpoint', 'thermostatOperatingState', 'temperature'], valve: ['valve'],
]
@Field static final List<String> THERMOSTAT_MODES = ['auto', 'cool', 'emergency heat', 'heat', 'off']
@Field static final Map<String, List<BigDecimal>> SETPOINT_RANGE = [F: [40.0, 95.0], C: [4.0, 35.0]]
@Field static final String ADMIN_NAME_PREFIX = 'SBA:'
@Field static final String MANAGED_NAME_PREFIX = 'SBM:'
// Hubs connected before signalbricks/platform#505 hold an ingestion token that
// can't register lock management; only a reconnect issues one that can (#522).
@Field static final String RECONNECT_MESSAGE = 'Reconnect to SignalBricks to enable lock management'
// An HPM update replaces the code without calling updated(), so the app
// re-registers itself once the version changes, at most this often (#539).
@Field static final long REREGISTER_INTERVAL_MS = 30L * 60 * 1000
// After a restart with no local address yet (#91): check again this often, this many times.
@Field static final int LOCAL_CHECK_RETRY_SECONDS = 600
@Field static final int LOCAL_CHECK_RETRIES = 3
// Reconnect link (#46): a click on Reconnect opens a sign-in link for this long.
@Field static final int CONNECT_LINK_SECONDS = 600
// Automatic retries of a registration that failed for a reason that may pass
// (timeout, rate limit, SignalBricks unavailable): after about 30 s, 2 min, 5 min,
// then every 30 minutes for 24 hours after the first failure (#46).
@Field static final List<Integer> REGISTER_RETRY_SECONDS = [30, 120, 300]
@Field static final int REGISTER_SLOW_RETRY_SECONDS = 1800
@Field static final long REGISTER_RETRY_WINDOW_MS = 24L * 60 * 60 * 1000
// Daily check-in (#13): runs that check once a day, so a quiet hub reports a
// new version without waiting for an event. Each hub picks its own random
// time, outside 02:00-03:59 (hub maintenance and backups).
@Field static final int CHECK_IN_WINDOW_START_SEC = 4 * 3600
@Field static final int CHECK_IN_WINDOW_SEC = 22 * 3600
// Hub report (signalbricks/platform#692), docs/hub-reporting.md on the platform.
@Field static final String APP_INFO_EVENT = 'signalbricksAppInfo'
@Field static final int REPORT_SCHEMA_VERSION = 1
@Field static final int MAX_REPORT_APPS = 20
@Field static final int MAX_REPORT_LOCKS = 200
@Field static final long APP_INFO_MAX_AGE_MS = 7L * 24 * 60 * 60 * 1000
// The platform refuses bodies over 64 KB; stay well under it.
@Field static final int REPORT_MAX_BYTES = 60000
@Field static final int REPORT_NAME_MAX = 64
@Field static final List<String> REPORT_LOCK_STATES = ['locked', 'unlocked', 'unlocked with timeout', 'unknown', 'jammed']
// Device states (signalbricks/platform#1533): the attributes devices[] may
// carry, each a number or one of the platform's words. Nothing about codes or names.
@Field static final int MAX_REPORT_DEVICES = 200
@Field static final Map<String, Object> DEVICE_STATE_ATTRS = [
    battery: 'number', temperature: 'number', humidity: 'number', illuminance: 'number',
    contact: ['open', 'closed'], motion: ['active', 'inactive'], acceleration: ['active', 'inactive'], water: ['wet', 'dry'],
    smoke: ['clear', 'detected', 'tested'], carbonMonoxide: ['clear', 'detected', 'tested'], tamper: ['clear', 'detected'],
    presence: ['present', 'not present'], switch: ['on', 'off'],
    // Same as REPORT_LOCK_STATES: the hub's Groovy can't refer to another @Field here.
    lock: ['locked', 'unlocked', 'unlocked with timeout', 'unknown', 'jammed'],
]
// A new or changed app announcement is reported this long after it arrives.
@Field static final int APP_INFO_REPORT_DELAY_SECONDS = 60
// Device activity (1.10.0): hourly post, and the quiet-lock check
@Field static final long QUIET_LOCK_CHECK_MS = 4L * 60 * 60 * 1000
@Field static final int QUIET_LOCK_CHECK_GAP_SECONDS = 20
@Field static final int ACTIVITY_AFTER_SAVE_SECONDS = 90

// Set/delete verification (#520). Each attempt is checked 30s after it is
// sent and again at its final check; the final check backs off per attempt
// (120s, 150s, 180s), so a change is settled within 7.5 minutes.
@Field static final int CODE_MAX_ATTEMPTS = 3
@Field static final int CODE_FIRST_CHECK_SECONDS = 30
@Field static final List<Integer> CODE_FINAL_CHECK_SECONDS = [120, 150, 180]
@Field static final long PENDING_CODE_TTL_MS = 24L * 60 * 60 * 1000
@Field static final int RETRY_LIMIT_PER_MIN = 10
// Set + delete requests across the app, and the most changes held at once.
@Field static final int WRITE_LIMIT_PER_MIN = 30
@Field static final int MAX_PENDING_CODE_CHANGES = 100
// Sent at registration so SignalBricks only offers what this version supports.
@Field static final List<String> CAPABILITIES = ['relocate', 'registered_slots', 'full_control', 'code_in_use', 'lock_control', 'device_control']
// The /lockConfig fields this version reads (signalbricks/platform#684), returned
// with every config reply so SignalBricks can tell it isn't talking to an older app.
@Field static final List<String> CONFIG_FEATURES = ['registered_slots', 'full_control']
@Field static final java.util.regex.Pattern REQUEST_ID = ~/[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}/

definition(
    name: 'SignalBricks Telemetry',
    namespace: 'spinrag',
    author: 'Chris Ogden',
    description: 'Sends lock, contact, temperature, humidity and battery events to SignalBricks, and lets it control devices you select.',
    category: 'Integrations', // Unused by the platform; `menu` places the app
    menu: 'Integrations',
    singleThreaded: true,
    installOnOpen: true,
    oauth: true,
    iconUrl: '',
    iconX2Url: '',
    documentationLink: 'https://github.com/spinrag/hubitat/blob/main/signalbricksTelemetry/README.md',
)

preferences {
    page(name: 'mainPage')
}

mappings {
    // Hubitat cloud forwards the OAuth `code` here (via the stateredirect `state`).
    path('/oauthCallback') {
        action: [GET: 'oauthCallback']
    }
    // Reconnect (#46): starts the 10-minute sign-in window, then forwards to
    // SignalBricks. Never log its params: they carry the access token.
    path('/reconnect') {
        action: [GET: 'apiReconnect']
    }

    // Lock code management (#472). Every handler returns 404 unless the
    // section is enabled and the hub is connected.
    path('/lockConfig') {
        action: [GET: 'apiGetLockConfig', POST: 'apiSetLockConfig']
    }
    path('/locks') {
        action: [GET: 'apiListLocks']
    }
    path('/locks/:lockId/slots') {
        action: [GET: 'apiListSlots']
    }
    path('/locks/:lockId/fingerprints') {
        action: [GET: 'apiListFingerprints']
    }
    path('/fingerprints') {
        action: [GET: 'apiListFingerprintsBatch']
    }
    path('/locks/:lockId/codeInUse') {
        action: [POST: 'apiCodeInUse']
    }
    path('/locks/:lockId/codes') {
        action: [POST: 'apiSetCode']
    }
    path('/locks/:lockId/codes/:slot') {
        action: [DELETE: 'apiDeleteCode']
    }
    path('/locks/:lockId/codes/:slot/reveal') {
        action: [GET: 'apiRevealCode']
    }
    path('/locks/:lockId/codes/:slot/retry') {
        action: [POST: 'apiRetryCode']
    }
    path('/locks/:lockId/codes/:slot/relocate') {
        action: [POST: 'apiRelocateCode']
    }

    // Lock and device control (#80): 404 unless that control is on.
    path('/locks/:lockId/lock') {
        action: [POST: 'apiLock']
    }
    path('/locks/:lockId/unlock') {
        action: [POST: 'apiUnlock']
    }
    path('/locks/:lockId/refresh') {
        action: [POST: 'apiLockRefresh']
    }
    path('/locks/:lockId/state') {
        action: [GET: 'apiLockState']
    }
    path('/devices') {
        action: [GET: 'apiListDevices']
    }
    path('/devices/:deviceId/command') {
        action: [POST: 'apiDeviceCommand']
    }
}

Map mainPage() {
    migrateSettings()
    // Turning a feature off takes effect at once (submitOnChange), not only on Done
    syncFeatures(false)
    dynamicPage(name: 'mainPage', title: 'SignalBricks Telemetry', install: true, uninstall: true) {
        section() {
            paragraph 'Sends device events to SignalBricks. Lock codes (PINs) are never sent. SignalBricks changes nothing on this hub unless you allow it below.'
        }

        // Every device is picked here, once
        section('<b>Devices</b>') {
            input(name: 'locks', type: 'capability.lock', title: 'Locks', multiple: true, required: false, submitOnChange: true)
            // Code-only devices (keypads) picked for lock code management before 1.8.0 stay here until cleared
            if (codeLocks) {
                input(name: 'codeLocks', type: 'capability.lockCodes', title: 'Keypads (from an earlier version)', multiple: true, required: false, submitOnChange: true)
            }
            input(name: 'contactSensors', type: 'capability.contactSensor', title: 'Contact sensors', multiple: true, required: false, submitOnChange: true)
            input(name: 'temperatureSensors', type: 'capability.temperatureMeasurement', title: 'Temperature sensors', multiple: true, required: false, submitOnChange: true)
            input(name: 'humiditySensors', type: 'capability.relativeHumidityMeasurement', title: 'Humidity sensors', multiple: true, required: false, submitOnChange: true)
            paragraph '<small>Devices SignalBricks may control (their state is also sent):</small>'
            input(name: 'controlSwitches', type: 'capability.switch', title: 'Switches, dimmers and outlets', multiple: true, required: false, submitOnChange: true)
            input(name: 'controlGarageDoors', type: 'capability.garageDoorControl', title: 'Garage doors', multiple: true, required: false, submitOnChange: true)
            input(name: 'controlDoors', type: 'capability.doorControl', title: 'Gates and other doors', multiple: true, required: false, submitOnChange: true)
            input(name: 'controlThermostats', type: 'capability.thermostat', title: 'Thermostats', multiple: true, required: false, submitOnChange: true)
            input(name: 'controlValves', type: 'capability.valve', title: 'Valves', multiple: true, required: false, submitOnChange: true)
            List ignored = ignoredControlDevices()
            if (ignored) {
                paragraph "<b>Locks are ignored here</b> (use Lock and unlock): ${ignored.collect { escapeHtml(it.displayName?.toString()) }.join(', ')}"
            }
        }

        section('<b>Connection</b>') {
            if (!ensureAccessToken()) {
                paragraph '<b>OAuth is not enabled for this app.</b> In <i>Apps Code</i>, open SignalBricks Telemetry, click <i>OAuth</i> → <i>Enable OAuth in App</i> → <i>Update</i>, then reopen this app.'
            } else if (state.sbToken) {
                paragraph "<b>Status:</b> Connected${state.connectedAt ? " since ${state.connectedAt}" : ''}"
                paragraph "<b>Sending to:</b> ${state.ingestUrl}"
                if (checkInTime()) {
                    paragraph "<small>Daily check-in and hub report at ${checkInTime()} (hub time).</small>"
                }
                String report = reportStatus()
                if (report) paragraph report
                String activity = activityStatus()
                if (activity) paragraph activity
                if (state.lastError) {
                    paragraph "<b>Last error:</b> ${escapeHtml(state.lastError)}"
                }
                String retry = registerRetryStatus()
                if (retry) paragraph retry
                // The connect URL carries this app's access token in the OAuth
                // state, and while a feature is on that token is the one
                // SignalBricks holds. One click (#46): the link opens this app's
                // /reconnect, which starts the 10-minute window and only then
                // sends the browser to SignalBricks.
                String until = connectLinkUntil()
                href(name: 'hrefReconnect', title: 'Reconnect to SignalBricks', style: 'external', url: reconnectEntryUrl(),
                    description: (until ? "A sign-in started from here works until ${until} (hub time). " : '') +
                        'Sign in again in a new window. If you see a Hubitat error after signing in, click Reconnect again.')
                paragraph '<small>The sign-in link works for 10 minutes. Then the app replaces its access token, so an unused link can\'t be reused. Your settings stay. Lock and device control need a Done after you sign in.</small>'
                input(name: 'btnDisconnect', type: 'button', title: 'Disconnect')
                paragraph '<small>Disconnect stops sending at once. To also revoke the token, remove it under Tokens in the SignalBricks portal.</small>'
            } else {
                paragraph '<b>Status:</b> Not connected'
                if (state.lastError) {
                    paragraph "<b>Last error:</b> ${escapeHtml(state.lastError)}"
                }
                // Not connected: SignalBricks holds no valid token for this app
                // (Disconnect rotated it), so the token in this URL controls nothing.
                href(name: 'hrefConnect', title: 'Connect to SignalBricks', description: 'Sign in and choose the property this hub belongs to', style: 'external', url: connectUrl())
            }
        }

        section('<b>What SignalBricks may do</b>') {
            String note = settingsNoteText()
            if (note) {
                paragraph note
                input(name: 'btnDismissSettingsNote', type: 'button', title: 'Dismiss')
            }
            List heldOff = controlHeldOff()
            if (heldOff) {
                paragraph "<b>${heldOff.collect { it == 'lockControlEnabled' ? 'Lock and unlock' : 'Control the devices above' }.join(' and ')}: off after the update.</b> Switch it off, then on, and click Done to use it."
            }
            paragraph '<small>Each is off by default and starts when you click Done. Every command is logged here and reported to SignalBricks.</small>'
            input(name: 'lockManagementEnabled', type: 'bool', title: 'Manage door codes on the locks above', defaultValue: false, submitOnChange: true)
            if (lockManagementEnabled) {
                paragraph '<small>Only admin (<code>SBA:</code>) and managed (<code>SBM:</code>) codes, up to the slot below, plus codes you approve. Booking codes (names with <code>ORB</code> and a digit in any case, <code>ORB</code> starting a word, or <code>G:</code> or <code>GT:</code> first) are always refused. Codes are never logged.</small>'
                input(name: 'maxManagedSlot', type: 'number', title: "Highest slot SignalBricks may use (below the booking apps' first slot)", range: "1..${MAX_SLOT}", defaultValue: DEFAULT_MAX_MANAGED_SLOT, required: true, submitOnChange: true)
                input(name: 'fullControlEnabled', type: 'bool', title: 'Full control above that slot', defaultValue: false, submitOnChange: true)
                paragraph '<small>Only codes SignalBricks registered, on locks it marks for full control. Never empty slots, booking codes or unnamed codes.</small>'
                Map pending = pendingAdoptedOptions()
                if (pending) {
                    paragraph '<b>Codes above that slot SignalBricks asks to manage.</b> Approve only admin or managed codes you recognise.'
                    input(name: 'approvedAdoptedSlots', type: 'enum', title: 'Approve these slots', options: pending, multiple: true, required: false, submitOnChange: true)
                }
                if (state.sbToken) {
                    paragraph "<b>Slot rules:</b> ${state.lockConfig ? 'set by SignalBricks' : 'not set yet (code changes are refused until then)'}"
                    if (state.lockConfig) paragraph "<b>Fingerprint key:</b> ${state.fingerprintKey ? 'set by SignalBricks' : 'not set'}"
                    Map fpPending = state.fingerprintKeyPending instanceof Map ? state.fingerprintKeyPending : null
                    if (fpPending) {
                        paragraph "<b>SignalBricks asks to replace the fingerprint key</b> (requested ${fpPending.at}, key check <b>${fpPending.check}</b>). Approve only if SignalBricks shows the same key check. If not, reject it and rotate the access token."
                        // The id ties the click to the request shown, so a newer request needs its own approval
                        input(name: "btnApproveFpKey_${fpPending.id}", type: 'button', title: 'Approve the new fingerprint key')
                        input(name: 'btnRejectFpKey', type: 'button', title: 'Reject the new fingerprint key')
                    }
                    Map changes = pendingCodeChanges()
                    if (changes) {
                        int failed = changes.values().count { it.status == 'failed' }
                        paragraph "<b>Code changes awaiting the lock:</b> ${changes.size() - failed} in progress, ${failed} failed (SignalBricks can retry failed changes for 24 hours)"
                    }
                }
            }
            input(name: 'lockControlEnabled', type: 'bool', title: 'Lock and unlock the locks above', defaultValue: false, submitOnChange: true)
            input(name: 'deviceControlEnabled', type: 'bool', title: 'Control the devices above', defaultValue: false, submitOnChange: true)
            if (lockManagementEnabled || lockControlEnabled || deviceControlEnabled) {
                if (!state.sbToken) {
                    paragraph '<b>Connect to SignalBricks first.</b>'
                } else if (state.lockMgmtReconnectRequired) {
                    paragraph "<b>Registration:</b> ${RECONNECT_MESSAGE} (click Reconnect to SignalBricks)."
                } else {
                    if (atomicState.settingsMigration?.done != true) {
                        paragraph '<b>Settings update in progress.</b> Reopen this page, then click Done.'
                    } else if (featuresAwaitingDone()) {
                        paragraph '<b>Click Done to turn it on.</b> The app replaces its access token first.'
                    } else {
                        String localNote = state.lockMgmtRegisteredAt && state.lockMgmtLocalEndpoint != null ? "; local endpoint ${state.lockMgmtLocalEndpoint ? 'accepted' : 'not used'}" : ''
                        paragraph "<b>Registration:</b> ${state.lockMgmtRegisteredAt ? "registered ${state.lockMgmtRegisteredAt}${localNote}" : 'not registered yet (click Done)'}"
                    }
                    if (state.lockMgmtRegisterError) paragraph "<b>Last registration error:</b> ${state.lockMgmtRegisterError}"
                    if (endpointOn()) input(name: 'btnRotateLockToken', type: 'button', title: 'Rotate access token and re-register')
                }
            }
        }

        section('<b>Door codes in telemetry (optional)</b>') {
            paragraph '<small>Off by default: the code used at a lock is removed before sending. When on, SignalBricks keeps only a keyed hash of it, and only if your organization also turned on <i>Hash door codes from Hubitat telemetry</i>. Codes are never logged, and code lists are never sent.</small>'
            input(name: 'includeDoorCodes', type: 'bool', title: 'Include door codes (hashed by SignalBricks)', defaultValue: false, submitOnChange: true)
        }

        section('<b>Logging</b>') {
            input(name: 'debugLogging', type: 'bool', title: 'Enable debug logging (turns off after 30 minutes)', defaultValue: false, submitOnChange: true)
            paragraph "<small>${appNameAndVersion()} · <a href='${DOCS_URL}' target='_blank'>Documentation</a></small>"
        }
    }
}

// Shown on the app page and in log lines that carry the version, e.g.
// "SignalBricks Telemetry 1.3.4" (#20). Registration and events keep sending
// the bare `version`.
String appNameAndVersion() {
    return "${APP_NAME} ${APP_VERSION}"
}

void installed() {
    log.info "${appNameAndVersion()} installed"
    ensureAccessToken()
    initialize()
    sendHubReport('installed')
    runIn(ACTIVITY_AFTER_SAVE_SECONDS, 'activityCheckSoon', [overwrite: true])
}

void updated() {
    logDebug 'updated'
    // Nothing turns on until the settings migration is done: settings it
    // wrote may not read back in the same run
    Boolean migrating = migrateSettings(true) || atomicState.settingsMigration?.done != true
    if (!migrating) atomicState.remove('settingsNote')
    initialize()
    // Re-register on every save, so turning features on and app upgrades reach
    // the platform. Cheap: one request, only when connected and a feature is
    // on or was registered.
    if (!syncFeatures(!migrating)) registerWithPlatform()
    sendHubReport('updated')
    // Done: a rejected post may pass now, so the quiet-lock checks resume
    state.remove('activityRejected')
    runIn(ACTIVITY_AFTER_SAVE_SECONDS, 'activityCheckSoon', [overwrite: true])
}

// --- What SignalBricks may do ---
// Each feature has its setting and a state flag that says it took effect.
// Turning one on takes effect on Done (applyOn), after the access token is
// replaced, so a token handed out before (e.g. in a Reconnect link) can't use
// it. Turning one off takes effect at once. The access token is registered
// while any feature is on; turning the last one off replaces it and tells the
// platform. Returns whether it registered.
Boolean syncFeatures(Boolean applyOn) {
    Boolean wasOn = endpointOn()
    Boolean rotate = false
    Boolean turnedOff = false
    List held = controlHeldOff()
    [[on: lockManagementEnabled, key: 'lockMgmtLastEnabled', label: 'door code management', times: CODE_LIMIT_KEYS],
     [on: lockControlEnabled && !('lockControlEnabled' in held), key: 'lockControlOn', label: 'lock control', times: ['lockCommandTimes', 'lockCommandLockTimes']],
     [on: deviceControlEnabled && !('deviceControlEnabled' in held), key: 'deviceControlOn', label: 'device control', times: ['deviceCommandTimes', 'deviceCommandDeviceTimes']]].each { Map f ->
        Boolean wanted = f.on == true
        if (!wanted && state[f.key]) {
            state.remove(f.key)
            f.times.each { state.remove(it) }
            turnedOff = true
            log.info "SignalBricks Telemetry: ${f.label} turned off"
            if (f.key == 'lockMgmtLastEnabled') stopCodeManagement()
        } else if (wanted && !state[f.key] && applyOn) {
            state[f.key] = true
            rotate = true
            log.info "SignalBricks Telemetry: ${f.label} turned on; access token rotated"
        }
    }
    // Off, but lock state left from before (e.g. an older version's failed
    // wipe): drop it, so the sign-in link doesn't send lock_state for a hub
    // that manages no codes, and a later enable can't revive another
    // organization's slot rules (platform#699).
    if (lockManagementEnabled != true && !state.lockMgmtLastEnabled && holdsLockState()) {
        log.info 'SignalBricks Telemetry: leftover door code management state cleared (it is off)'
        wipeLockState()
    }
    if (wasOn && !endpointOn()) {
        // Everything off: the token SignalBricks holds stops working
        log.info 'SignalBricks Telemetry: everything SignalBricks may do is off; access token rotated'
        rotate = true
    }
    if (rotate) {
        // An open Reconnect window carried the old token, so it is dead now (#46)
        clearConnectLink()
        createAccessToken()
    }
    if (!turnedOff) return false
    try {
        registerWithPlatform()
    } catch (Exception e) {
        // Only the class name: the request body carries the access token.
        log.warn "SignalBricks Telemetry: registering the change failed (${e.class.simpleName})"
    }
    return true
}

// Door code management turned off: pending changes are dropped and its state
// wiped, whether or not SignalBricks can be reached (platform#699).
void stopCodeManagement() {
    try {
        abandonPendingCodeChanges('lock_management_disabled')
    } catch (Exception e) {
        savePendingCodeChanges([:])
        log.warn "SignalBricks Telemetry: reporting abandoned code changes failed (${e.class.simpleName})"
    }
    wipeLockState()
}

// Whether SignalBricks holds (or may hold) this app's access token: some feature took effect
Boolean endpointOn() {
    return state.lockMgmtLastEnabled == true || state.lockControlOn == true || state.deviceControlOn == true
}

// A feature ticked that takes effect on the next Done
Boolean featuresAwaitingDone() {
    List held = controlHeldOff()
    return (lockManagementEnabled == true && !state.lockMgmtLastEnabled) || (lockControlEnabled == true && !state.lockControlOn && !('lockControlEnabled' in held)) ||
        (deviceControlEnabled == true && !state.deviceControlOn && !('deviceControlEnabled' in held))
}

// Control switches the settings update turned off but that still read on:
// held off until switched off. Dropped from the list once they read off.
List controlHeldOff() {
    List held = (atomicState.controlHeldOff ?: []) as List
    if (!held) return []
    List still = held.findAll { (it == 'lockControlEnabled' ? lockControlEnabled : deviceControlEnabled) == true }
    if (still.size() != held.size()) {
        if (still) atomicState.controlHeldOff = still
        else atomicState.remove('controlHeldOff')
    }
    return still
}

// --- Devices ---
// Every device is picked once, under Devices. Every selected lock is managed.

// The ids in a multiple enum setting
List settingIds(def v) {
    if (!v) return []
    return (v instanceof Collection ? v : [v]).collect { it.toString() }
}

List deviceIds(def devs) {
    return (devs ?: []).collect { it.id.toString() }
}

// Every selected lock, once, with the keypads (and, until the settings
// migration has finished, locks still in the pre-1.8.0 list)
List allLocks() {
    return ((locks ?: []) + (codeLocks ?: [])).unique { it.id.toString() }
}

// Until the settings migration has started (an HPM update doesn't run
// updated()), the earlier lists still decide which locks are managed: on a
// hub that had a feature on, no list means no managed lock.
Boolean legacySelections() {
    return atomicState.settingsMigration == null && (managedLocks != null || codeLocks != null || endpointOn())
}

// Locks SignalBricks manages: door code management and lock control use these only
List managedLockDevices() {
    if (!legacySelections()) return allLocks()
    List ids = settingIds(managedLocks) + deviceIds(codeLocks)
    return allLocks().findAll { ids.contains(it.id.toString()) }
}

// Managed locks that hold codes: door code management uses these only
List codeLockDevices() {
    return managedLockDevices().findAll { it.hasCapability('LockCodes') }
}

// A managed lock lock control may command, or null
def findControlLock(lockId) {
    return managedLockDevices().find { it.id.toString() == lockId?.toString() && it.hasCapability('Lock') }
}

// 1.9.0: every selected lock is managed and full control is one switch.
// The earlier lists are folded in once: managedLocks and fullControlLocks
// (1.8.0), and codeLocks (before 1.8.0; keypads stay there). Runs on Done, on
// opening the app and at the daily check-in. The first run records what
// changed (for a note on the page) and writes the new settings; the earlier
// lists are removed only once those read back (a setting written in a run may
// not read back in that run), so it is safe to interrupt. Pending code
// changes, approvals, slot rules and the fingerprint key are kept. Returns
// whether it started in this call.
Boolean migrateSettings(Boolean countRun = false) {
    Map m = atomicState.settingsMigration
    if (m?.done) return false
    Boolean started = false
    if (m == null) {
        List lockIds = deviceIds(locks)
        List legacyIds = deviceIds((codeLocks ?: []).findAll { it.hasCapability('Lock') })
        List before = settingIds(managedLocks) + legacyIds
        Boolean locksWereManaged = state.lockMgmtLastEnabled == true || state.lockControlOn == true
        List newlyManaged = locksWereManaged ? (lockIds + legacyIds).unique().findAll { !before.contains(it) } : []
        Boolean fullControl = !!fullControlLocks
        // Lock and device control only ever took effect with code management on
        List controlOff = lockManagementEnabled == true ? [] :
            [lockControlEnabled == true && !state.lockControlOn ? 'lockControlEnabled' : null, deviceControlEnabled == true && !state.deviceControlOn ? 'deviceControlEnabled' : null].findAll()
        m = [locksBefore: lockIds, add: legacyIds.findAll { !lockIds.contains(it) }, fullControl: fullControl, controlOff: controlOff, runs: 0]
        Map note = [:]
        if (newlyManaged) note.locks = newlyManaged
        // Lock control on locks it didn't cover before waits for a Done, which replaces the token
        Boolean paused = newlyManaged && state.lockControlOn
        if (paused) {
            note.lockControlPaused = true
            state.remove('lockControlOn')
            state.remove('lockCommandTimes')
            state.remove('lockCommandLockTimes')
        }
        if (fullControl && fullControlEnabled == null) note.fullControl = true
        if (note) atomicState.settingsNote = note
        atomicState.settingsMigration = m
        started = true
        if (managedLocks != null || codeLocks != null || fullControl) {
            log.info "SignalBricks Telemetry: settings moved to ${appNameAndVersion()}: ${newlyManaged.size()} lock(s) newly managed${fullControl ? ', full control is one switch' : ''}${paused ? ', lock control paused until Done' : ''}"
        }
        if (paused) {
            try {
                registerWithPlatform()
            } catch (Exception e) {
                // Only the class name: the request body carries the access token.
                log.warn "SignalBricks Telemetry: registering the change failed (${e.class.simpleName})"
            }
        }
    } else if (countRun) {
        m.runs = ((m.runs ?: 0) as int) + 1
        atomicState.settingsMigration = m
    }
    // Gives up waiting for the new settings to read back (Done and daily check-in runs only)
    Boolean force = ((m.runs ?: 0) as int) >= MIGRATION_MAX_RUNS
    // Written (again) until it reads back
    if (m.add && deviceIds(locks) == m.locksBefore) app.updateSetting('locks', [type: 'capability.lock', value: (m.locksBefore + m.add).unique()])
    if (m.fullControl && fullControlEnabled == null) app.updateSetting('fullControlEnabled', [type: 'bool', value: true])
    if ('lockControlEnabled' in m.controlOff && lockControlEnabled == true) app.updateSetting('lockControlEnabled', [type: 'bool', value: false])
    if ('deviceControlEnabled' in m.controlOff && deviceControlEnabled == true) app.updateSetting('deviceControlEnabled', [type: 'bool', value: false])
    List controlStillOn = m.controlOff.findAll { (it == 'lockControlEnabled' ? lockControlEnabled : deviceControlEnabled) == true }
    Boolean controlRead = !controlStillOn
    Boolean locksRead = !m.add || deviceIds(locks) != m.locksBefore
    Boolean fullRead = !m.fullControl || fullControlEnabled != null
    if (managedLocks != null) app.removeSetting('managedLocks')
    if (fullRead && fullControlLocks != null) app.removeSetting('fullControlLocks')
    if (locksRead && legacyCodeLocks()) {
        List codeOnly = codeLocks.findAll { !it.hasCapability('Lock') }
        if (codeOnly) app.updateSetting('codeLocks', [type: 'capability.lockCodes', value: deviceIds(codeOnly)])
        else app.removeSetting('codeLocks')
    }
    if (force || (locksRead && fullRead && controlRead && managedLocks == null && fullControlLocks == null && !legacyCodeLocks())) {
        if (force) {
            // The earlier lock lists stay (their locks stay managed and show
            // under Devices). A control switch that never took effect stays
            // off until it is switched off and on again.
            log.warn 'SignalBricks Telemetry: settings update finished without every setting reading back'
            if (controlStillOn) {
                atomicState.controlHeldOff = controlStillOn
                if ('lockControlEnabled' in controlStillOn) state.remove('lockControlOn')
                if ('deviceControlEnabled' in controlStillOn) state.remove('deviceControlOn')
            }
        }
        atomicState.settingsMigration = [done: true]
    }
    return started
}

// codeLocks still holds locks (or is an empty list) the migration moves or removes
Boolean legacyCodeLocks() {
    def l = codeLocks
    return l != null && (!l || l.any { it.hasCapability('Lock') })
}

// The one-time note about the settings migration, or null
String settingsNoteText() {
    Map n = atomicState.settingsNote
    if (!n) return null
    List parts = []
    List names = allLocks().findAll { settingIds(n.locks).contains(it.id.toString()) }.collect { escapeHtml(it.displayName?.toString()) }
    if (names && n.lockControlPaused) {
        parts << "Every selected lock is now managed. Lock control is paused because these locks are now managed: ${names.join(', ')}. Click Done to turn it back on."
    } else if (names) {
        parts << "Every selected lock is now managed. Newly managed: ${names.join(', ')}."
    }
    if (n.fullControl) parts << 'Full control above the ceiling is now one switch, and it is on. SignalBricks still turns it on per lock.'
    return parts ? "<b>Updated settings.</b> ${parts.join(' ')}" : null
}

// Locks and code devices are controlled under lock control only, never as a
// switch or door, whichever list they are picked in.
Boolean isLockDevice(dev) {
    if (dev.hasCapability('Lock') || dev.hasCapability('LockCodes')) return true
    String id = dev.id.toString()
    return allLocks().any { it.id.toString() == id }
}

// Devices picked in a control list but ignored there because they are locks
List ignoredControlDevices() {
    return [controlSwitches, controlGarageDoors, controlDoors, controlThermostats, controlValves].collectMany { it ?: [] }
        .unique { it.id.toString() }.findAll { isLockDevice(it) }
}

// Devices selected for control, by id: [device, caps (the capabilities opted
// in that the device has)]. A device in several lists gets them all.
Map controlledDevices() {
    Map selections = [controlSwitches: controlSwitches, controlGarageDoors: controlGarageDoors, controlDoors: controlDoors,
                      controlThermostats: controlThermostats, controlValves: controlValves]
    Map out = [:]
    selections.each { String input, devs ->
        (devs ?: []).each { dev ->
            if (isLockDevice(dev)) return
            String id = dev.id.toString()
            Map entry = out[id] ?: [device: dev, caps: []]
            CONTROL_INPUTS[input].each { String cap -> if (dev.hasCapability(CONTROL_CAPABILITIES[cap]) && !entry.caps.contains(cap)) entry.caps << cap }
            out[id] = entry
        }
    }
    return out
}

void uninstalled() {
    unsubscribe()
    unschedule()
}

void initialize() {
    unsubscribe()
    unschedule()
    subscribeToEvents()
    subscribeToAppInfo()
    scheduleDailyCheckIn()
    // unschedule() also removed these timers; put them back for the time left
    connectLinkRearm()
    registerRetryRearm()
    reportRetryRearm()
    quietLockCheckRearm()
    if (debugLogging) {
        runIn(1800, 'logsOff')
    }
    dropCodeChangesForMissingLocks()
    resumePendingCodeChanges()
}

void logsOff() {
    log.info 'Debug logging disabled'
    app.updateSetting('debugLogging', [value: 'false', type: 'bool'])
}

// Subscribe ONLY to read-only telemetry attributes. Never `lockCodes` (contains PINs).
void subscribeToEvents() {
    List lockList = allLocks()
    if (lockList) {
        subscribe(lockList, 'lock', 'eventHandler')
        subscribe(lockList, 'lastCodeName', 'eventHandler')
    }
    if (contactSensors) subscribe(contactSensors, 'contact', 'eventHandler')
    if (temperatureSensors) subscribe(temperatureSensors, 'temperature', 'eventHandler')
    if (humiditySensors) subscribe(humiditySensors, 'humidity', 'eventHandler')
    // Devices selected for control (#80): the state their commands change
    Map controlled = controlledDevices()
    controlled.values().each { Map c ->
        c.caps.collectMany { CONTROL_ATTRIBUTES[it] }.unique().each { subscribe(c.device, it, 'eventHandler') }
    }

    // Battery once per device, even if it is selected in several lists.
    List batteryDevices = (lockList + (contactSensors ?: []) + (temperatureSensors ?: []) + (humiditySensors ?: []) + controlled.values()*.device)
        .unique { it.id.toString() }
    batteryDevices.each { subscribe(it, 'battery', 'eventHandler') }
}

void appButtonHandler(String btn) {
    if (btn == 'btnDisconnect') {
        log.info 'Disconnected from SignalBricks'
        // Tell the platform everything is off (best effort), then
        // invalidate the access token it may hold. Neither SignalBricks call may
        // stop the token rotation or the local wipe below (platform#699).
        try {
            registerWithPlatform(false)
        } catch (Exception e) {
            // Only the class name: the request body carries the access token.
            log.warn "SignalBricks Telemetry: registering the disconnect failed (${e.class.simpleName})"
        }
        createAccessToken()
        clearConnectLink()
        clearRegisterRetry()
        clearReportRetry()
        unschedule('sendAppInfoReport')
        try {
            abandonPendingCodeChanges('disconnected')
        } catch (Exception e) {
            savePendingCodeChanges([:])
            log.warn "SignalBricks Telemetry: reporting abandoned code changes failed (${e.class.simpleName})"
        }
        wipeLockState()
        // Control needs a Done again after the next Connect
        state.remove('lockControlOn')
        state.remove('deviceControlOn')
        (CODE_LIMIT_KEYS + ['lockCommandTimes', 'lockCommandLockTimes', 'deviceCommandTimes', 'deviceCommandDeviceTimes']).each { state.remove(it) }
        state.remove('sbToken')
        state.remove('ingestUrl')
        state.remove('connectedAt')
        state.remove('lastError')
        state.remove('lockMgmtRegisteredAt')
        state.remove('lockMgmtRegisterError')
        state.remove('lockMgmtRegistered')
        state.remove('lockMgmtReconnectRequired')
        state.remove('registeredVersion')
        state.remove('registeredLocalEndpoint')
        state.remove('lockMgmtLocalEndpoint')
        state.remove('localCheckRetries')
        unschedule('localEndpointCheck')
        state.remove('reregisterAttemptAt')
        state.remove('reportedVersion')
        state.remove('reportAttemptAt')
        state.remove('lastReportAt')
        state.remove('lastReportError')
        unschedule('dailyCheckIn')
        atomicState.remove('checkInSecond')
        unschedule('activityCheck')
        unschedule('activityCheckSoon')
        unschedule('quietLockCheckNext')
        state.remove('activityScheduled')
        state.remove('activityRejected')
        state.remove('lastActivityAt')
        state.remove('lastActivityError')
        atomicState.remove('quietLockQueue')
        atomicState.remove('quietLockChecks')
    } else if (btn.startsWith('btnApproveFpKey_')) {
        Map p = state.fingerprintKeyPending instanceof Map ? state.fingerprintKeyPending : null
        if (p && btn == "btnApproveFpKey_${p.id}".toString()) {
            state.fingerprintKey = p.key
            state.remove('fingerprintKeyPending')
            log.info 'SignalBricks Telemetry: new fingerprint key approved in the app'
        }
    } else if (btn == 'btnRejectFpKey') {
        if (state.fingerprintKeyPending != null) {
            state.remove('fingerprintKeyPending')
            log.info 'SignalBricks Telemetry: new fingerprint key rejected in the app'
        }
    } else if (btn == 'btnDismissSettingsNote') {
        // Dismissing doesn't resume paused lock control: that needs a Done
        if (atomicState.settingsNote?.lockControlPaused) state.remove('lockControlOn')
        atomicState.remove('settingsNote')
    } else if (btn == 'btnRotateLockToken') {
        log.info 'SignalBricks Telemetry: access token rotated'
        // Any open Reconnect link carried the old token, so it is dead now
        clearConnectLink()
        createAccessToken()
        registerWithPlatform()
    }
}

void eventHandler(evt) {
    if (!state.sbToken || !isHttps(state.ingestUrl)) return
    // Hubs updated by HPM from before 1.3.2 never ran initialize(); schedule once.
    // ...and from before 1.10.0 (an HPM update), the hourly device activity
    if (atomicState.checkInSecond == null || state.activityScheduled != APP_VERSION) scheduleDailyCheckIn()

    Map payload = [
        id: evt.id,
        deviceId: evt.deviceId,
        name: evt.name,
        displayName: evt.displayName,
        source: evt.source,
        value: evt.value,
        data: sanitizeData(evt.data, evt.name),
        descriptionText: evt.descriptionText,
        isStateChange: evt.isStateChange,
        type: evt.type,
        date: evt.date ? evt.date.format("yyyy-MM-dd'T'HH:mm:ss.SSS'Z'", TimeZone.getTimeZone('UTC')) : null,
        unit: evt.unit,
        version: APP_VERSION,
        hubFirmwareVersion: hubFirmwareVersion(),
    ]
    // Never the data: it may carry a door code when "Include door codes" is on.
    logDebug "sending ${evt.displayName} ${evt.name}=${evt.value}"

    Map params = [
        uri: state.ingestUrl,
        requestContentType: 'application/json',
        contentType: 'application/json',
        headers: [Authorization: "Bearer ${state.sbToken}"],
        body: JsonOutput.toJson(payload),
        timeout: 15,
    ]
    try {
        asynchttpPost('postCallback', params, [name: evt.name, deviceId: evt.deviceId])
    } catch (Exception e) {
        // Only the class name: the request body may carry a door code (#388).
        log.warn "SignalBricks Telemetry: failed to send ${evt.name} for device ${evt.deviceId} (${e.class.simpleName})"
    }
    reregisterIfVersionChanged()
    reportIfVersionChanged()
}

// Door codes (PINs) must never leave the hub, unless "Include door codes" is
// on (#388). `evt.data` is a JSON string; parse it and drop secret keys at any
// depth (slot numbers, code names, error and status fields stay). Anything
// that isn't parseable JSON is dropped entirely rather than sent raw. Applied
// to every event, not just locks. With "Include door codes" on, only the
// `code` (a string or number) of `lock` events is kept; every other secret key
// is still dropped, on every event.
String sanitizeData(String raw, String eventName) {
    if (!raw) return null
    try {
        Boolean lockContext = LOCK_EVENT_NAMES.contains(eventName?.toLowerCase())
        Boolean keepCode = includeDoorCodes == true && eventName == CODE_PASSTHROUGH_EVENT
        return JsonOutput.toJson(stripSecrets(parseJson(raw), lockContext, keepCode))
    } catch (Exception e) {
        return null
    }
}

def stripSecrets(obj, Boolean lockContext, Boolean keepCode = false) {
    if (obj instanceof Map) {
        Boolean lockHere = lockContext || isLockCodeMap(obj)
        return obj.findAll { k, v -> !isSecretKey(k, lockHere) || (keepCode && isPassthroughCode(k, v)) }
            .collectEntries { k, v -> [(k): stripSecrets(v, lockHere, keepCode)] }
    }
    if (obj instanceof List) return obj.collect { stripSecrets(it, lockContext, keepCode) }
    return obj
}

Boolean isPassthroughCode(key, value) {
    return key.toString().toLowerCase() == CODE_PASSTHROUGH_KEY && (value instanceof String || value instanceof Number)
}

Boolean isSecretKey(key, Boolean lockContext) {
    String k = key.toString().toLowerCase()
    return ALWAYS_SECRET_KEYS.contains(k) || (lockContext && LOCK_CONTEXT_SECRET_KEYS.contains(k))
}

// {"3":{"name":"Guest","code":"1234"}}: Hubitat's per-slot lock-code map.
Boolean isLockCodeMap(Map obj) {
    return !obj.isEmpty() && obj.every { k, v ->
        k.toString() ==~ /\d+/ && v instanceof Map && v.keySet().any { it.toString().toLowerCase() == 'code' }
    }
}

void postCallback(resp, Map data) {
    if (resp.hasError()) {
        int status = resp.getStatus()
        String msg = status == 401 ?
            'SignalBricks rejected the token (revoked?). Reconnect to SignalBricks.' :
            "HTTP ${status}: ${resp.getErrorMessage()}"
        log.warn "SignalBricks Telemetry: failed to send ${data?.name} for device ${data?.deviceId}: ${msg}"
        state.lastError = "${new Date().format('yyyy-MM-dd HH:mm')} ${msg}"
        return
    }
    if (state.lastError) state.remove('lastError')
    logDebug "sent ${data?.name} for device ${data?.deviceId} (HTTP ${resp.getStatus()})"
}

// --- OAuth connect flow ---

Boolean ensureAccessToken() {
    if (state.accessToken) return true
    try {
        createAccessToken()
        return true
    } catch (Exception e) {
        logDebug "createAccessToken failed: ${e.message}"
        return false
    }
}

// PKCE (RFC 7636): code_verifier = 96 hex chars from three random UUIDs
// (java.util.UUID.randomUUID() is backed by SecureRandom; ~366 bits). Hex is
// within the unreserved charset and 96 is within the 43-128 length limit.
String newCodeVerifier() {
    return (1..3).collect { UUID.randomUUID().toString().replace('-', '') }.join('')
}

// code_challenge = BASE64URL(SHA-256(verifier)) without padding (S256 only; never `plain`).
String codeChallengeFor(String verifier) {
    byte[] digest = java.security.MessageDigest.getInstance('SHA-256').digest(verifier.getBytes('US-ASCII'))
    return digest.encodeBase64().toString().replace('+', '-').replace('/', '_').replace('=', '')
}

String connectUrl() {
    // One verifier per connect attempt; kept until the callback uses it, so
    // page re-renders don't invalidate a link the user already opened.
    if (!state.pkceVerifier) state.pkceVerifier = newCodeVerifier()

    // Same stateredirect pattern as other published Hubitat OAuth apps.
    // SECURITY: stateRedirect contains this app's access token; never log it
    // (or this URL).
    String stateRedirect = URLEncoder.encode("${getHubUID()}/apps/${app.id}/oauthCallback?access_token=${state.accessToken}", 'UTF-8')
    Map query = [
        client_id: OAUTH_CLIENT_ID,
        redirect_uri: HUBITAT_STATE_REDIRECT,
        response_type: 'code',
        code_challenge: codeChallengeFor(state.pkceVerifier),
        code_challenge_method: 'S256',
        hub_uid: getHubUID(),
        app_id: app.id.toString(),
        version: APP_VERSION,
        location: location?.name ?: '',
    ]
    // signalbricks/platform#699: SignalBricks may have lost track of where this
    // hub manages locks (hub deleted, token revoked); the hub hasn't.
    if (holdsLockState()) query.lock_state = '1'
    String qs = query.collect { k, v -> "${k}=${URLEncoder.encode(v.toString(), 'UTF-8')}" }.join('&')
    return "${SB_PORTAL_URL}/oauth/hubitat/authorize?${qs}&state=${stateRedirect}"
}

// Door code management state a Reconnect keeps (#46), which ties this hub to
// the organization and hub SignalBricks manages its locks for.
Boolean holdsLockState() {
    return state.lockConfig != null || state.fingerprintKey != null || state.fingerprintKeyPending != null || !!approvedAdoptedSlots ||
        fullControlEnabled == true || !!fullControlLocks
}

// Drops that state. Local only, so it can't fail on SignalBricks.
void wipeLockState() {
    state.remove('lockConfig')
    state.remove('fingerprintKey')
    state.remove('fingerprintKeyPending')
    state.remove('fingerprintKeyWarned')
    app.removeSetting('approvedAdoptedSlots')
    app.removeSetting('fullControlEnabled')
    app.removeSetting('fullControlLocks')
}

// Never log `params` here: it carries the authorization code and this app's access_token.
def oauthCallback() {
    // The link was used: its expiry has nothing left to do (#46)
    clearConnectLink()
    Map page = handleOauthCallback()
    // The access token travelled in the authorize URL's `state`, so copies can
    // sit in proxy/CDN access logs. Replace it once the callback has run
    // (success or failure): createAccessToken() invalidates the previous token,
    // the same behaviour signalbricksIntegration's "Refresh Access Token"
    // button relies on. The only other inbound calls are the door code, lock
    // and device control endpoints, which use the new token: it is registered
    // with SignalBricks below and never appears in a URL. Only the token
    // changes: the slot rules, fingerprint key, approvals and pending code
    // changes stay. Lock and device control need a Done again.
    createAccessToken()
    registerWithPlatform()
    return page
}

// --- Reconnect link (#46) ---
// The app page's Reconnect link opens /reconnect (apiReconnect), which opens a
// window of CONNECT_LINK_SECONDS and forwards to the sign-in; viewing the page
// starts nothing.
// The callback (success or failure) replaces the access token and registers
// the new one; if no callback arrives in time, expireConnectLink does the same
// with the ingestion token the app already holds. Either way the token in the
// link stops working and lock code management carries on with the new one.
// Kept in atomicState with its expiry time, so initialize()'s unschedule() can
// put the timer back.

void issueConnectLink() {
    if (!state.sbToken || !ensureAccessToken()) return
    // Opening /reconnect again (a restored tab, a link scanner) doesn't extend
    // an open window: it keeps its first click's expiry (platform#699).
    Map open = atomicState.connectLink
    if (open && now() < (open.expiresAt as long)) return
    long at = now()
    atomicState.connectLink = [issuedAt: at, expiresAt: at + CONNECT_LINK_SECONDS * 1000L]
    runIn(CONNECT_LINK_SECONDS, 'expireConnectLink', [overwrite: true, data: [issuedAt: at]])
    log.info "SignalBricks Telemetry: Reconnect link opened for ${CONNECT_LINK_SECONDS.intdiv(60)} minutes"
}

// The Reconnect entry point on the app page: this app's own /reconnect through
// Hubitat cloud. App endpoints need the access token, so this URL carries it,
// like the authorize URL it forwards to; it is only rendered on the app page
// (behind the hub's own login), and nothing leaves the hub until it is clicked.
// Never log it.
String reconnectEntryUrl() {
    return "${getFullApiServerUrl()}/reconnect?access_token=${state.accessToken}"
}

// GET /reconnect: start the window, then forward the browser to SignalBricks
// with a page that has no script (meta refresh, plus a link). no-referrer:
// neither URL may be sent onwards. Never log params or the URL.
Map apiReconnect() {
    if (!state.sbToken) {
        return renderPage(false, 'Not connected', 'This app is not connected to SignalBricks.',
            'Close this window and use <b>Connect to SignalBricks</b> in the app.')
    }
    issueConnectLink()
    String url = escapeHtml(connectUrl())
    String html = """<!DOCTYPE html><html lang="en"><head><meta charset="utf-8"><meta name="viewport" content="width=device-width, initial-scale=1">
<meta name="referrer" content="no-referrer"><meta http-equiv="refresh" content="0;url=${url}"><title>${escapeHtml(APP_NAME)}: Reconnect</title>
<style>body{margin:0;padding:24px;font:16px/1.5 system-ui,-apple-system,"Segoe UI",Roboto,sans-serif}</style></head>
<body><p>Opening SignalBricks&hellip;</p><p><a href="${url}" rel="noreferrer">Continue to SignalBricks</a></p></body></html>"""
    return render(contentType: 'text/html', data: html, status: 200)
}

// The open link's expiry as hub time (HH:mm:ss), or null when no link is open.
// A link past its expiry whose timer was lost is expired here.
String connectLinkUntil() {
    Map l = atomicState.connectLink
    if (!l) return null
    if (now() >= (l.expiresAt as long)) {
        expireConnectLink([issuedAt: l.issuedAt])
        return null
    }
    return new Date(l.expiresAt as long).format('HH:mm:ss', location?.timeZone ?: TimeZone.getDefault())
}

void connectLinkRearm() {
    Map l = atomicState.connectLink
    if (!l) return
    long left = (long) (((l.expiresAt as long) - now()) / 1000)
    runIn(Math.max(left, 1L), 'expireConnectLink', [overwrite: true, data: [issuedAt: l.issuedAt]])
}

void clearConnectLink() {
    atomicState.remove('connectLink')
    unschedule('expireConnectLink')
}

// No callback in time: replace the token in the link and register the new one,
// as the callback would. A link already used, or replaced by a newer one, is left.
void expireConnectLink(Map data) {
    Map l = atomicState.connectLink
    if (!l || data?.issuedAt == null || (data.issuedAt as long) != (l.issuedAt as long)) return
    atomicState.remove('connectLink')
    state.remove('pkceVerifier')
    createAccessToken()
    log.info 'SignalBricks Telemetry: Reconnect link expired unused; access token replaced'
    registerWithPlatform()
}

Map handleOauthCallback() {
    String code = params.code
    String verifier = state.pkceVerifier
    // Single use: the next connect attempt gets a fresh verifier.
    state.remove('pkceVerifier')
    if (params.error || !code) {
        String reason = params.error ?: 'no authorization code returned'
        // Fixed text only: the error param comes from the request.
        log.warn "SignalBricks connect cancelled: ${params.error == 'access_denied' ? 'access denied' : (params.error ? 'other error' : 'no authorization code')}"
        // The raw error goes to the app page only; the callback page never shows a request param.
        state.lastError = "SignalBricks did not authorize this hub (${reason})"
        return renderPage(false, 'Not connected',
            params.error == 'access_denied' ? 'Sign-in was cancelled, or SignalBricks denied access.' : 'SignalBricks did not authorize this hub.')
    }
    if (!verifier) {
        state.lastError = 'Connect session expired; start again from the app'
        return renderPage(false, 'Connect link expired', 'This connect link is no longer valid.')
    }

    Map tokenParams = [
        uri: "${SB_PORTAL_URL}/oauth/hubitat/token",
        requestContentType: 'application/json',
        contentType: 'application/json',
        body: JsonOutput.toJson([
            grant_type: 'authorization_code',
            code: code,
            redirect_uri: HUBITAT_STATE_REDIRECT,
            client_id: OAUTH_CLIENT_ID,
            code_verifier: verifier,
        ]),
        timeout: 20,
    ]

    try {
        // One-off exchange; synchronous so the result can be shown to the user.
        httpPost(tokenParams) { resp ->
            Map body = resp.data instanceof Map ? resp.data : [:]
            if (resp.status == 200 && body.access_token && isHttps(body.ingest_url)) {
                state.sbToken = body.access_token
                state.ingestUrl = body.ingest_url
                state.connectedAt = new Date().format('yyyy-MM-dd HH:mm')
                state.remove('lastError')
                // A fresh Connect issues a token bound to this hub and app.
                state.remove('lockMgmtReconnectRequired')
                // A Connect or Reconnect may be to another organization:
                // control needs a Done again
                state.remove('lockControlOn')
                state.remove('deviceControlOn')
            } else {
                state.lastError = "Token exchange returned HTTP ${resp.status}"
            }
        }
    } catch (Exception e) {
        // Do not log the exception body; it may echo request data.
        state.lastError = "Token exchange failed: ${e.class.simpleName}"
        log.warn "SignalBricks token exchange failed: ${e.class.simpleName}"
    }

    if (state.sbToken && !state.lastError) {
        log.info 'Connected to SignalBricks'
        subscribeToEvents()
        subscribeToAppInfo()
        scheduleDailyCheckIn()
        // The first report after the first Connect counts as the install
        sendHubReport(state.lastReportAt ? 'updated' : 'installed')
        state.remove('activityRejected')
        runIn(ACTIVITY_AFTER_SAVE_SECONDS, 'activityCheckSoon', [overwrite: true])
        return renderPage(true, 'Connected', 'This hub is now connected to SignalBricks and sends its telemetry there.',
            'Reopen the app: it shows <b>Status: Connected</b>. You can close this window.')
    }
    return renderPage(false, 'Connection failed', "Could not complete the connection: ${escapeHtml(state.lastError ?: 'unknown error')}.")
}

// The page oauthCallback returns through Hubitat cloud (#44), styled like SignalBricks
// Integration's (#40): one self-contained response, inline CSS only. detailHtml and
// nextHtml must be escaped by the caller.
Map renderPage(boolean ok, String headline, String detailHtml,
        String nextHtml = 'Close this window, open the app and connect again from its <b>Connection</b> section.') {
    String title = escapeHtml("${APP_NAME}: ${headline}")
    String html = """<!DOCTYPE html><html lang="en"><head><meta charset="utf-8"><meta name="viewport" content="width=device-width, initial-scale=1">
<meta name="color-scheme" content="light dark"><meta name="referrer" content="no-referrer"><title>${title}</title>
<style>
:root{--bg:#f3f4f6;--card:#fff;--text:#111827;--muted:#4b5563;--border:#e5e7eb;--ok:#15803d;--err:#b91c1c;--on-mark:#fff;--link:#1d4ed8}
@media (prefers-color-scheme:dark){:root{--bg:#0b0f14;--card:#161b22;--text:#e6edf3;--muted:#9da7b3;--border:#30363d;--ok:#3fb950;--err:#f85149;--on-mark:#0b0f14;--link:#58a6ff}}
*{box-sizing:border-box}
body{margin:0;min-height:100vh;display:flex;align-items:center;justify-content:center;padding:16px;background:var(--bg);color:var(--text);font:16px/1.5 system-ui,-apple-system,"Segoe UI",Roboto,sans-serif}
main{width:100%;max-width:28rem;background:var(--card);border:1px solid var(--border);border-radius:12px;padding:24px;overflow-wrap:anywhere}
.app{margin:0 0 16px;color:var(--muted);font-size:14px}
h1{display:flex;align-items:center;gap:12px;margin:0 0 12px;font-size:22px;line-height:1.3}
.mark{flex:none;display:inline-flex;align-items:center;justify-content:center;width:32px;height:32px;border-radius:50%;color:var(--on-mark);font-size:18px;font-weight:700}
.ok .mark{background:var(--ok)}.err .mark{background:var(--err)}
p{margin:0 0 12px}
.btn{display:inline-block;margin-top:8px;padding:10px 16px;border:1px solid var(--border);border-radius:8px;background:transparent;color:var(--link);font:inherit;font-weight:600;cursor:pointer}
.btn:hover,.btn:focus{text-decoration:underline}
.hint{margin:16px 0 0;color:var(--muted);font-size:14px}
</style></head>
<body><main class="${ok ? 'ok' : 'err'}">
<p class="app">${escapeHtml(appNameAndVersion())}</p>
<h1><span class="mark" aria-hidden="true">${ok ? '&#10003;' : '!'}</span>${escapeHtml(headline)}</h1>
<p>${detailHtml}</p>
<p>${nextHtml}</p>
<button type="button" class="btn" onclick="window.close()">Close this window</button>
<p class="hint">If this window doesn't close, close it yourself and return to the app; it's still open in your other tab. Reopen or refresh it to see the new status.</p>
</main></body></html>"""
    return render(contentType: 'text/html', data: html, status: 200)
}

// --- Lock code management (#472) ---

// Tokens (ingestion and app access token) only ever go to an https URL.
Boolean isHttps(def url) {
    return url?.toString()?.startsWith('https://')
}

// Door code management took effect (on Done) and is still on
Boolean lockManagementActive() {
    return lockManagementEnabled == true && state.lockMgmtLastEnabled == true && state.sbToken
}

// True while SignalBricks may hold this app's endpoint: an enable was
// registered and no disable since. Hubs upgraded from 1.2.0 only have
// lockMgmtRegisteredAt.
Boolean lockMgmtPreviouslyRegistered() {
    if (state.lockMgmtRegistered != null) return state.lockMgmtRegistered == true
    return state.lockMgmtRegisteredAt != null
}

// Registers this app's cloud endpoint and access token with SignalBricks,
// authenticated with the ingestion token. The access token is sent only while
// some feature is on (`lockManagement`), with a flag per feature; with all off,
// the platform drops what it stored. A disable is sent only if an earlier
// registration may still be stored (#522).
// SECURITY: the body carries the app access token; never log it.
// Returns whether a registration was sent. A retry (#46) keeps its attempt count;
// any other registration starts a fresh retry sequence.
Boolean registerWithPlatform(Boolean enabledOverride = null, Boolean retry = false) {
    if (!retry) clearRegisterRetry()
    if (!state.sbToken || !isHttps(state.ingestUrl)) return false
    Boolean enabled = enabledOverride != null ? enabledOverride : endpointOn()
    if (!enabled && !lockMgmtPreviouslyRegistered()) return false
    if (enabled && !state.accessToken) ensureAccessToken()
    Map body = [
        cloudEndpointBase: getFullApiServerUrl(),
        appAccessToken: enabled ? state.accessToken : null,
        hubUid: getHubUID(),
        appId: app.id.toString(),
        version: APP_VERSION,
        hubFirmwareVersion: hubFirmwareVersion(),
        lockManagement: enabled,
        codeManagement: enabled && state.lockMgmtLastEnabled == true,
        lockControl: enabled && state.lockControlOn == true,
        deviceControl: enabled && state.deviceControlOn == true,
        capabilities: CAPABILITIES,
    ]
    // Left out when unknown; the platform then clears what it stored
    String local = localEndpointBase()
    if (local) body.localEndpointBase = local
    Map params = [
        uri: "${state.ingestUrl}/register",
        requestContentType: 'application/json',
        contentType: 'application/json',
        headers: [Authorization: "Bearer ${state.sbToken}"],
        body: JsonOutput.toJson(body),
        timeout: 15,
    ]
    asynchttpPost('registerCallback', params, [enabled: enabled, local: local])
    return true
}

// This app's local endpoint, `http://<hub IP>/apps/api/<appId>`, or null when
// the hub doesn't give a usable one.
String localEndpointBase() {
    try {
        String u = getFullLocalApiServerUrl()?.toString()
        return u && u.startsWith('http://') && u.length() <= 300 ? u : null
    } catch (Exception e) {
        return null
    }
}

// --- Registration retries (#46) ---
// A failed registration may leave SignalBricks with a token the app no longer
// accepts (after a Reconnect or a rotation), so failures that may pass are
// retried: timeout (408, how Hubitat reports an async timeout), rate limited
// (429), SignalBricks unavailable (5xx) or no answer. A retry re-sends the
// current settings. Never falls back to the old token: it is gone.
Boolean registerRetryable(Integer status) {
    return !status || status in [408, 429] || status >= 500
}

// The slow tail matters after an unattended token swap (an expired Reconnect
// window): SignalBricks must get the new token without anyone clicking Done.
void scheduleRegisterRetry() {
    Map prev = atomicState.registerRetry
    int attempt = ((prev?.attempt ?: 0) as int) + 1
    long since = prev?.since != null ? (prev.since as long) : now()
    int delay = attempt <= REGISTER_RETRY_SECONDS.size() ? REGISTER_RETRY_SECONDS[attempt - 1] : REGISTER_SLOW_RETRY_SECONDS
    if (attempt > REGISTER_RETRY_SECONDS.size() && now() + delay * 1000L > since + REGISTER_RETRY_WINDOW_MS) {
        atomicState.registerRetry = [attempt: attempt - 1, exhausted: true, since: since]
        unschedule('registerRetryRun')
        return
    }
    atomicState.registerRetry = [attempt: attempt, at: now() + delay * 1000L, since: since]
    runIn(delay, 'registerRetryRun', [overwrite: true])
}

// unschedule() removed a pending retry's timer; put it back for the time left
void registerRetryRearm() {
    Map r = atomicState.registerRetry
    // An in-flight retry is answered by registerCallback, which schedules the next one
    if (!r || r.exhausted || r.inFlight) return
    long left = (long) (((r.at as long) - now()) / 1000)
    runIn(Math.max(left, 5L), 'registerRetryRun', [overwrite: true])
}

void registerRetryRun() {
    Map r = atomicState.registerRetry
    if (!r || r.exhausted || r.inFlight) return
    atomicState.registerRetry = [attempt: r.attempt, inFlight: true, since: r.since]
    // Nothing to send any more (disconnected, or everything off and never registered)
    if (!registerWithPlatform(null, true)) clearRegisterRetry()
}

void clearRegisterRetry() {
    atomicState.remove('registerRetry')
    unschedule('registerRetryRun')
}

// The retry line for the app page, or null
String registerRetryStatus() {
    Map r = atomicState.registerRetry
    if (!r) return null
    int total = REGISTER_RETRY_SECONDS.size()
    if (r.exhausted) return "<b>Registration retries:</b> automatic retries failed for 24 hours; click Done to try again"
    Boolean slow = (r.attempt as int) > total
    String n = slow ? "retry ${r.attempt}" : "retry ${r.attempt} of ${total}"
    String tail = slow ? ' (every 30 minutes for 24 hours)' : ''
    if (r.inFlight) return "<b>Registration retries:</b> ${n} in progress${tail}"
    String when = new Date(r.at as long).format('HH:mm:ss', location?.timeZone ?: TimeZone.getDefault())
    return "<b>Registration retries:</b> ${n} at ${when} (hub time)${tail}"
}

// Hubitat platform version, sent with events and registration for the
// SignalBricks hub page. Null if unavailable.
String hubFirmwareVersion() {
    try {
        return location?.hub?.firmwareVersionString?.toString()
    } catch (Exception e) {
        return null
    }
}

// After an update that didn't run updated() (HPM), re-register so SignalBricks
// sees the new version: on the next event or scheduled check, only when
// registering is otherwise allowed, and at most every REREGISTER_INTERVAL_MS.
// With checkLocal (daily check-in, after a hub restart), also when the local
// endpoint differs from the one last registered while a feature is on (#91).
// Returns the backoff left in ms when only the backoff held it back, else 0.
long reregisterIfVersionChanged(Boolean checkLocal = false) {
    Boolean versionChanged = state.registeredVersion != APP_VERSION
    Boolean localChanged = checkLocal && endpointOn() && state.registeredLocalEndpoint != localEndpointBase()
    if (!versionChanged && !localChanged) return 0L
    if (!state.sbToken || !isHttps(state.ingestUrl)) return 0L
    if (!endpointOn() && !lockMgmtPreviouslyRegistered()) return 0L
    if (state.reregisterAttemptAt && now() - (state.reregisterAttemptAt as long) < REREGISTER_INTERVAL_MS) {
        return (state.reregisterAttemptAt as long) + REREGISTER_INTERVAL_MS - now()
    }
    state.reregisterAttemptAt = now()
    log.info(versionChanged ? "SignalBricks Telemetry: re-registering after update to ${appNameAndVersion()}" : 'SignalBricks Telemetry: re-registering, local endpoint changed')
    try {
        registerWithPlatform()
    } catch (Exception e) {
        // Only the class name: the request body carries the access token.
        log.warn "SignalBricks Telemetry: re-registration failed (${e.class.simpleName})"
    }
    return 0L
}

// Schedules dailyCheckIn at this hub's time of day, picked at random once and
// kept, so hubs don't all call SignalBricks at the same moment. Only while
// connected. Schedules survive later code updates.
void scheduleDailyCheckIn() {
    if (!state.sbToken || !isHttps(state.ingestUrl)) {
        unschedule('dailyCheckIn')
        unschedule('activityCheck')
        state.remove('activityScheduled')
        return
    }
    // atomicState: two first events running at once must not pick two times.
    if (atomicState.checkInSecond == null) {
        atomicState.checkInSecond = (CHECK_IN_WINDOW_START_SEC + new Random().nextInt(CHECK_IN_WINDOW_SEC)) % 86400
    }
    int t = atomicState.checkInSecond as int
    schedule("${t % 60} ${(t.intdiv(60)) % 60} ${t.intdiv(3600)} * * ?".toString(), 'dailyCheckIn')
    // Hourly device activity, half an hour off the check-in's minute
    schedule("${t % 60} ${((t.intdiv(60)) + 30) % 60} * * * ?".toString(), 'activityCheck')
    state.activityScheduled = APP_VERSION
}

String checkInTime() {
    if (atomicState.checkInSecond == null) return null
    int t = atomicState.checkInSecond as int
    return String.format('%02d:%02d', t.intdiv(3600), (t.intdiv(60)) % 60)
}

// Scheduled daily: re-registers if the version or local endpoint changed since
// the last registration (same guards and backoff as after an event), and sends the
// daily hub report (#692) whether or not anything changed.
void dailyCheckIn() {
    logDebug 'daily check-in'
    migrateSettings(true)
    reregisterIfVersionChanged(true)
    ensureAppInfoSubscription()
    if (state.activityScheduled != APP_VERSION) scheduleDailyCheckIn()
    sendHubReport('daily')
}

// --- Hub report (signalbricks/platform#692) ---
// Field names, types and limits follow the platform's docs/hub-reporting.md
// exactly. A field that can't be filled is left out. Counts only: never a
// code, code name, PIN, token or guest name.

// Booking apps announce themselves with a hub-local location event.
// Like everything for the hub report, it never throws: telemetry, registration
// and lock code management don't depend on it.
void subscribeToAppInfo() {
    try {
        subscribe(location, APP_INFO_EVENT, 'appInfoHandler')
        // A restart may bring a new IP address (#91)
        subscribe(location, 'systemStart', 'systemStartHandler')
        state.appInfoSubscribed = APP_VERSION
    } catch (Exception e) {
        log.warn "SignalBricks Telemetry: subscribing to app announcements failed (${e.class.simpleName})"
    }
}

// An HPM update runs no initialize(), so the first daily check-in or event
// with a new version subscribes (once; initialize() unsubscribes everything first).
// If re-subscribing the telemetry events fails, the flag stays unset so the
// next check-in or event tries again (hubitat#52).
void ensureAppInfoSubscription() {
    if (state.appInfoSubscribed == APP_VERSION) return
    try {
        unsubscribe()
        subscribeToEvents()
    } catch (Exception e) {
        log.warn "SignalBricks Telemetry: re-subscribing failed (${e.class.simpleName})"
        return
    }
    subscribeToAppInfo()
}

// Two minutes, so the hub's network is up before reading its address.
// Several restarts in a row collapse into one check.
void systemStartHandler(evt) {
    state.remove('localCheckRetries')
    runIn(120, 'localEndpointCheck', [overwrite: true])
}

// No address yet after a restart while one is registered: the hub may still be
// starting, so try again later rather than clear it on the platform. After the
// retries, the daily check-in takes over.
void localEndpointCheck() {
    if (!localEndpointBase() && state.registeredLocalEndpoint) {
        int n = (state.localCheckRetries ?: 0) as int
        if (n < LOCAL_CHECK_RETRIES) {
            state.localCheckRetries = n + 1
            runIn(LOCAL_CHECK_RETRY_SECONDS, 'localEndpointCheck', [overwrite: true])
        } else {
            state.remove('localCheckRetries')
        }
        return
    }
    state.remove('localCheckRetries')
    long wait = reregisterIfVersionChanged(true)
    // Held back by the re-register backoff: check again when it ends
    if (wait > 0) runIn(Math.max((long) (wait / 1000) + 1, 5L), 'localEndpointCheck', [overwrite: true])
}

void appInfoHandler(evt) {
    try {
        Map info = parseAppInfo(evt?.value)
        if (!info) return
        Map apps = atomicState.appInfos ?: [:]
        Map prev = apps[info.appId]
        Map seen = info + [lastSeenAt: now()]
        apps[info.appId] = seen
        atomicState.appInfos = pruneAppInfos(apps)
        logDebug "app info from ${info.name ?: 'an app'} ${info.version ?: ''} (app ${info.appId})"
        // A new or changed app goes out shortly, not only with the next daily report
        Map prevInfo = prev ? prev.findAll { k, v -> k != 'lastSeenAt' } : null
        if (prevInfo != info && state.sbToken && isHttps(state.ingestUrl)) {
            runIn(APP_INFO_REPORT_DELAY_SECONDS, 'sendAppInfoReport', [overwrite: true])
        }
    } catch (Exception e) {
        log.warn "SignalBricks Telemetry: app announcement not recorded (${e.class.simpleName})"
    }
}

void sendAppInfoReport() {
    sendHubReport('updated')
}

// Only the contract keys, each only with the type and range the platform
// accepts; anything else in the event is dropped. Null without an appId.
Map parseAppInfo(def value) {
    def v
    try {
        v = value instanceof Map ? value : parseJson(value?.toString())
    } catch (Exception e) {
        return null
    }
    if (!(v instanceof Map)) return null
    String appId = (v.appId instanceof String || v.appId instanceof Number) ? reportString(v.appId, 32) : null
    if (!appId) return null
    Map out = [:]
    Integer schemaVersion = reportInt(v.schemaVersion, 1, 1000)
    if (schemaVersion != null) out.schemaVersion = schemaVersion
    out.appId = appId
    String name = v.name instanceof String ? reportString(v.name, 64) : null
    if (name) out.name = name
    String version = v.version instanceof String ? reportString(v.version, 32) : null
    if (version) out.version = version
    Integer minCodePosition = reportInt(v.minCodePosition, 0, MAX_SLOT)
    if (minCodePosition != null) out.minCodePosition = minCodePosition
    if (v.codeNamePrefix instanceof String && v.codeNamePrefix.length() <= 16) out.codeNamePrefix = v.codeNamePrefix
    if (v.previousCodeNamePrefix instanceof String && v.previousCodeNamePrefix.length() <= 16) out.previousCodeNamePrefix = v.previousCodeNamePrefix
    if (v.manageDoorCodes instanceof Boolean) out.manageDoorCodes = v.manageDoorCodes
    return out
}

// A trimmed, non-empty string of at most max characters, or null
String reportString(def v, int max) {
    String s = v?.toString()?.trim()
    return s && s.length() <= max ? s : null
}

// A whole JSON number in min..max, or null (strings and booleans don't count)
Integer reportInt(def v, int min, int max) {
    if (!(v instanceof Number) || v instanceof Boolean) return null
    try {
        BigDecimal d = new BigDecimal(v.toString())
        if (d.stripTrailingZeros().scale() > 0) return null
        int n = d.intValueExact()
        return n >= min && n <= max ? n : null
    } catch (Exception e) {
        return null
    }
}

// Drops apps not seen for 7 days, and keeps the most recently seen 20
Map pruneAppInfos(Map apps) {
    long cutoff = now() - APP_INFO_MAX_AGE_MS
    List kept = apps.values().findAll { it instanceof Map && it.lastSeenAt != null && (it.lastSeenAt as long) >= cutoff }
        .sort { -(it.lastSeenAt as long) }
        .take(MAX_REPORT_APPS)
    return kept.collectEntries { [(it.appId.toString()): it] }
}

// A device attribute coerced to a number ("85", 85, "250.0"), or null
BigDecimal reportNumber(def v) {
    if (v == null) return null
    try {
        return new BigDecimal(v.toString().trim())
    } catch (Exception e) {
        return null
    }
}

// Number of slots in the lock's lockCodes, which may be encrypted. The
// decrypted map holds codes: only its size leaves this method.
Integer occupiedSlotCount(lock) {
    try {
        String raw = lock.currentValue('lockCodes')?.toString()
        if (!raw) return null
        raw = raw.trim()
        // Plain JSON is never passed to decrypt(); anything else must decrypt.
        // A JSON array or string is not a slot map.
        if (raw.startsWith('[') || raw.startsWith('"')) return null
        String json = raw.startsWith('{') ? raw : decrypt(raw)
        def parsed = parseJson(json)
        return parsed instanceof Map ? parsed.size() : null
    } catch (Exception e) {
        return null
    }
}

Map reportLock(lock) {
    Map l = [deviceId: lock.id.toString()]
    String name = lock.displayName?.toString()?.trim()
    if (name) l.name = name.take(REPORT_NAME_MAX)
    BigDecimal battery = reportNumber(lock.currentValue('battery'))
    if (battery != null) l.battery = battery
    String lockState = lock.currentValue('lock')?.toString()?.trim()?.toLowerCase()
    if (lockState != null) {
        if (REPORT_LOCK_STATES.contains(lockState)) l.lock = lockState
        // Exactly the lock attribute; nothing else is inferred
        l.jammed = lockState == 'jammed'
    }
    Integer maxCodes = parseIntLoose(lock.currentValue('maxCodes'))
    if (maxCodes != null) l.maxCodes = maxCodes
    Integer codeLength = parseIntLoose(lock.currentValue('codeLength'))
    if (codeLength != null) l.codeLength = codeLength
    try {
        String driver = lock.typeName?.toString()?.trim()
        if (driver) l.driver = driver.take(REPORT_NAME_MAX)
    } catch (Exception e) {
        // left out
    }
    Integer occupied = occupiedSlotCount(lock)
    if (occupied != null) l.occupiedSlots = occupied
    return l
}

// Every lock selected in the app, once, flagged managed and code lock as
// codeLockDevices() decides
List reportLocks() {
    Set managedIds = managedLockDevices().collect { it.id.toString() } as Set
    return allLocks().take(MAX_REPORT_LOCKS).collect { lock ->
        String id = lock.id.toString()
        Map l
        try {
            l = reportLock(lock)
        } catch (Exception e) {
            // One unreadable device doesn't hold up the report
            l = [deviceId: id]
        }
        l.managed = managedIds.contains(id)
        try {
            l.codeLock = l.managed && lock.hasCapability('LockCodes') == true
        } catch (Exception e) {
            // left out
        }
        return l
    }
}

// The attributes subscribeToEvents() subscribes to, by device id: [device, attrs]
Map subscribedAttributes() {
    Map out = [:]
    def add = { devs, Collection attrs ->
        (devs ?: []).each { d ->
            String id = d.id.toString()
            if (!out[id]) out[id] = [device: d, attrs: [] as Set]
            out[id].attrs.addAll(attrs)
        }
    }
    add(allLocks(), ['lock', 'lastCodeName', 'battery'])
    add(contactSensors, ['contact', 'battery'])
    add(temperatureSensors, ['temperature', 'battery'])
    add(humiditySensors, ['humidity', 'battery'])
    controlledDevices().values().each { Map c -> add([c.device], c.caps.collectMany { CONTROL_ATTRIBUTES[it] } + ['battery']) }
    return out
}

// One devices[] entry: the device's allow-listed, subscribed attributes, or
// null when it has no last activity or none of them has a value
Map deviceState(d, Collection subscribed) {
    Long last = d.getLastActivity()?.getTime()
    if (last == null) return null
    Map attrs = [:]
    DEVICE_STATE_ATTRS.each { String name, kind ->
        if (!subscribed.contains(name) || !d.hasAttribute(name)) return
        def v = d.currentValue(name)
        if (v == null) return
        if (kind == 'number') {
            BigDecimal n = reportNumber(v)
            if (n != null) attrs[name] = n
        } else {
            // Only the platform's words; anything else is left out
            String word = v.toString().trim()
            if (kind.contains(word.toLowerCase())) attrs[name] = word
        }
    }
    return attrs ? [deviceId: d.id.toString(), lastActivity: last, attributes: attrs] : null
}

// Up to 200 device states, by device id. A failure leaves them all out; the
// rest of the report is still sent.
List reportDevices() {
    try {
        return deviceStates()
    } catch (Exception e) {
        log.warn "SignalBricks Telemetry: device states left out of the hub report (${e.class.simpleName})"
        return []
    }
}

List deviceStates() {
    Map subs = subscribedAttributes()
    List ids = subs.keySet().findAll { it ==~ /[0-9]{1,20}/ }.sort { a, b -> a.length() <=> b.length() ?: a <=> b }
    List out = []
    for (String id in ids) {
        if (out.size() >= MAX_REPORT_DEVICES) break
        try {
            Map e = deviceState(subs[id].device, subs[id].attrs)
            if (e) out << e
        } catch (Exception e) {
            // One unreadable device doesn't hold up the report
        }
    }
    return out
}

Map reportHub() {
    Map hub = [:]
    String firmware = hubFirmwareVersion()
    if (firmware) hub.firmwareVersion = firmware
    try {
        BigDecimal uptime = reportNumber(location?.hub?.uptime)
        if (uptime != null && uptime >= 0) hub.uptimeSec = uptime.longValue()
    } catch (Exception e) {
        // left out
    }
    try {
        String tz = location?.timeZone?.ID
        if (tz) hub.timeZone = tz
    } catch (Exception e) {
        // left out
    }
    return hub
}

Map buildHubReport(String reason) {
    Map apps = pruneAppInfos(atomicState.appInfos ?: [:])
    return [
        schemaVersion: REPORT_SCHEMA_VERSION,
        sentAt: now(),
        reason: reason,
        // The ceiling only applies while door code management is on
        telemetry: lockManagementEnabled == true && state.lockMgmtLastEnabled == true ? [version: APP_VERSION, maxManagedSlot: managedCeiling()] : [version: APP_VERSION],
        apps: apps.values().collect { it },
        hub: reportHub(),
        locks: reportLocks(),
    ]
}

// The device states that keep a report of `size` bytes (with an empty
// devices[]) under REPORT_MAX_BYTES, in order: one that doesn't fit is skipped
List devicesThatFit(List devices, int size) {
    List kept = []
    for (Map d in devices) {
        int add = utf8Length(JsonOutput.toJson(d)) + (kept ? 1 : 0)
        if (size + add > REPORT_MAX_BYTES) continue
        kept << d
        size += add
    }
    return kept
}

int utf8Length(String s) {
    return s.getBytes('UTF-8').length
}

// The report as JSON, under REPORT_MAX_BYTES: locks are left out from the end
// if needed, then device states are added while they fit
String hubReportBody(String reason) {
    Map report = buildHubReport(reason)
    int size = utf8Length(JsonOutput.toJson(report))
    if (size > REPORT_MAX_BYTES) {
        List all = report.locks
        int keep = all.size()
        while (keep > 0 && size > REPORT_MAX_BYTES) {
            keep--
            size -= utf8Length(JsonOutput.toJson(all[keep])) + 1
        }
        report.locks = all.take(keep)
        log.warn "SignalBricks Telemetry: hub report too large, sending ${keep} of ${all.size()} locks"
    }
    List devices = reportDevices()
    if (!devices) return JsonOutput.toJson(report)
    report.devices = []
    report.devices = devicesThatFit(devices, utf8Length(JsonOutput.toJson(report)))
    if (report.devices.size() < devices.size()) log.warn "SignalBricks Telemetry: hub report too large, sending ${report.devices.size()} of ${devices.size()} device states"
    if (!report.devices) report.remove('devices')
    return JsonOutput.toJson(report)
}

// Posts the hub report with the ingestion token. Returns whether it was sent.
// A retry keeps its attempt count; any other report starts afresh.
Boolean sendHubReport(String reason, Boolean retry = false) {
    if (!retry) clearReportRetry()
    if (!state.sbToken || !isHttps(state.ingestUrl)) return false
    String body
    try {
        body = hubReportBody(reason)
    } catch (Exception e) {
        log.warn "SignalBricks Telemetry: could not build the hub report (${e.class.simpleName})"
        return false
    }
    Map params = [
        uri: "${state.ingestUrl}/report",
        requestContentType: 'application/json',
        contentType: 'application/json',
        headers: [Authorization: "Bearer ${state.sbToken}"],
        body: body,
        timeout: 15,
    ]
    try {
        asynchttpPost('reportCallback', params, [reason: reason])
    } catch (Exception e) {
        // Only the class name: the request carries the ingestion token.
        log.warn "SignalBricks Telemetry: failed to send the hub report (${e.class.simpleName})"
        return false
    }
    return true
}

// After an update through HPM (no Done), report the new version on the next
// event, at most every REREGISTER_INTERVAL_MS until it is accepted.
void reportIfVersionChanged() {
    if (state.reportedVersion == APP_VERSION) return
    if (!state.sbToken || !isHttps(state.ingestUrl)) return
    if (state.reportAttemptAt && now() - (state.reportAttemptAt as long) < REREGISTER_INTERVAL_MS) return
    state.reportAttemptAt = now()
    ensureAppInfoSubscription()
    sendHubReport('updated')
}

void reportCallback(resp, Map data) {
    if (resp.hasError()) {
        int status = resp.getStatus()
        // The status only: never the request, which carries the ingestion token
        log.warn "SignalBricks Telemetry: hub report not accepted (HTTP ${status})"
        state.lastReportError = "${new Date().format('yyyy-MM-dd HH:mm')} HTTP ${status}"
        if (state.sbToken && registerRetryable(status)) {
            scheduleReportRetry(data?.reason?.toString())
        } else {
            clearReportRetry()
            // A 4xx won't pass by resending: the HPM-update path stops until the next version
            if (status >= 400 && status < 500) state.reportedVersion = APP_VERSION
        }
        return
    }
    clearReportRetry()
    state.remove('lastReportError')
    state.lastReportAt = now()
    state.reportedVersion = APP_VERSION
    logDebug "hub report sent (${data?.reason})"
}

// A report that failed for a reason that may pass (no answer, timeout, 429,
// 5xx) is retried after about 30 s, 2 min and 5 min, like a registration;
// after that the next daily report follows.
void scheduleReportRetry(String reason) {
    Map prev = atomicState.reportRetry
    int attempt = ((prev?.attempt ?: 0) as int) + 1
    if (attempt > REGISTER_RETRY_SECONDS.size()) {
        clearReportRetry()
        return
    }
    int delay = REGISTER_RETRY_SECONDS[attempt - 1]
    atomicState.reportRetry = [attempt: attempt, at: now() + delay * 1000L, reason: reason ?: 'daily']
    runIn(delay, 'reportRetryRun', [overwrite: true])
}

// unschedule() removed a pending retry's timer; put it back for the time left
void reportRetryRearm() {
    Map r = atomicState.reportRetry
    if (!r || r.inFlight) return
    long left = (long) (((r.at as long) - now()) / 1000)
    runIn(Math.max(left, 5L), 'reportRetryRun', [overwrite: true])
}

void reportRetryRun() {
    Map r = atomicState.reportRetry
    if (!r || r.inFlight) return
    atomicState.reportRetry = [attempt: r.attempt, inFlight: true, reason: r.reason]
    if (!sendHubReport(r.reason?.toString() ?: 'daily', true)) clearReportRetry()
}

void clearReportRetry() {
    atomicState.remove('reportRetry')
    unschedule('reportRetryRun')
}

// The report line for the app page, or null
String reportStatus() {
    List parts = []
    if (state.lastReportAt) {
        parts << "last sent ${new Date(state.lastReportAt as long).format('yyyy-MM-dd HH:mm', location?.timeZone ?: TimeZone.getDefault())}"
    }
    if (state.lastReportError) parts << "last error ${escapeHtml(state.lastReportError.toString())}"
    Map r = atomicState.reportRetry
    if (r) parts << "retry ${r.attempt} of ${REGISTER_RETRY_SECONDS.size()}${r.inFlight ? ' in progress' : ''}"
    return parts ? "<small><b>Hub report:</b> ${parts.join('; ')}</small>" : null
}

// --- Device activity (1.10.0) ---
// Hourly: each subscribed device's last activity on the hub, so SignalBricks
// can tell when one stops responding. Ids, epoch ms and `polled` only.

// A device's last activity in ms, or null when the hub doesn't give it
Long lastActivityMs(d) {
    def last = d.getLastActivity()
    return last instanceof Date ? last.time : (last instanceof Number ? last.longValue() : null)
}

// Locks picked under Locks with the Lock capability: never keypads from the
// pre-1.8.0 list (sleepy battery devices that can't answer a check)
List quietLocks() {
    return ((locks ?: []) as List).unique { it.id.toString() }.findAll { d ->
        try {
            return d.hasCapability('Lock') == true
        } catch (Exception e) {
            return false
        }
    }
}

// Those locks the app can check when quiet: they have ping or refresh
Boolean quietCheckable(d) {
    return hasDeviceCommand(d, 'ping') || hasDeviceCommand(d, 'refresh')
}

// The activity entries: up to 200, by device id. A device that can't be read is skipped.
List activityDevices() {
    Map subs = subscribedAttributes()
    Set lockIds = quietLocks().collect { it.id.toString() } as Set
    List ids = subs.keySet().findAll { it ==~ /[0-9]{1,20}/ }.sort { a, b -> a.length() <=> b.length() ?: a <=> b }
    List out = []
    for (String id in ids) {
        if (out.size() >= MAX_REPORT_DEVICES) break
        try {
            def d = subs[id].device
            Long last = lastActivityMs(d)
            if (last == null) continue
            Map e = [deviceId: id, lastActivity: last]
            if (lockIds.contains(id) && quietCheckable(d)) e.polled = true
            out << e
        } catch (Exception e) {
            // One unreadable device doesn't hold up the others
        }
    }
    return out
}

// Scheduled hourly (and shortly after install and Done): checks quiet locks, then posts the activity
// One post shortly after install, Done or Connect. Its own handler: a runIn on
// activityCheck would replace the hourly schedule on it.
void activityCheckSoon() {
    activityCheck()
}

void activityCheck() {
    if (!state.sbToken || !isHttps(state.ingestUrl)) return
    try {
        // SignalBricks refused the last post (token or hub gone): no lock checks until it accepts one
        if (state.activityRejected) atomicState.quietLockQueue = []
        else queueQuietLocks()
    } catch (Exception e) {
        log.warn "SignalBricks Telemetry: quiet lock check skipped (${e.class.simpleName})"
    }
    sendActivity()
}

// Posts the device activity. Not retried: the next hour's post replaces it.
Boolean sendActivity() {
    if (!state.sbToken || !isHttps(state.ingestUrl)) return false
    String body
    try {
        body = JsonOutput.toJson([schemaVersion: REPORT_SCHEMA_VERSION, sentAt: now(), devices: activityDevices()])
    } catch (Exception e) {
        log.warn "SignalBricks Telemetry: could not build the device activity (${e.class.simpleName})"
        return false
    }
    Map params = [
        uri: "${state.ingestUrl}/activity",
        requestContentType: 'application/json',
        contentType: 'application/json',
        headers: [Authorization: "Bearer ${state.sbToken}"],
        body: body,
        timeout: 15,
    ]
    try {
        asynchttpPost('activityCallback', params, [:])
    } catch (Exception e) {
        // Only the class name: the request carries the ingestion token.
        log.warn "SignalBricks Telemetry: failed to send the device activity (${e.class.simpleName})"
        return false
    }
    return true
}

void activityCallback(resp, Map data) {
    if (resp.hasError()) {
        int status = resp.getStatus()
        String msg = status == 401 ? 'SignalBricks rejected the token. Reconnect to SignalBricks.' : "HTTP ${status}"
        log.warn "SignalBricks Telemetry: device activity not accepted: ${msg}"
        state.lastActivityError = "${new Date().format('yyyy-MM-dd HH:mm')} ${msg}"
        // Rejected for good (token revoked, hub deleted): stop checking locks until a post is accepted
        if (status in [401, 403, 404]) {
            state.activityRejected = status
            atomicState.quietLockQueue = []
        }
        return
    }
    state.remove('activityRejected')
    state.remove('lastActivityError')
    state.lastActivityAt = now()
    logDebug 'device activity sent'
}

// The device activity line for the app page, or null
String activityStatus() {
    List parts = []
    if (state.lastActivityAt) {
        parts << "last sent ${new Date(state.lastActivityAt as long).format('yyyy-MM-dd HH:mm', location?.timeZone ?: TimeZone.getDefault())}"
    }
    if (state.lastActivityError) parts << "last error ${escapeHtml(state.lastActivityError.toString())}"
    return parts ? "<small><b>Device activity:</b> ${parts.join('; ')}</small>" : null
}

// Queues each checkable lock quiet for QUIET_LOCK_CHECK_MS and not checked
// within it; the queue is worked one lock every QUIET_LOCK_CHECK_GAP_SECONDS
void queueQuietLocks() {
    List lockList = quietLocks()
    Set selected = lockList.collect { it.id.toString() } as Set
    Map checks = ((atomicState.quietLockChecks ?: [:]) as Map).findAll { k, v -> selected.contains(k.toString()) }
    List queue = ((atomicState.quietLockQueue ?: []) as List).findAll { selected.contains(it.toString()) }
    // A queue still being worked keeps its timer (and its 20 s gap)
    Boolean running = !queue.isEmpty()
    long t = now()
    int added = 0
    lockList.each { d ->
        try {
            String id = d.id.toString()
            if (queue.contains(id) || !quietCheckable(d)) return
            Long last = lastActivityMs(d)
            if (last != null && t - last < QUIET_LOCK_CHECK_MS) return
            if (checks[id] != null && t - (checks[id] as long) < QUIET_LOCK_CHECK_MS) return
            checks[id] = t
            queue << id
            added++
        } catch (Exception e) {
            // One unreadable lock doesn't hold up the others
        }
    }
    atomicState.quietLockChecks = checks
    atomicState.quietLockQueue = queue
    if (added) {
        log.info "SignalBricks Telemetry: checking ${added} quiet lock(s)"
        // A running queue's next check stays at least 20 s away (re-arming never shortens the gap)
        runIn(running ? QUIET_LOCK_CHECK_GAP_SECONDS : 1, 'quietLockCheckNext', [overwrite: true])
    }
}

// Checks the next queued lock: ping when it has one, else refresh
void quietLockCheckNext() {
    List queue = ((atomicState.quietLockQueue ?: []) as List).collect { it.toString() }
    if (!queue) return
    // Disconnected, or SignalBricks refused the last post: drop the queue
    if (!state.sbToken || !isHttps(state.ingestUrl) || state.activityRejected) {
        atomicState.quietLockQueue = []
        return
    }
    String id = queue.remove(0)
    atomicState.quietLockQueue = queue
    def d = quietLocks().find { it.id.toString() == id }
    if (d) {
        try {
            if (hasDeviceCommand(d, 'ping')) d.ping()
            else if (hasDeviceCommand(d, 'refresh')) d.refresh()
        } catch (Exception e) {
            log.warn "SignalBricks Telemetry: quiet lock check failed for device ${id} (${e.class.simpleName})"
        }
    }
    if (queue) runIn(QUIET_LOCK_CHECK_GAP_SECONDS, 'quietLockCheckNext', [overwrite: true])
}

// unschedule() removed the queue's timer; carry on with it
void quietLockCheckRearm() {
    if (atomicState.quietLockQueue) runIn(QUIET_LOCK_CHECK_GAP_SECONDS, 'quietLockCheckNext', [overwrite: true])
}

void registerCallback(resp, Map data) {
    Boolean failed = resp.hasError()
    int status = resp.getStatus()
    Map reply = [:]
    try {
        def parsed = parseJson((failed ? resp.getErrorData() : resp.getData()) ?: '{}')
        if (parsed instanceof Map) reply = parsed
    } catch (Exception e) {
        // Unparseable body: handled by status alone.
    }
    // The token can't register lock management (connected before
    // signalbricks/platform#505). Only a reconnect fixes that, so say so and
    // don't retry; a disable answered this way changed nothing on the platform.
    if ((failed && status == 403 && reply.code == 'TOKEN_NOT_BOUND_TO_APP') || (!failed && reply.reconnect_required == true)) {
        clearRegisterRetry()
        if (!state.lockMgmtReconnectRequired) log.warn "SignalBricks Telemetry: ${RECONNECT_MESSAGE}"
        state.lockMgmtReconnectRequired = true
        state.remove('lockMgmtRegisterError')
        state.registeredVersion = APP_VERSION
        state.registeredLocalEndpoint = data?.local
        return
    }
    if (failed) {
        String msg = status == 401 ? 'SignalBricks rejected the token. Reconnect to SignalBricks.' : "HTTP ${status}"
        log.warn "SignalBricks Telemetry: lock management registration failed: ${msg}"
        state.lockMgmtRegisterError = "${new Date().format('yyyy-MM-dd HH:mm')} ${msg}"
        if (state.sbToken && registerRetryable(status)) scheduleRegisterRetry()
        else clearRegisterRetry()
        return
    }
    clearRegisterRetry()
    state.remove('lockMgmtRegisterError')
    state.remove('lockMgmtReconnectRequired')
    state.registeredVersion = APP_VERSION
    state.registeredLocalEndpoint = data?.local
    // Whether SignalBricks kept the local endpoint; null from older platforms
    state.lockMgmtLocalEndpoint = reply.local_endpoint instanceof Boolean ? reply.local_endpoint : null
    state.lockMgmtRegistered = data?.enabled == true
    state.lockMgmtRegisteredAt = new Date().format('yyyy-MM-dd HH:mm')
    log.info "SignalBricks Telemetry: registered ${appNameAndVersion()} with SignalBricks (${data?.enabled ? 'on' : 'off'})"
}

Map jsonResponse(def data, int status = 200) {
    return render(contentType: 'application/json', data: JsonOutput.toJson(data), status: status)
}

Map notEnabled() {
    return jsonResponse([error: 'not_found'], 404)
}

// A managed lock that holds codes (#80), or null
def findCodeLock(lockId) {
    return codeLockDevices().find { it.id.toString() == lockId?.toString() }
}

Integer parseSlot(def raw) {
    String s = raw?.toString()
    if (!(s ==~ /\d{1,4}/)) return null
    Integer n = s.toInteger()
    return (n >= 1 && n <= MAX_SLOT) ? n : null
}

// 250, "250" or "250.0" -> 250; anything else (fractions, text) -> null.
Integer parseIntLoose(def v) {
    if (v == null) return null
    try {
        BigDecimal d = new BigDecimal(v.toString().trim())
        return d.stripTrailingZeros().scale() <= 0 ? d.intValueExact() : null
    } catch (Exception e) {
        return null
    }
}

// Hub-local ceiling for admin + managed slots. Set only in the app UI, never
// via the API, so a token holder can't widen the ranges into booking slots.
Integer managedCeiling() {
    Integer n = parseIntLoose(maxManagedSlot)
    return (n != null && n >= 1 && n <= MAX_SLOT) ? n : DEFAULT_MAX_MANAGED_SLOT
}

// Range {from, to} with 1 <= from <= to <= MAX_SLOT, or null if invalid.
Map parseRange(def raw) {
    if (!(raw instanceof Map)) return null
    Integer from = parseSlot(raw.from)
    Integer to = parseSlot(raw.to)
    if (from == null || to == null || from > to) return null
    return [from: from, to: to]
}

Boolean rangesOverlap(Map a, Map b) {
    return a.from <= b.to && b.from <= a.to
}

// Booking codes from the SignalBricks Integration / OwnerRez apps: an
// upper-case "ORB" followed by a digit anywhere in the name, case-sensitive
// (signalbricks/platform#581). Covers every prefix with or without a space,
// e.g. "ORB123-Guest", "GT:ORB123-Guest", "G:ORB1-Guest", "GT: ORB123-Guest",
// and the idAtEnd forms "Guest-ORB123" and "Guest -ORB123". It is also the
// rule signalbricksIntegration uses to claim codes (helperOnlySbCodes), so a
// name SignalBricks writes must never match it either. Ordinary words such as
// "Forbes", "Orbit" or "Corbin" don't match. The platform mirrors this rule.
@Field static final java.util.regex.Pattern BOOKING_NAME = ~/ORB\d/

Boolean isBookingName(String name) {
    return name != null && BOOKING_NAME.matcher(name).find()
}

// The stricter booking rule for registered slots and full lock control
// (signalbricks/platform#684), mirrored by the platform's isBookingSlotName:
// "orb" followed by a digit in any case, an upper-case "ORB" at the start of a
// word (the pre-1.3.4 guard), or a name starting with the booking apps' G:,
// GT: or GO: prefix (any case, spaces allowed before the colon). An unnamed slot
// isn't a booking name, but it can never be registered (it could be a booking
// code on a driver that drops names), so it is never reached either.
@Field static final java.util.regex.Pattern STRICT_BOOKING_NAME = ~/(?i:orb\d)|(^|[\s-])ORB|^\s*(?i:g[to]?)\s*:/
@Field static final java.util.regex.Pattern CLASS_PREFIX_NAME = ~/^\s*(?i:sb[am])\s*:/

Boolean isStrictBookingName(String name) {
    return name != null && STRICT_BOOKING_NAME.matcher(name).find()
}

// A lock driver's placeholder name ("Code 14", "Code14", "User #3", a bare
// number, or none), as SignalBricks reads one (looksLikePlaceholderName).
// Any unnamed code can show it, so it never says whose code a slot holds.
// Spaces are JavaScript's \s (escaped, so this source stays ASCII), so both read a name the same way.
@Field static final java.util.regex.Pattern PLACEHOLDER_NAME = ~/(?i)^[\t\n\x0B\f\r \xA0\x{1680}\x{2000}-\x{200A}\x{2028}\x{2029}\x{202F}\x{205F}\x{3000}\x{FEFF}]*(?:(?:user[\t\n\x0B\f\r \xA0\x{1680}\x{2000}-\x{200A}\x{2028}\x{2029}\x{202F}\x{205F}\x{3000}\x{FEFF}]*)?code|user|slot|pin|position|lock[\t\n\x0B\f\r \xA0\x{1680}\x{2000}-\x{200A}\x{2028}\x{2029}\x{202F}\x{205F}\x{3000}\x{FEFF}]*code)?[\t\n\x0B\f\r \xA0\x{1680}\x{2000}-\x{200A}\x{2028}\x{2029}\x{202F}\x{205F}\x{3000}\x{FEFF}]*(?:#|no\.?)?[\t\n\x0B\f\r \xA0\x{1680}\x{2000}-\x{200A}\x{2028}\x{2029}\x{202F}\x{205F}\x{3000}\x{FEFF}]*\d+[\t\n\x0B\f\r \xA0\x{1680}\x{2000}-\x{200A}\x{2028}\x{2029}\x{202F}\x{205F}\x{3000}\x{FEFF}]*$/
@Field static final java.util.regex.Pattern BLANK_NAME = ~/[\t\n\x0B\f\r \xA0\x{1680}\x{2000}-\x{200A}\x{2028}\x{2029}\x{202F}\x{205F}\x{3000}\x{FEFF}]*/

Boolean isPlaceholderName(String name) {
    return name == null || BLANK_NAME.matcher(name).matches() || PLACEHOLDER_NAME.matcher(name).matches()
}

// Both rules. Every path that protects an existing code, and every name
// SignalBricks writes, uses this (some drivers report names lower-cased).
Boolean isAnyBookingName(String name) {
    return isBookingName(name) || isStrictBookingName(name)
}

// A name the hub may hold as a registered slot's `name` (what the lock shows):
// 1-64 printable ASCII without surrounding spaces, never a booking name.
// Null when acceptable.
String registeredNameError(def raw) {
    if (!(raw instanceof String)) return 'must be a string'
    String name = raw
    if (!name || name.length() > MAX_NAME_LENGTH || !(name ==~ /[\x20-\x7E]+/) || name != name.trim()) {
        return "must be 1-${MAX_NAME_LENGTH} printable ASCII characters without leading or trailing spaces"
    }
    if (isAnyBookingName(name)) return 'looks like a booking code name'
    return null
}

// A custom name SignalBricks writes (a `pendingName`): a registered name that
// also doesn't start with SBA:/SBM: (those keep the class-range rules).
String customNameError(def raw) {
    String err = registeredNameError(raw)
    if (err) return err
    if (CLASS_PREFIX_NAME.matcher(raw).find()) return 'must not start with SBA: or SBM:'
    return null
}

// Validates a /lockConfig body. Returns [config: Map] or [error: String].
//   { admin: {from, to}, managed: {from, to},
//     locks: { "<lockId>": { admin?: {from, to}, managed?: {from, to}, adopted?: [slot, ...],
//                            registered?: [{slot, name, pendingName?}], fullControl?: bool }
//              | { surveyOnly: true } } }
// `registered` and `fullControl` (#684) are kept only when given, so a config
// without them is stored exactly as before.
// A surveyOnly lock (#532) is listed for reading only (/slots, /fingerprints):
// every write, delete, reveal and retry on it is refused.
// Ranges must stay within the hub-local ceiling. Adopted slots above it are
// stored but stay refused until the operator approves them in the app UI.
Map validateLockConfig(def body) {
    if (!(body instanceof Map)) return [error: 'body must be a JSON object']
    Integer ceiling = managedCeiling()
    Map admin = parseRange(body.admin)
    Map managed = parseRange(body.managed)
    if (!admin || !managed) return [error: 'admin and managed must be {from, to} slot ranges']
    if (rangesOverlap(admin, managed)) return [error: 'admin and managed ranges overlap']
    if (admin.to > ceiling || managed.to > ceiling) return [error: "admin and managed ranges must stay within slots 1-${ceiling} (the hub's ceiling, set in the app)"]
    Map locksOut = [:]
    def locksIn = body.locks ?: [:]
    if (!(locksIn instanceof Map)) return [error: 'locks must be an object keyed by lock id']
    for (entry in locksIn) {
        String lockId = entry.key.toString()
        if (!findCodeLock(lockId)) return [error: "lock ${lockId} is not selected in the app"]
        def v = entry.value
        if (!(v instanceof Map)) return [error: "lock ${lockId}: must be an object"]
        if (v.containsKey('surveyOnly')) {
            if (!(v.surveyOnly instanceof Boolean)) return [error: "lock ${lockId}: surveyOnly must be true or false"]
            if (v.surveyOnly) {
                if (v.keySet().any { it != 'surveyOnly' }) return [error: "lock ${lockId}: surveyOnly can't be combined with admin, managed or adopted"]
                locksOut[lockId] = [surveyOnly: true]
                continue
            }
        }
        Map lockAdmin = v.admin != null ? parseRange(v.admin) : admin
        Map lockManaged = v.managed != null ? parseRange(v.managed) : managed
        if (!lockAdmin || !lockManaged) return [error: "lock ${lockId}: invalid admin or managed range"]
        if (rangesOverlap(lockAdmin, lockManaged)) return [error: "lock ${lockId}: admin and managed ranges overlap"]
        if (lockAdmin.to > ceiling || lockManaged.to > ceiling) return [error: "lock ${lockId}: ranges must stay within slots 1-${ceiling}"]
        def adoptedIn = v.adopted ?: []
        if (!(adoptedIn instanceof List) || adoptedIn.size() > MAX_ADOPTED_PER_LOCK) {
            return [error: "lock ${lockId}: adopted must be a list of at most ${MAX_ADOPTED_PER_LOCK} slots"]
        }
        List adopted = adoptedIn.collect { parseSlot(it) }
        if (adopted.any { it == null }) return [error: "lock ${lockId}: adopted slots must be integers 1-${MAX_SLOT}"]
        Map out = [adopted: adopted.unique().sort()]
        if (v.admin != null) out.admin = lockAdmin
        if (v.managed != null) out.managed = lockManaged
        Map reg = parseRegistered(lockId, v.registered, out.adopted)
        if (reg.error) return [error: reg.error]
        if (reg.registered) out.registered = reg.registered
        if (v.containsKey('fullControl')) {
            if (!(v.fullControl instanceof Boolean)) return [error: "lock ${lockId}: fullControl must be true or false"]
            if (v.fullControl) out.fullControl = true
        }
        locksOut[lockId] = out
    }
    return [config: [admin: admin, managed: managed, locks: locksOut]]
}

// `registered` (#684): [{slot, name, pendingName?}]. Returns [registered: List]
// (null when absent or empty) or [error: String]. A slot is either adopted or
// registered, never both; together at most MAX_ADOPTED_PER_LOCK.
Map parseRegistered(String lockId, def raw, List adopted) {
    if (raw == null) return [registered: null]
    if (!(raw instanceof List) || raw.size() + adopted.size() > MAX_ADOPTED_PER_LOCK) {
        return [error: "lock ${lockId}: registered must be a list, with adopted at most ${MAX_ADOPTED_PER_LOCK} slots"]
    }
    List out = []
    for (r in raw) {
        if (!(r instanceof Map) || r.keySet().any { !(it in ['slot', 'name', 'pendingName']) }) {
            return [error: "lock ${lockId}: registered entries must be {slot, name, pendingName?}"]
        }
        Integer slot = r.slot instanceof Number ? parseSlot(parseIntLoose(r.slot)) : null
        if (slot == null) return [error: "lock ${lockId}: registered slots must be integers 1-${MAX_SLOT}"]
        if (adopted.contains(slot) || out.any { it.slot == slot }) return [error: "lock ${lockId}: slot ${slot} is listed twice (registered and adopted, or registered twice)"]
        String nameErr = registeredNameError(r.name)
        if (nameErr) return [error: "lock ${lockId}: registered slot ${slot} name ${nameErr}"]
        Map e = [slot: slot, name: r.name]
        if (r.pendingName != null) {
            String pendingErr = customNameError(r.pendingName)
            if (pendingErr) return [error: "lock ${lockId}: registered slot ${slot} pendingName ${pendingErr}"]
            if (r.pendingName == r.name) return [error: "lock ${lockId}: registered slot ${slot} pendingName must differ from name"]
            e.pendingName = r.pendingName
        }
        out << e
    }
    return [registered: out ? out.sort { it.slot } : null]
}

// The registration of a slot on a lock, or null.
Map registeredEntry(String lockId, Integer slot) {
    def l = state.lockConfig?.locks?.get(lockId)
    if (!(l instanceof Map) || slot == null) return null
    return (l.registered ?: []).find { (it.slot as Integer) == slot } as Map
}

// Whether `name` is one the registration accepts: its name, or the new name
// of a rename in progress (both are accepted until the hub confirms it).
Boolean registeredNameMatches(Map entry, String name) {
    return entry != null && name != null && (name == entry.name || (entry.pendingName != null && name == entry.pendingName))
}

Boolean fullControlOn(String lockId) {
    def l = state.lockConfig?.locks?.get(lockId)
    return l instanceof Map && l.fullControl == true
}

// Lock ids the hub operator allowed full control on, in this app's UI only
// (never via the API): registered codes above the ceiling are reachable there
// when SignalBricks also turned full control on for the lock. One switch for
// every managed lock; before the settings migration, the earlier list.
List fullControlAllowedIds() {
    if (legacySelections()) return settingIds(fullControlLocks).findAll { findCodeLock(it) }
    Boolean on = fullControlEnabled == true || (fullControlEnabled == null && !!fullControlLocks)
    return on ? codeLockDevices().collect { it.id.toString() } : []
}

Boolean fullControlAboveCeiling(String lockId) {
    return fullControlOn(lockId) && fullControlAllowedIds().contains(lockId)
}

List approvedAdoptedKeys() {
    def v = approvedAdoptedSlots
    if (!v) return []
    return (v instanceof Collection ? v : [v]).collect { it.toString() }
}

// Adopted slots above the ceiling, as "<lockId>:<slot>" keys, plus registered
// slots above it on locks without full control allowed here (#684): those
// need the operator's approval slot by slot, as adopted slots do.
List adoptedAboveCeiling() {
    Map cfg = state.lockConfig
    if (!cfg) return []
    Integer ceiling = managedCeiling()
    List out = []
    (cfg.locks ?: [:]).each { lockId, l ->
        (l.adopted ?: []).collect { it as Integer }.findAll { it > ceiling }.each { out << "${lockId}:${it}".toString() }
        if (!fullControlAboveCeiling(lockId.toString())) {
            (l.registered ?: []).collect { it.slot as Integer }.findAll { it > ceiling }.each { out << "${lockId}:${it}".toString() }
        }
    }
    return out
}

List pendingAdoptedKeys() {
    List approved = approvedAdoptedKeys()
    return adoptedAboveCeiling().findAll { !approved.contains(it) }
}

// Options for the approval input: slot number and current name only.
Map pendingAdoptedOptions() {
    Map options = [:]
    adoptedAboveCeiling().each { String key ->
        List parts = key.split(':')
        def lock = findCodeLock(parts[0])
        if (!lock) return
        Map codes = readLockCodes(lock)
        def entry = codes?.get(parts[1])
        String name = entry instanceof Map ? entry.name?.toString() : null
        String label = "${lock.displayName}: slot ${parts[1]}${name ? " (${escapeHtml(name)})" : ' (empty)'}"
        if (isAnyBookingName(name)) label += ' - booking code, always refused'
        options[key] = label
    }
    return options
}

// Which class a slot belongs to on this lock: 'registered' (#684), 'adopted',
// 'admin', 'managed', or null when the hub must refuse it. A registered slot
// has further rules (registeredSlotRefusal). No config yet = nothing allowed. A
// lock not listed in config.locks (not onboarded) allows nothing: the global
// ranges are only defaults for listed locks. Nothing above the ceiling is
// allowed unless it is an adopted slot the operator approved in the app UI.
// A surveyOnly lock (listed for reading only) allows nothing.
String slotClass(String lockId, Integer slot) {
    Map cfg = state.lockConfig
    if (!cfg || slot == null) return null
    Map lockCfg = cfg.locks?.get(lockId)
    if (!(lockCfg instanceof Map) || lockCfg.surveyOnly == true) return null
    Integer ceiling = managedCeiling()
    // Registered (#684): within the ceiling, or above it on a lock with full
    // control allowed here, or with the operator's approval for the slot.
    if ((lockCfg.registered ?: []).any { (it.slot as Integer) == slot }) {
        if (slot <= ceiling || fullControlAboveCeiling(lockId) || approvedAdoptedKeys().contains("${lockId}:${slot}".toString())) return 'registered'
        return null
    }
    if ((lockCfg.adopted ?: []).collect { it as Integer }.contains(slot)) {
        if (slot <= ceiling || approvedAdoptedKeys().contains("${lockId}:${slot}".toString())) return 'adopted'
    }
    if (slot > ceiling) return null
    Map admin = lockCfg.admin ?: cfg.admin
    Map managed = lockCfg.managed ?: cfg.managed
    if (slot >= (admin.from as Integer) && slot <= (admin.to as Integer)) return 'admin'
    if (slot >= (managed.from as Integer) && slot <= (managed.to as Integer)) return 'managed'
    return null
}

String classPrefix(String cls) {
    return cls == 'admin' ? ADMIN_NAME_PREFIX : (cls == 'managed' ? MANAGED_NAME_PREFIX : null)
}

// The lock's lockCodes as a Map keyed by slot string, or null if it can't be
// read. Newer drivers can store lockCodes encrypted (driver preference
// "Encrypt lock codes"); those values are decrypted with the hub's decrypt()
// when the platform provides it to apps. The result holds codes: never log it.
Map readLockCodes(lock) {
    def raw = lock.currentValue('lockCodes', true)
    if (!raw) return [:]
    String s = raw.toString().trim()
    if (!s.startsWith('{')) {
        try {
            s = decrypt(s)?.toString()?.trim()
        } catch (Exception e) {
            return null
        }
        if (!s?.startsWith('{')) return null
    }
    try {
        def parsed = parseJson(s)
        return parsed instanceof Map ? parsed : null
    } catch (Exception e) {
        return null
    }
}

Boolean isSurveyOnly(String lockId) {
    def l = state.lockConfig?.locks?.get(lockId)
    return l instanceof Map && l.surveyOnly == true
}

Integer maxCodesOf(lock) {
    return parseIntLoose(lock.currentValue('maxCodes'))
}

// GET and POST /lockConfig reply. Says whether a fingerprint key is held,
// never the key itself. `keyTaken` false: the POST's key is awaiting approval.
Map lockConfigReply(Boolean keyTaken = true) {
    return [config: state.lockConfig ?: null, ceiling: managedCeiling(), pendingApproval: pendingAdoptedKeys(), fingerprintKeySet: keyTaken && state.fingerprintKey != null,
            fingerprintKeyPending: state.fingerprintKeyPending != null, features: CONFIG_FEATURES, fullControlAllowed: fullControlAllowedIds()]
}

Map apiGetLockConfig() {
    if (!lockManagementActive()) return notEnabled()
    return jsonResponse(lockConfigReply())
}

// Optional fingerprintKey: standard base64 (with padding) of exactly 32 bytes.
// Returns [key: String] (null when absent, so the stored key is kept) or
// [error: String]. The key is a secret: never echo it in errors or logs.
Map parseFingerprintKey(def body) {
    def raw = body instanceof Map ? body.fingerprintKey : null
    if (raw == null) return [key: null]
    String s = raw instanceof String ? raw : null
    if (!(s ==~ /[A-Za-z0-9+\/]{43}=/)) return [error: "fingerprintKey must be base64 of exactly ${FINGERPRINT_KEY_BYTES} bytes"]
    byte[] bytes = s.decodeBase64()
    if (bytes.length != FINGERPRINT_KEY_BYTES) return [error: "fingerprintKey must be base64 of exactly ${FINGERPRINT_KEY_BYTES} bytes"]
    return [key: s]
}

Map apiSetLockConfig() {
    if (!lockManagementActive()) return notEnabled()
    Map fpKey = parseFingerprintKey(request.JSON)
    if (fpKey.error) return jsonResponse([error: 'invalid_config', message: fpKey.error], 400)
    Map result = validateLockConfig(request.JSON)
    if (result.error) return jsonResponse([error: 'invalid_config', message: result.error], 400)
    state.lockConfig = result.config
    Boolean keyTaken = takeFingerprintKey(fpKey.key)
    // Approvals only cover adopted slots the current config still lists.
    List stillAdopted = adoptedAboveCeiling()
    List kept = approvedAdoptedKeys().findAll { stillAdopted.contains(it) }
    if (kept.size() != approvedAdoptedKeys().size()) {
        if (kept) app.updateSetting('approvedAdoptedSlots', [type: 'enum', value: kept])
        else app.removeSetting('approvedAdoptedSlots')
    }
    dropDisallowedCodeChanges()
    log.info "SignalBricks Telemetry: lock slot rules updated${fpKey.key ? (keyTaken ? ' (fingerprint key updated)' : ' (new fingerprint key awaits approval in the app)') : ''}"
    return jsonResponse(lockConfigReply(keyTaken))
}

// Fingerprint key from a /lockConfig POST (#19). The first key, or the held
// one again, is taken; a different key is held aside until the operator
// approves it in the app UI. Returns whether `key` is now the key in use.
Boolean takeFingerprintKey(String key) {
    if (!key) return true
    if (!state.fingerprintKey || state.fingerprintKey == key) {
        state.fingerprintKey = key
        state.remove('fingerprintKeyPending')
        return true
    }
    Map p = state.fingerprintKeyPending instanceof Map ? state.fingerprintKeyPending : null
    if (p?.key != key) {
        String check = fingerprintKeyCheck(key)
        state.fingerprintKeyPending = [key: key, id: UUID.randomUUID().toString().take(8), check: check, at: new Date().format('yyyy-MM-dd HH:mm')]
        // Once a day per key, so repeated pushes don't flood the log
        Map warned = (state.fingerprintKeyWarned ?: [:]).findAll { k, v -> now() - (v as long) < 86400000L }
        if (!warned.containsKey(check)) {
            warned[check] = now()
            log.warn 'SignalBricks Telemetry: SignalBricks sent a new fingerprint key; it is used only once approved in the app'
        }
        // Newest 20 keys only, so a flood of keys can't grow app state
        state.fingerprintKeyWarned = warned.sort { -(it.value as long) }.take(20)
    }
    return false
}

// Shown with a pending key so the operator can compare it with SignalBricks:
// first 8 hex characters of SHA-256 of the key's bytes. Never the key itself.
String fingerprintKeyCheck(String key) {
    return java.security.MessageDigest.getInstance('SHA-256').digest(key.decodeBase64()).encodeHex().toString().take(8)
}

Map apiListLocks() {
    if (!lockManagementActive()) return notEnabled()
    List out = codeLockDevices().collect { lock ->
        [id: lock.id.toString(), name: lock.name, label: lock.label ?: lock.displayName, maxCodes: maxCodesOf(lock)]
    }
    return jsonResponse([locks: out])
}

// Slot metadata only: slot number, name, set. Never code values.
Map apiListSlots() {
    if (!lockManagementActive()) return notEnabled()
    def lock = findCodeLock(params.lockId)
    if (!lock) return jsonResponse([error: 'lock_not_found'], 404)
    Map codes = readLockCodes(lock)
    if (codes == null) return jsonResponse([error: 'lock_codes_unreadable', message: 'lockCodes could not be read or decrypted'], 409)
    List slots = codes.findAll { k, v -> k.toString() ==~ /\d+/ }.collect { k, v ->
        Integer slot = k.toString().toInteger()
        String name = v instanceof Map ? v.name?.toString() : null
        Boolean set = v instanceof Map ? (v.code != null && v.code.toString() != '') : false
        String cls = isAnyBookingName(name) ? null : slotClass(lock.id.toString(), slot)
        // Registered slots (#684) are reported as adopted (older SignalBricks
        // versions know no other value) plus registered: true, and only while
        // the hub would let SignalBricks touch them.
        if (cls == 'registered') {
            Boolean ok = registeredSlotRefusal(lock.id.toString(), slot, name, set, true, codes) == null
            return [slot: slot, name: name, set: set, allowedAs: ok ? 'adopted' : null, registered: true]
        }
        [slot: slot, name: name, set: set, allowedAs: cls]
    }.sort { it.slot }
    return jsonResponse([lockId: lock.id.toString(), maxCodes: maxCodesOf(lock), surveyOnly: isSurveyOnly(lock.id.toString()), slots: slots])
}

// HMAC-SHA256(fingerprintKey, code) as lower-case hex, first 16 characters.
// The same code gives the same fingerprint on every lock and every hub holding
// the same key. Takes and returns no code: never log its input.
String codeFingerprint(byte[] key, String code) {
    Mac mac = Mac.getInstance('HmacSHA256')
    mac.init(new SecretKeySpec(key, 'HmacSHA256'))
    return mac.doFinal(code.getBytes('UTF-8')).encodeHex().toString().substring(0, FINGERPRINT_HEX_LENGTH)
}

// Fingerprints of the occupied slots SignalBricks may manage (slotClass
// non-null: a listed lock's ranges within the ceiling, or allowed adopted
// slots), or on a surveyOnly lock every occupied slot within the ceiling;
// never booking-code names. Unmarked codes are included, so onboarding can
// group them before adopting. Shared by /locks/:id/fingerprints and
// /fingerprints. Returns [slots: [{slot, fp}]] sorted by slot, or
// [error: 'lock_codes_unreadable']. Never returns or logs codes.
Map lockFingerprints(lock, byte[] key) {
    Map codes = readLockCodes(lock)
    if (codes == null) return [error: 'lock_codes_unreadable']
    String lockId = lock.id.toString()
    Boolean survey = isSurveyOnly(lockId)
    Integer ceiling = managedCeiling()
    List slots = []
    codes.each { k, v ->
        if (!(k.toString() ==~ /\d{1,4}/) || !(v instanceof Map)) return
        String code = v.code?.toString()
        if (!code) return
        Integer slot = k.toString().toInteger()
        if (isAnyBookingName(v.name?.toString())) return
        if (slot < 1 || (survey ? slot > ceiling : !slotClass(lockId, slot))) return
        // A registered slot (#684) only while it holds its registered name.
        if (!survey && slotClass(lockId, slot) == 'registered' &&
            (isStrictBookingName(v.name?.toString()) || !registeredNameMatches(registeredEntry(lockId, slot), v.name?.toString()))) return
        slots << [slot: slot, fp: codeFingerprint(key, code)]
    }
    return [slots: slots.sort { it.slot }]
}

Map apiListFingerprints() {
    if (!lockManagementActive()) return notEnabled()
    if (rateLimited('fingerprintTimes', FINGERPRINT_LIMIT_PER_MIN)) return jsonResponse([error: 'rate_limited'], 429)
    def lock = findCodeLock(params.lockId)
    if (!lock) return jsonResponse([error: 'lock_not_found'], 404)
    if (!state.fingerprintKey) return jsonResponse([error: 'fingerprint_key_missing', message: 'SignalBricks has not sent a fingerprint key'], 409)
    Map result = lockFingerprints(lock, state.fingerprintKey.toString().decodeBase64())
    if (result.error) return jsonResponse([error: result.error, message: 'lockCodes could not be read or decrypted'], 409)
    log.info "SignalBricks Telemetry: fingerprints listed for ${lock.displayName} (${result.slots.size()} slots)"
    return jsonResponse([lockId: lock.id.toString(), slots: result.slots])
}

// Optional ?ids=7,8 (comma-separated lock ids, at most FINGERPRINT_BATCH_MAX_IDS).
// Returns [ids: List] (null when absent: every selected lock) or [error: String].
Map parseBatchIds(def raw) {
    if (raw == null) return [ids: null]
    List parts = (raw instanceof Collection ? raw.join(',') : raw.toString()).split(',', -1).collect { it.trim() }
    if (parts.any { !(it ==~ /\d{1,12}/) }) return [error: 'ids must be a comma-separated list of lock ids']
    List ids = parts.unique()
    if (ids.size() > FINGERPRINT_BATCH_MAX_IDS) return [error: "at most ${FINGERPRINT_BATCH_MAX_IDS} ids"]
    return [ids: ids]
}

// Fingerprints for every lock selected for code management, or for ?ids=,
// with the same rules as /locks/:id/fingerprints. A lock that can't be read
// (or isn't selected) gets an error entry; the call itself still succeeds.
// One call counts once against its own limit, not against the per-lock one.
Map apiListFingerprintsBatch() {
    if (!lockManagementActive()) return notEnabled()
    if (rateLimited('fingerprintBatchTimes', FINGERPRINT_BATCH_LIMIT_PER_MIN)) return jsonResponse([error: 'rate_limited'], 429)
    Map parsed = parseBatchIds(params.ids)
    if (parsed.error) return jsonResponse([error: 'invalid_ids', message: parsed.error], 400)
    if (!state.fingerprintKey) return jsonResponse([error: 'fingerprint_key_missing', message: 'SignalBricks has not sent a fingerprint key'], 409)
    byte[] key = state.fingerprintKey.toString().decodeBase64()
    List ids = parsed.ids != null ? parsed.ids : codeLockDevices().collect { it.id.toString() }
    int slotCount = 0
    List out = ids.collect { String id ->
        def lock = findCodeLock(id)
        if (!lock) return [id: id, error: 'lock_not_found']
        Map result = lockFingerprints(lock, key)
        if (result.error) return [id: id, error: result.error, message: 'lockCodes could not be read or decrypted']
        slotCount += result.slots.size()
        return [id: id, slots: result.slots]
    }
    log.info "SignalBricks Telemetry: fingerprints listed for ${out.size()} locks (${slotCount} slots)"
    return jsonResponse([locks: out])
}

// Body {fingerprint, keyCheck?}: codeFingerprint of a candidate code, and
// optionally fingerprintKeyCheck of the key it was made with. Answers whether
// any occupied slot on the lock holds it, and nothing else. Never log the
// fingerprint.
Map apiCodeInUse() {
    if (!lockManagementActive()) return notEnabled()
    if (rateLimited('codeInUseTimes', CODE_IN_USE_LIMIT_PER_MIN)) return jsonResponse([error: 'rate_limited'], 429)
    def lock = findCodeLock(params.lockId)
    if (!lock) return jsonResponse([error: 'lock_not_found'], 404)
    String lockId = lock.id.toString()
    if (lockRateLimited('codeInUseLockTimes', lockId, CODE_IN_USE_LOCK_LIMIT_PER_MIN)) return jsonResponse([error: 'rate_limited'], 429)
    if (lockDailyLimited('codeInUseLockDaily', lockId, CODE_IN_USE_LOCK_LIMIT_PER_DAY)) return jsonResponse([error: 'rate_limited'], 429)
    def body = request.JSON
    def raw = body instanceof Map ? body.fingerprint : null
    String fp = raw instanceof String ? raw : null
    if (!(fp ==~ /[0-9a-fA-F]{${FINGERPRINT_HEX_LENGTH}}/)) return jsonResponse([error: 'invalid_fingerprint', message: "fingerprint must be ${FINGERPRINT_HEX_LENGTH} hex characters"], 400)
    def rawCheck = body instanceof Map ? body.keyCheck : null
    if (rawCheck != null && !(rawCheck instanceof String && rawCheck ==~ /[0-9a-fA-F]{8}/)) return jsonResponse([error: 'invalid_key_check', message: 'keyCheck must be 8 hex characters'], 400)
    if (!state.fingerprintKey) return jsonResponse([error: 'fingerprint_key_missing', message: 'SignalBricks has not sent a fingerprint key'], 409)
    if (state.fingerprintKeyPending != null) return jsonResponse([error: 'fingerprint_key_pending', message: 'a new fingerprint key awaits approval in the app'], 409)
    if (rawCheck != null && rawCheck.toLowerCase() != fingerprintKeyCheck(state.fingerprintKey.toString())) {
        return jsonResponse([error: 'fingerprint_key_mismatch', message: 'the hub holds a different fingerprint key'], 409)
    }
    Map codes = readLockCodes(lock)
    if (codes == null) return jsonResponse([error: 'lock_codes_unreadable', message: 'lockCodes could not be read or decrypted'], 409)
    byte[] key = state.fingerprintKey.toString().decodeBase64()
    byte[] want = fp.toLowerCase().getBytes('UTF-8')
    Boolean inUse = false
    codes.each { k, v ->
        if (!(k.toString() ==~ /\d{1,4}/) || !(v instanceof Map)) return
        String code = v.code?.toString()
        if (code && java.security.MessageDigest.isEqual(codeFingerprint(key, code).getBytes('UTF-8'), want)) inUse = true
    }
    log.info "SignalBricks Telemetry: code-in-use check on ${lock.displayName}"
    return jsonResponse([lockId: lockId, inUse: inUse])
}

// A refusal: [response, error]. `error` doubles as the result event's reason.
Map refuse(String error, int status, String message = null) {
    Map body = [error: error]
    if (message) body.message = message
    return [response: jsonResponse(body, status), error: error]
}

// Common checks for write/delete/reveal. Returns [lock, slot, slotClass,
// codes, currentName] or [response, error]. Refuses:
//   - slots outside admin/managed/approved-adopted (and above the ceiling)
//   - any slot whose current name is a booking code (isAnyBookingName)
//   - in the admin/managed ranges, a slot holding a code without that
//     range's SBA:/SBM: marker (existing codes must be adopted first);
//     an empty slot may be written (`allowEmpty`), not deleted or revealed.
Map resolveAllowedSlot(def lockIdRaw, def slotRaw, Boolean allowEmpty) {
    def lock = findCodeLock(lockIdRaw)
    if (!lock) return refuse('lock_not_found', 404)
    Integer slot = parseSlot(slotRaw)
    if (slot == null) return refuse('invalid_slot', 400)
    Integer maxCodes = maxCodesOf(lock)
    if (maxCodes != null && slot > maxCodes) return refuse('invalid_slot', 400, 'slot exceeds maxCodes')
    String cls = slotClass(lock.id.toString(), slot)
    if (!cls) return refuse('slot_not_allowed', 403)
    Map codes = readLockCodes(lock)
    if (codes == null) return refuse('lock_codes_unreadable', 409)
    def entry = codes[slot.toString()]
    String currentName = entry instanceof Map ? entry.name?.toString() : null
    Boolean occupied = entry instanceof Map && entry.code != null && entry.code.toString() != ''
    if (isAnyBookingName(currentName)) return refuse('booking_code', 403, 'slot holds a booking code')
    if (cls == 'registered') {
        Map refusal = registeredSlotRefusal(lock.id.toString(), slot, currentName, occupied, allowEmpty, codes)
        if (refusal) return refusal
    }
    String prefix = classPrefix(cls)
    if (prefix && occupied && !(currentName?.startsWith(prefix))) {
        return refuse('slot_not_managed', 403, "slot holds a code without the ${prefix} marker; adopt it first")
    }
    if (!occupied && !allowEmpty) return refuse('slot_empty', 404)
    return [lock: lock, slot: slot, slotClass: cls, codes: codes, currentName: currentName, occupied: occupied]
}

// Registered slots (#684), on top of slotClass: the stricter booking rule on
// the lock's current name; an occupied slot only while it shows the registered
// name (or the rename's pendingName), so a code replaced outside SignalBricks
// is never taken over; an empty slot is written only within the ceiling (never
// where the booking apps pick free slots), and outside the admin/managed
// ranges only on a full-control lock. Null when allowed.
// A booking-named code (strict rule) at or under the ceiling means the booking
// apps also write there (their minimum code position is at or below the
// ceiling), so new codes outside the class ranges could race them: refused
// (fail closed) until the overlap is fixed. `codes` is the lock's lockCodes.
Map registeredSlotRefusal(String lockId, Integer slot, String currentName, Boolean occupied, Boolean allowEmpty, Map codes) {
    if (isStrictBookingName(currentName)) return refuse('booking_code', 403, 'slot holds a booking code')
    Map entry = registeredEntry(lockId, slot)
    if (occupied) {
        if (!registeredNameMatches(entry, currentName)) return refuse('name_mismatch', 403, 'slot holds a code under a name other than the registered one')
        return null
    }
    if (!allowEmpty) return null
    if (slot > managedCeiling()) return refuse('slot_not_allowed', 403, 'empty slots above the ceiling are never written')
    if (!fullControlOn(lockId) && !inClassRange(lockId, slot)) {
        return refuse('slot_not_allowed', 403, 'empty registered slots outside the admin and managed ranges need full control on the lock')
    }
    if (!inClassRange(lockId, slot) && bookingCodeAtOrUnderCeiling(codes)) {
        return refuse('booking_region_overlap', 409, 'a booking code sits at or under the ceiling; keep the booking apps\' minimum code position above the ceiling')
    }
    return null
}

Boolean bookingCodeAtOrUnderCeiling(Map codes) {
    Integer ceiling = managedCeiling()
    return (codes ?: [:]).any { k, v ->
        k.toString() ==~ /\d{1,4}/ && k.toString().toInteger() <= ceiling && v instanceof Map &&
            v.code != null && v.code.toString() != '' && isAnyBookingName(v.name?.toString())
    }
}

Boolean inClassRange(String lockId, Integer slot) {
    Map cfg = state.lockConfig
    Map lockCfg = cfg?.locks?.get(lockId) ?: [:]
    Map admin = lockCfg.admin ?: cfg.admin
    Map managed = lockCfg.managed ?: cfg.managed
    return (slot >= (admin.from as Integer) && slot <= (admin.to as Integer)) || (slot >= (managed.from as Integer) && slot <= (managed.to as Integer))
}

// Name and slot rules for a set. Checked on the request and again before
// every re-send, so a change stops once its slot is no longer allowed.
Map resolveSet(def lockIdRaw, def slotRaw, String name) {
    if (!name || name.length() > MAX_NAME_LENGTH || !(name ==~ /[\x20-\x7E]+/)) {
        return refuse('invalid_name', 400, "name must be 1-${MAX_NAME_LENGTH} printable ASCII characters")
    }
    // Never create a name the booking guard would read as a booking code
    // (which signalbricksIntegration would also claim).
    if (isAnyBookingName(name)) {
        return refuse('name_not_allowed', 403, 'name looks like a booking code name')
    }
    Map r = resolveAllowedSlot(lockIdRaw, slotRaw, true)
    if (r.response) return r
    // Registered slots take only their registered name or the rename's new name.
    if (r.slotClass == 'registered') {
        if (isStrictBookingName(name) || !registeredNameMatches(registeredEntry(r.lock.id.toString(), r.slot), name)) {
            return refuse('name_not_allowed', 403, 'registered slots take only their registered name')
        }
        return r
    }
    // Created codes carry their class marker; adopted slots keep their name.
    String prefix = classPrefix(r.slotClass)
    if (prefix && !name.startsWith(prefix)) return refuse('name_not_allowed', 403, "${r.slotClass} slots need a ${prefix} name")
    return r
}

// Re-send checks (automatic re-sends and the retry endpoint): the same rules
// as a new request, and the slot must not have been taken over since. A
// delete may find the slot already empty (then the check confirms it).
Map resolvePendingChange(Map p) {
    if (p.action == 'relocate') return resolvePendingRelocate(p)
    Map r = p.action == 'set' ? resolveSet(p.lockId, p.slot, p.name) : resolveAllowedSlot(p.lockId, p.slot, true)
    if (r.response || !r.occupied) return r
    // Delete: the slot must still hold the name it had at request time.
    // Set: it may hold our name or the name it had before the request. An
    // unnamed code never counts as ours (it could be anyone's).
    String current = r.currentName
    // Unnamed at request time and now: the hub can't tell whose code it is.
    String requestName = p.action == 'delete' ? p.name : p.prevName
    if (current == null && requestName == null) return refuse('slot_unnamed', 409, 'the slot holds an unnamed code; send a new request')
    Boolean ours = current != null && (current == p.name || (p.action == 'set' && current == p.prevName))
    if (!ours) return refuse('slot_changed', 409, 'the slot now holds a different code; send a new request')
    // A placeholder name never says the code is ours: then only the slot's code
    // does, either the one it held at request time or this change's new one.
    // Without a code from request time, it is refused.
    if (isPlaceholderName(current)) {
        def held = r.codes[r.slot.toString()]?.code
        Boolean same = p.prevCode != null && (sameCode(held, p.prevCode.toString()) || (p.action == 'set' && sameCode(held, p.code?.toString())))
        if (!same) return refuse('slot_placeholder_name', 409, 'the slot shows a placeholder name and a code the hub cannot match to this change; send a new request')
    }
    return r
}

// A slot entry's code when the driver reports it in full (digits), else null
// (missing or masked codes can't be compared). Never log the result.
String knownCode(def entry) {
    if (!(entry instanceof Map) || entry.code == null) return null
    String c = entry.code instanceof Number ? new BigDecimal(entry.code.toString()).toPlainString() : entry.code.toString()
    return c ==~ /\d+/ ? c : null
}

// Optional request id from the platform (a UUID), echoed in the response and
// the result events; the hub makes one when it is absent.
Map requestIdFrom(def raw) {
    if (raw == null || raw.toString() == '') return [id: UUID.randomUUID().toString()]
    String s = raw.toString()
    if (!(s ==~ REQUEST_ID)) return refuse('invalid_request_id', 400, 'requestId must be a UUID')
    return [id: s.toLowerCase()]
}

// At most `limit` calls a minute across the app, counted in state[key].
Boolean rateLimited(String key, int limit) {
    long nowMs = now()
    List recent = (state[key] ?: []).findAll { (nowMs - (it as long)) < 60000L }
    Boolean limited = recent.size() >= limit
    if (!limited) recent << nowMs
    state[key] = recent
    return limited
}

// At most `limit` calls a minute per lock, counted in state[key][lockId].
Boolean lockRateLimited(String key, String lockId, int limit) {
    long nowMs = now()
    Map all = [:]
    (state[key] ?: [:]).each { k, v ->
        List recent = (v ?: []).findAll { (nowMs - (it as long)) < 60000L }
        if (recent) all[k.toString()] = recent
    }
    List recent = all[lockId] ?: []
    Boolean limited = recent.size() >= limit
    if (!limited) all[lockId] = recent + [nowMs]
    state[key] = all
    return limited
}

// At most `limit` calls per lock in a window that starts with the first call
// and lasts a day, counted in state[key][lockId] as [start, count].
Boolean lockDailyLimited(String key, String lockId, int limit) {
    long nowMs = now()
    Map all = [:]
    (state[key] ?: [:]).each { k, v ->
        if (v instanceof Map && (nowMs - (v.start as long)) < 86400000L) all[k.toString()] = [start: v.start as long, count: v.count as int]
    }
    Map w = all[lockId] ?: [start: nowMs, count: 0]
    Boolean limited = w.count >= limit
    if (!limited) all[lockId] = [start: w.start, count: w.count + 1]
    state[key] = all
    return limited
}

// Checks shared by set and delete once the request is valid: the pending cap
// (a change replacing one for the same slot doesn't count) and the write rate
// limit. Returns a response, or null to go ahead.
Map writeRefusal(lock, Integer slot) {
    Map all = pendingCodeChanges()
    if (!all.containsKey(pendingKey(lock.id.toString(), slot)) && all.size() >= MAX_PENDING_CODE_CHANGES) {
        return jsonResponse([error: 'too_many_pending', message: "at most ${MAX_PENDING_CODE_CHANGES} code changes can be pending; retry later"], 429)
    }
    if (rateLimited('writeTimes', WRITE_LIMIT_PER_MIN)) return jsonResponse([error: 'rate_limited'], 429)
    return null
}

// The driver threw on the first send of a change (#33). Only the class name:
// the driver's message can carry the command's arguments, i.e. the code. The
// caller holds nothing for it; the call goes back to its rate limit (limitKey).
Map sendErrorResponse(String action, lock, String slots, Exception e, String limitKey) {
    log.warn "SignalBricks Telemetry: ${action} on ${lock.displayName} slot ${slots} could not be sent (${e.class.simpleName})"
    List times = (state[limitKey] ?: []) as List
    if (times) state[limitKey] = times.take(times.size() - 1)
    return jsonResponse([error: 'send_error', message: 'the lock driver refused the command'], 502)
}

// Body {slot, code, name, requestId?}. The hub verifies the change and
// reports a lock_code_result event; /slots shows the lock's current state.
Map apiSetCode() {
    if (!lockManagementActive()) return notEnabled()
    def body = request.JSON
    if (!(body instanceof Map)) return jsonResponse([error: 'invalid_body'], 400)
    String code = body.code?.toString()
    if (!(code ==~ /\d{4,10}/)) return jsonResponse([error: 'invalid_code', message: 'code must be 4-10 digits'], 400)
    Map rid = requestIdFrom(body.requestId)
    if (rid.response) return rid.response
    String name = body.name?.toString()?.trim()
    Map r = resolveSet(params.lockId, body.slot, name)
    if (r.response) return r.response
    if (changePendingOn(r.lock.id.toString(), r.slot, true)) return relocatePending()
    Map refusal = writeRefusal(r.lock, r.slot)
    if (refusal) return refusal
    try {
        startCodeChange(r, 'set', name, code, rid.id)
    } catch (Exception e) {
        return sendErrorResponse('setCode', r.lock, "${r.slot}", e, 'writeTimes')
    }
    log.info "SignalBricks Telemetry: setCode requested on ${r.lock.displayName} slot ${r.slot}"
    return jsonResponse([lockId: r.lock.id.toString(), slot: r.slot, status: 'pending', requestId: rid.id], 202)
}

// requestId may come as a query parameter (or in a JSON body, if any).
Map apiDeleteCode() {
    if (!lockManagementActive()) return notEnabled()
    def raw = params.requestId
    if (raw == null) {
        try {
            def b = request?.JSON
            if (b instanceof Map) raw = b.requestId
        } catch (Exception e) {
            raw = null
        }
    }
    Map rid = requestIdFrom(raw)
    if (rid.response) return rid.response
    Map r = resolveAllowedSlot(params.lockId, params.slot, false)
    if (r.response) return r.response
    if (changePendingOn(r.lock.id.toString(), r.slot, true)) return relocatePending()
    Map refusal = writeRefusal(r.lock, r.slot)
    if (refusal) return refusal
    try {
        startCodeChange(r, 'delete', r.currentName, null, rid.id)
    } catch (Exception e) {
        return sendErrorResponse('deleteCode', r.lock, "${r.slot}", e, 'writeTimes')
    }
    log.info "SignalBricks Telemetry: deleteCode requested on ${r.lock.displayName} slot ${r.slot}"
    return jsonResponse([lockId: r.lock.id.toString(), slot: r.slot, status: 'pending', requestId: rid.id], 202)
}

// Re-sends the hub's own pending (or failed) change for this slot, with the
// same rules as a new request. No code in the request. Resets the attempts.
Map apiRetryCode() {
    if (!lockManagementActive()) return notEnabled()
    if (rateLimited('retryTimes', RETRY_LIMIT_PER_MIN)) return jsonResponse([error: 'rate_limited'], 429)
    expirePendingCodeChanges()
    def lock = findCodeLock(params.lockId)
    if (!lock) return jsonResponse([error: 'lock_not_found'], 404)
    Integer slot = parseSlot(params.slot)
    if (slot == null) return jsonResponse([error: 'invalid_slot'], 400)
    // A relocate (either of its slots) retries on its own.
    if (changePendingOn(lock.id.toString(), slot, true)) return relocatePending()
    Map p = pendingCodeChanges()[pendingKey(lock.id.toString(), slot)]
    if (!p) return jsonResponse([error: 'no_pending_change', message: 'nothing pending for this slot (confirmed, superseded, expired or no longer allowed)'], 404)
    Map r = resolvePendingChange(p)
    if (r.response) {
        // It can never be re-sent: report it once (if still in flight) and drop it.
        if (r.error != 'lock_codes_unreadable') finishCodeChange(p, 'failed', r.error, p.status == 'pending')
        return r.response
    }
    Boolean wasPending = p.status == 'pending'
    p.attempts = 0
    p.status = 'pending'
    p.remove('reason')
    try {
        sendCodeChange(p, lock)
    } catch (Exception e) {
        // Dropped (with its code), as when a scheduled re-send throws.
        finishCodeChange(p, 'failed', 'send_error', wasPending)
        return sendErrorResponse("${p.action} retry", lock, "${slot}", e, 'retryTimes')
    }
    log.info "SignalBricks Telemetry: ${p.action} retry requested on ${lock.displayName} slot ${slot}"
    return jsonResponse([lockId: p.lockId, slot: slot, action: p.action, status: 'pending', requestId: p.requestId], 202)
}

// One slot, allowed slots only (SBA:/SBM: names in their ranges, or approved
// adopted slots), at most REVEAL_LIMIT_PER_MIN per minute across the app.
// The code is returned to the caller and never logged.
Map apiRevealCode() {
    if (!lockManagementActive()) return notEnabled()
    if (rateLimited('revealTimes', REVEAL_LIMIT_PER_MIN)) return jsonResponse([error: 'rate_limited'], 429)
    Map r = resolveAllowedSlot(params.lockId, params.slot, false)
    if (r.response) return r.response
    String code = r.codes[r.slot.toString()].code.toString()
    log.info "SignalBricks Telemetry: code revealed for ${r.lock.displayName} slot ${r.slot}"
    return jsonResponse([lockId: r.lock.id.toString(), slot: r.slot, name: r.currentName, code: code])
}

// --- Relocate (#31) ---

// True when a change still being verified uses this slot. With relocatesOnly,
// only relocates count (a set or delete on the slot of another set or delete
// supersedes it, as before).
Boolean changePendingOn(String lockId, Integer slot, Boolean relocatesOnly) {
    return pendingCodeChanges().values().any { p ->
        p.status == 'pending' && p.lockId == lockId && (!relocatesOnly || p.action == 'relocate') &&
            ((p.slot as Integer) == slot || (p.fromSlot != null && (p.fromSlot as Integer) == slot))
    }
}

Map relocatePending() {
    return jsonResponse([error: 'change_pending', message: 'a code change is in progress on this slot; wait for its result'], 409)
}

// Source and target checks for a relocate. Source: an occupied slot the hub
// would let SignalBricks delete (resolveAllowedSlot). Target: the source itself
// (rename) or an empty slot within the ceiling, with the same rules as a set
// (resolveSet: name, booking guard, class marker, maxCodes). The new name must
// carry SBA: or SBM:, adopted slots included. Returns [lock, slot (target),
// fromSlot, fromName, prevName, code] or [response, error]. Holds the code:
// never log the result.
Map resolveRelocate(def lockIdRaw, def slotRaw, def toSlotRaw, String name) {
    Map src = resolveAllowedSlot(lockIdRaw, slotRaw, false)
    if (src.response) return src
    Integer toSlot = src.slot
    if (toSlotRaw != null && toSlotRaw.toString() != '') {
        Integer n = parseIntLoose(toSlotRaw)
        toSlot = n == null ? null : parseSlot(n)
        if (toSlot == null) return refuse('invalid_slot', 400, "toSlot must be a slot number 1-${MAX_SLOT}")
    }
    Boolean move = toSlot != src.slot
    // A registered slot (#684) is renamed in place only, to its registered
    // name or the rename's pendingName (checked by resolveSet).
    if (move && src.slotClass == 'registered') return refuse('move_not_supported', 409, 'registered slots are renamed in place only')
    if (move && toSlot > managedCeiling()) return refuse('slot_not_allowed', 403, "toSlot must be within slots 1-${managedCeiling()}")
    Map dst = resolveSet(lockIdRaw, toSlot, name)
    if (dst.response) return dst
    if (dst.slotClass != 'registered' && !name.startsWith(ADMIN_NAME_PREFIX) && !name.startsWith(MANAGED_NAME_PREFIX)) {
        return refuse('name_not_allowed', 403, "the new name must start with ${ADMIN_NAME_PREFIX} or ${MANAGED_NAME_PREFIX}")
    }
    if (move && dst.occupied) return refuse('slot_occupied', 409, 'toSlot already holds a code')
    // A driver reporting the code as a number has lost any leading zeros, so
    // writing it back could change the code. Other codes must be what a set
    // accepts.
    def code = src.codes[src.slot.toString()].code
    if (!(code instanceof String) || !(code ==~ /\d{4,10}/)) {
        return refuse('code_not_copyable', 409, 'the lock reports this code as a number or not as 4-10 digits; it cannot be copied safely')
    }
    return [lock: src.lock, slot: toSlot, fromSlot: src.slot, fromName: src.currentName, prevName: dst.currentName, code: code]
}

// Re-send checks for a relocate, from a fresh read of lockCodes. Set phase:
// the same rules as the request, and the source must still hold the code and
// name it had then. Delete phase: the source must still be allowed, the target
// must hold the code under the new name, and the source must be empty or still
// hold its request-time name and code. A source delete is only ever sent
// after these pass on the same read.
Map resolvePendingRelocate(Map p) {
    if (p.phase == 'delete') {
        Map d = resolveAllowedSlot(p.lockId, p.fromSlot, true)
        if (d.response) return d
        if (!codeChangeApplied(p, d.codes)) return refuse('target_changed', 409, 'the target slot no longer holds the code')
        def src = d.codes[p.fromSlot.toString()]
        if (d.occupied && (d.currentName != p.fromName || !sameCode(src.code, p.code?.toString()))) {
            return refuse('source_changed', 409, 'the source slot now holds a different code')
        }
        return d
    }
    Map r = resolveRelocate(p.lockId, p.fromSlot, p.slot, p.name)
    if (r.response) return r
    if (r.code != p.code || r.fromName != p.fromName) return refuse('slot_changed', 409, 'the source slot now holds a different code; send a new request')
    return r
}

// Body {name, toSlot?, requestId?}. No toSlot (or toSlot equal to :slot)
// renames the code in place; otherwise moves it to toSlot. The code comes
// from the lock's own lockCodes and is never returned, logged or sent. The
// hub verifies the change and reports a relocate_result event.
Map apiRelocateCode() {
    if (!lockManagementActive()) return notEnabled()
    def body = request.JSON
    if (!(body instanceof Map)) return jsonResponse([error: 'invalid_body'], 400)
    Map rid = requestIdFrom(body.requestId)
    if (rid.response) return rid.response
    String name = body.name?.toString()?.trim()
    Map r = resolveRelocate(params.lockId, params.slot, body.toSlot, name)
    if (r.response) return r.response
    expirePendingCodeChanges()
    String lockId = r.lock.id.toString()
    if (changePendingOn(lockId, r.fromSlot, false) || changePendingOn(lockId, r.slot, false)) return relocatePending()
    Map refusal = writeRefusal(r.lock, r.slot)
    if (refusal) return refusal
    // Failed changes held for retry on either slot are replaced by this one.
    Map all = pendingCodeChanges()
    all.remove(pendingKey(lockId, r.fromSlot))
    all.remove(pendingKey(lockId, r.slot))
    savePendingCodeChanges(all)
    Map p = [lockId: lockId, slot: r.slot, fromSlot: r.fromSlot, action: 'relocate', phase: 'set', name: name, fromName: r.fromName,
             prevName: r.prevName, code: r.code, requestId: rid.id, attempts: 0, createdAt: now(), status: 'pending']
    try {
        sendCodeChange(p, r.lock)
    } catch (Exception e) {
        // The change was never stored.
        return sendErrorResponse('relocate', r.lock, "${r.fromSlot} -> ${r.slot}", e, 'writeTimes')
    }
    log.info "SignalBricks Telemetry: relocate requested on ${r.lock.displayName} slot ${r.fromSlot} -> ${r.slot}"
    return jsonResponse([lockId: lockId, fromSlot: r.fromSlot, toSlot: r.slot, status: 'pending', requestId: rid.id], 202)
}

// Moves a relocate on from one read of lockCodes. Returns true when it settled
// the change or started its delete phase. The source is only ever deleted
// right after this same read showed the target holding the code under the new
// name, so a move never leaves the code in neither slot.
Boolean relocateProgress(Map p, lock, Map codes) {
    Boolean targetHolds = codeChangeApplied(p, codes)
    Boolean startDelete = p.phase != 'delete'
    if (startDelete) {
        if (!targetHolds) {
            if (!targetNameMismatch(p, codes)) return false
            // Re-sending can't fix it (and the target now fails the set rules).
            finishCodeChange(p, 'failed', 'target_name_mismatch', true)
            return true
        }
        if ((p.fromSlot as Integer) == (p.slot as Integer)) {
            finishCodeChange(p, 'confirmed', null, true)
            return true
        }
        p.phase = 'delete'
    } else if (!targetHolds) {
        finishCodeChange(p, 'failed', 'target_changed', true)
        return true
    }
    def src = codes[p.fromSlot.toString()]
    Boolean occupied = src instanceof Map && src.code != null && src.code.toString() != ''
    if (!occupied) {
        withdrawApproval(p.lockId, p.fromSlot as Integer)
        finishCodeChange(p, 'confirmed', null, true)
        return true
    }
    if (src.name?.toString() != p.fromName || !sameCode(src.code, p.code?.toString())) {
        finishCodeChange(p, 'failed', 'source_changed', true)
        return true
    }
    if (!startDelete) return false
    Map r = resolvePendingRelocate(p)
    if (r.response) {
        finishCodeChange(p, 'failed', r.error, true)
        return true
    }
    p.attempts = 0
    sendCodeChange(p, lock)
    return true
}

// The lock stored the code in the target under a name other than the new one
// (for a rename, other than the old one too). The source is kept.
Boolean targetNameMismatch(Map p, Map codes) {
    def t = codes[p.slot.toString()]
    return t instanceof Map && sameCode(t.code, p.code?.toString()) && t.name?.toString() != p.name &&
        ((p.fromSlot as Integer) != (p.slot as Integer) || t.name?.toString() != p.fromName)
}

// A move that ends failed after its source delete was sent: if the source is
// empty now, its approval goes, as after a confirmed move.
void withdrawApprovalIfSourceEmpty(Map p) {
    if (p.action != 'relocate' || p.phase != 'delete') return
    def lock = findCodeLock(p.lockId)
    Map codes = lock ? readLockCodes(lock) : null
    if (codes == null) return
    def src = codes[p.fromSlot.toString()]
    if (!(src instanceof Map) || src.code == null || src.code.toString() == '') withdrawApproval(p.lockId, p.fromSlot as Integer)
}

// After a move: the source's operator approval (adopted slots above the
// ceiling) goes with the code, so the emptied slot can't be written again
// without a new approval. Targets are within the ceiling and need none.
void withdrawApproval(String lockId, Integer slot) {
    String key = "${lockId}:${slot}".toString()
    List approved = approvedAdoptedKeys()
    if (!approved.contains(key)) return
    List kept = approved.findAll { it != key }
    if (kept) app.updateSetting('approvedAdoptedSlots', [type: 'enum', value: kept])
    else app.removeSetting('approvedAdoptedSlots')
}

// --- Set/delete verification (#520) ---
//
// state.pendingCodeChanges: "<lockId>:<slot>" -> {lockId, slot, action, name,
// prevName (the slot's name at request time), prevCode (the slot's code then,
// set and delete only, when the driver reported it and a placeholder name is
// involved), code (set and relocate only),
// requestId, attempts, createdAt, status, seq, checkAt, check}. One per lock
// and slot, at most MAX_PENDING_CODE_CHANGES. A relocate (#31) is keyed by its
// target slot and also has fromSlot, fromName and phase (set, then delete for
// a move). `status` is pending (being verified) or
// failed (kept only while the retry endpoint could still succeed). Entries go
// on confirm, supersede, disable/disconnect, when the slot stops being
// allowed, or 24h after createdAt. The code lives only here: never log it,
// return it or report it. (Hub admins can see app state on App Status, as
// they can see lockCodes on the device page.)
//
// One verifyCodeChanges job is scheduled for the earliest `checkAt`, so
// re-sends and superseded changes never stack scheduled jobs.

String pendingKey(String lockId, Integer slot) {
    return "${lockId}:${slot}".toString()
}

Map pendingCodeChanges() {
    return (state.pendingCodeChanges ?: [:]) as Map
}

// Reassigned on every change so Hubitat persists the nested map. Also
// reschedules the expiry and verification jobs.
void savePendingCodeChanges(Map all) {
    if (all) {
        state.pendingCodeChanges = all
        long next = all.values().collect { it.createdAt as long }.min() + PENDING_CODE_TTL_MS
        runIn(secondsUntil(next), 'expirePendingCodeChanges')
    } else {
        state.remove('pendingCodeChanges')
        unschedule('expirePendingCodeChanges')
    }
    List due = all.values().findAll { it.status == 'pending' }.collect { it.checkAt as long }
    if (due) runIn(secondsUntil(due.min()), 'verifyCodeChanges')
    else unschedule('verifyCodeChanges')
}

long secondsUntil(long atMs) {
    return Math.max(1L, (long) Math.ceil((atMs - now()) / 1000.0d))
}

// Throws when the driver does; then nothing is stored and the change it would
// replace is left as it was (so it is reported superseded only after the send).
void startCodeChange(Map r, String action, String name, String code, String requestId) {
    expirePendingCodeChanges()
    String lockId = r.lock.id.toString()
    Map old = pendingCodeChanges()[pendingKey(lockId, r.slot)]
    Map p = [lockId: lockId, slot: r.slot, action: action, name: name, prevName: r.currentName, requestId: requestId, attempts: 0, createdAt: now(), status: 'pending']
    if (code) p.code = code
    // The slot's code at request time (prevCode), only where the placeholder
    // check on re-sends reads it (resolvePendingChange): a placeholder name
    // then or in this change. Like `code`, it lives only in this entry: never
    // log it, return it or report it.
    if (isPlaceholderName(r.currentName) || isPlaceholderName(name)) {
        String prevCode = knownCode(r.codes?.get(r.slot.toString()))
        if (prevCode) p.prevCode = prevCode
    }
    sendCodeChange(p, r.lock)
    if (old?.status == 'pending' && old.requestId != requestId) {
        // The new change is stored: a failed report must not fail the request.
        try {
            reportCodeResult(old, 'superseded', null)
        } catch (Exception e) {
            log.warn "SignalBricks Telemetry: superseded report failed for lock ${lockId} slot ${r.slot} (${e.class.simpleName})"
        }
    }
}

// Sends the command, stores the change and schedules its first check.
void sendCodeChange(Map p, lock) {
    p.attempts = (p.attempts as Integer) + 1
    p.seq = ((state.codeChangeSeq ?: 0) as long) + 1
    state.codeChangeSeq = p.seq
    if (p.action == 'set') lock.setCode(p.slot as Integer, p.code, p.name)
    else if (p.action == 'relocate' && p.phase == 'delete') lock.deleteCode(p.fromSlot as Integer)
    else if (p.action == 'relocate') lock.setCode(p.slot as Integer, p.code, p.name)
    else lock.deleteCode(p.slot as Integer)
    p.check = 1
    p.checkAt = now() + CODE_FIRST_CHECK_SECONDS * 1000L
    Map all = pendingCodeChanges()
    all[pendingKey(p.lockId, p.slot as Integer)] = p
    savePendingCodeChanges(all)
}

// Codes are compared as strings, never as numbers ("0123" != "123"). A driver
// that reports the code as a JSON number has already lost leading zeros, so
// then the number is compared with the sent code minus its leading zeros.
Boolean sameCode(def actual, String expected) {
    if (actual == null || expected == null) return false
    if (actual instanceof Number) {
        return new BigDecimal(actual.toString()).toPlainString() == expected.replaceFirst(/^0+(?=\d)/, '')
    }
    return actual.toString() == expected
}

// Set: the slot holds the expected name and code. Delete: the slot is empty.
// Relocate: the target slot holds the new name and the code (either phase).
Boolean codeChangeApplied(Map p, Map codes) {
    def entry = codes[p.slot.toString()]
    Boolean occupied = entry instanceof Map && entry.code != null && entry.code.toString() != ''
    if (p.action == 'delete') return !occupied
    return occupied && sameName(entry.name, p) && sameCode(entry.code, p.code?.toString())
}

// The slot's name against the change's name, ignoring case (some drivers change
// it), as signalbricksIntegration does. A change that only changes the case
// compares exactly, or the old name would confirm it. A name the booking rule
// reads as a booking code only matches exactly.
Boolean sameName(def actual, Map p) {
    String a = actual?.toString()
    String want = p.name?.toString()
    String before = p.prevName?.toString()
    if (a == null || want == null) return a == want
    if (before != null && before != want && before.equalsIgnoreCase(want)) return a == want
    return a.equalsIgnoreCase(want) && (a == want || !isAnyBookingName(a))
}

// Scheduled: runs every check that is due, then schedules the next one. A
// check that throws (e.g. the driver's setCode) fails only its own change.
void verifyCodeChanges() {
    reregisterIfVersionChanged()
    try {
        expirePendingCodeChanges()
        long due = now() + 1000L
        List keys = pendingCodeChanges().findAll { k, p -> p.status == 'pending' && (p.checkAt as long) <= due }.keySet() as List
        keys.each { String key ->
            try {
                verifyCodeChange(key)
            } catch (Exception e) {
                // Only the class name: exception messages can carry the
                // command's arguments, i.e. the code.
                log.warn "SignalBricks Telemetry: code change check failed for ${key} (${e.class.simpleName})"
                try {
                    Map p = pendingCodeChanges()[key]
                    if (p) finishCodeChange(p, 'failed', 'send_error', p.status == 'pending')
                } catch (Exception e2) {
                    // Cleanup failed too: drop the change (and its code) so the
                    // job doesn't re-run it every second until it expires.
                    log.warn "SignalBricks Telemetry: dropped code change ${key} after a second error (${e2.class.simpleName})"
                    Map all = pendingCodeChanges()
                    all.remove(key)
                    if (all) state.pendingCodeChanges = all
                    else state.remove('pendingCodeChanges')
                }
            }
        }
    } finally {
        savePendingCodeChanges(pendingCodeChanges())
    }
}

// Check 1 (30s after a send) confirms early; check 2 (the attempt's final
// check) re-sends, or fails after CODE_MAX_ATTEMPTS.
void verifyCodeChange(String key) {
    Map p = pendingCodeChanges()[key]
    if (!p || p.status != 'pending') return
    def lock = findCodeLock(p.lockId)
    if (!lockManagementActive() || !lock) {
        finishCodeChange(p, 'failed', lock ? 'lock_management_disabled' : 'lock_not_found', true)
        return
    }
    Map codes = readLockCodes(lock)
    if (codes != null && p.action == 'relocate') {
        if (relocateProgress(p, lock, codes)) return
    } else if (codes != null && codeChangeApplied(p, codes)) {
        finishCodeChange(p, 'confirmed', null, true)
        return
    }
    int attempts = p.attempts as Integer
    if ((p.check as Integer) == 1) {
        int finalAt = CODE_FINAL_CHECK_SECONDS[Math.min(attempts, CODE_FINAL_CHECK_SECONDS.size()) - 1]
        p.check = 2
        p.checkAt = (p.checkAt as long) + (finalAt - CODE_FIRST_CHECK_SECONDS) * 1000L
        Map all = pendingCodeChanges()
        all[key] = p
        savePendingCodeChanges(all)
        return
    }
    if (attempts >= CODE_MAX_ATTEMPTS) {
        String reason = codes == null ? 'lock_codes_unreadable' : (p.phase == 'delete' ? 'source_not_deleted' : 'not_applied')
        finishCodeChange(p, 'failed', reason, true)
        return
    }
    // Re-send only while the slot is still allowed and still ours.
    Map r = resolvePendingChange(p)
    if (r.response) {
        finishCodeChange(p, 'failed', r.error, true)
        return
    }
    // The fresh read in resolvePendingRelocate found the source already empty.
    if (p.action == 'relocate' && p.phase == 'delete' && !r.occupied) {
        withdrawApproval(p.lockId, p.fromSlot as Integer)
        finishCodeChange(p, 'confirmed', null, true)
        return
    }
    log.info "SignalBricks Telemetry: ${p.action} not applied yet on ${lock.displayName} slot ${p.action == 'relocate' ? "${p.fromSlot} -> ${p.slot}" : p.slot}; re-sending (attempt ${attempts + 1})"
    sendCodeChange(p, lock)
}

// Failed reasons the retry endpoint can still fix; any other failure drops
// the change (and its code). A failed relocate is always dropped: a new
// relocate request needs no code, so there is nothing to keep it for.
@Field static final Set<String> RETRYABLE_FAILURES = ['not_applied', 'lock_codes_unreadable'] as Set

// Reports the outcome (when `report`) and stores the change's final state:
// confirmed or permanently failed changes are dropped, retryable failures are
// kept for the retry endpoint until they expire.
void finishCodeChange(Map p, String result, String reason, Boolean report) {
    if (result == 'confirmed' && p.action != 'delete') promoteRegisteredName(p.lockId, p.slot as Integer, p.name?.toString())
    if (report) reportCodeResult(p, result, reason)
    if (result == 'failed') withdrawApprovalIfSourceEmpty(p)
    Map all = pendingCodeChanges()
    String key = pendingKey(p.lockId, p.slot as Integer)
    if (result == 'failed' && p.action != 'relocate' && RETRYABLE_FAILURES.contains(reason)) {
        p.status = 'failed'
        p.reason = reason
        all[key] = p
    } else {
        all.remove(key)
    }
    savePendingCodeChanges(all)
}

// Rename handshake (#684): once the hub has seen the slot hold the code under
// a registration's pendingName, that name becomes the registered one and the
// old name is no longer accepted. Until then both are. SignalBricks then sends
// {name: <new>} itself; a config it sends meanwhile with both names is fine.
void promoteRegisteredName(String lockId, Integer slot, String name) {
    Map entry = registeredEntry(lockId, slot)
    if (entry?.pendingName == null || entry.pendingName != name) return
    Map cfg = state.lockConfig
    List regs = cfg.locks[lockId].registered.collect { Map e ->
        (e.slot as Integer) == slot ? [slot: slot, name: name] : e
    }
    cfg.locks[lockId].registered = regs
    // Reassigned so Hubitat persists the nested change.
    state.lockConfig = cfg
    log.info "SignalBricks Telemetry: registered name updated on lock ${lockId} slot ${slot}"
}

// After POST /lockConfig: drop changes whose slot is no longer allowed (an
// in-flight one is reported failed), since they could never be re-sent.
// Also drops a set or relocate on a registered slot whose name the new config
// no longer accepts (#684: e.g. a rename cancelled back to the old name), so a
// late re-send can't leave a name on the lock that no registration accepts.
void dropDisallowedCodeChanges() {
    Map all = pendingCodeChanges()
    Map reasons = [:]
    all.each { k, p ->
        if (slotClass(p.lockId, p.slot as Integer) == null || (p.fromSlot != null && slotClass(p.lockId, p.fromSlot as Integer) == null)) {
            reasons[k] = 'slot_not_allowed'
        } else if (p.action != 'delete' && slotClass(p.lockId, p.slot as Integer) == 'registered' &&
                   !registeredNameMatches(registeredEntry(p.lockId, p.slot as Integer), p.name?.toString())) {
            reasons[k] = 'name_not_allowed'
        }
    }
    Map gone = all.findAll { k, p -> reasons.containsKey(k) }
    if (!gone) return
    gone.each { k, p ->
        if (p.status == 'pending') reportCodeResult(p, 'failed', reasons[k])
        withdrawApprovalIfSourceEmpty(p)
        all.remove(k)
    }
    savePendingCodeChanges(all)
}

// Drops changes older than 24h; one still being verified is reported failed.
void expirePendingCodeChanges() {
    Map all = pendingCodeChanges()
    if (!all) return
    long cutoff = now() - PENDING_CODE_TTL_MS
    Map expired = all.findAll { k, p -> (p.createdAt as long) <= cutoff }
    if (!expired) return
    expired.each { k, p ->
        if (p.status == 'pending') reportCodeResult(p, 'failed', 'expired')
        all.remove(k)
    }
    savePendingCodeChanges(all)
}

// On Done/update: drop changes (failed ones too) for locks no longer selected
// for lock code management; an in-flight one is reported failed.
void dropCodeChangesForMissingLocks() {
    Map all = pendingCodeChanges()
    Map gone = all.findAll { k, p -> !findCodeLock(p.lockId) }
    if (!gone) return
    gone.each { k, p ->
        if (p.status == 'pending') reportCodeResult(p, 'failed', 'lock_not_found')
        all.remove(k)
    }
    savePendingCodeChanges(all)
}

// After initialize() (which unschedules everything): check in-flight changes again.
void resumePendingCodeChanges() {
    expirePendingCodeChanges()
    Map all = pendingCodeChanges()
    all.values().findAll { it.status == 'pending' }.each {
        it.check = 1
        it.checkAt = now() + CODE_FIRST_CHECK_SECONDS * 1000L
    }
    savePendingCodeChanges(all)
}

// Lock management turned off or the hub disconnected: drop every change (and
// its code); in-flight ones are reported failed.
void abandonPendingCodeChanges(String reason) {
    pendingCodeChanges().values().findAll { it.status == 'pending' }.each { reportCodeResult(it, 'failed', reason) }
    savePendingCodeChanges([:])
}

// Sent like a telemetry event (same ingest URL and token), so it arrives as
// event type hubitat.lock_code_result (hubitat.relocate_result for a
// relocate). Never carries the code; the name only when it is an SBA:/SBM:
// name. A relocate adds fromSlot, toSlot, targetConfirmed (the hub saw the
// target hold the code under the new name) and then the target's fingerprint
// when a fingerprint key is held.
void reportCodeResult(Map p, String result, String reason) {
    Boolean relocate = p.action == 'relocate'
    String slots = relocate ? "${p.fromSlot} -> ${p.slot}" : "${p.slot}"
    log.info "SignalBricks Telemetry: code ${p.action} ${result} on lock ${p.lockId} slot ${slots} after ${p.attempts} attempt(s)${reason ? " (${reason})" : ''}"
    if (!state.sbToken || !isHttps(state.ingestUrl)) return
    String eventName = relocate ? 'relocate_result' : 'lock_code_result'
    Map data = [lockId: p.lockId, slot: p.slot as Integer, action: p.action, result: result, attempts: p.attempts as Integer, requestId: p.requestId]
    if (reason) data.reason = reason
    if (relocate) {
        Boolean targetConfirmed = result == 'confirmed' || p.phase == 'delete'
        data.fromSlot = p.fromSlot as Integer
        data.toSlot = p.slot as Integer
        data.targetConfirmed = targetConfirmed
        if (targetConfirmed && state.fingerprintKey && p.code) {
            data.fingerprint = codeFingerprint(state.fingerprintKey.toString().decodeBase64(), p.code.toString())
        }
    }
    String name = p.name?.toString()
    if (name && (name.startsWith(ADMIN_NAME_PREFIX) || name.startsWith(MANAGED_NAME_PREFIX)) && !isAnyBookingName(name)) {
        data.name = name
    }
    Map payload = [
        id: "${eventName}:${p.requestId}:${p.seq}:${result}".toString(),
        deviceId: p.lockId,
        name: eventName,
        displayName: findCodeLock(p.lockId)?.displayName,
        value: result,
        data: JsonOutput.toJson(data),
        date: new Date(now()).format("yyyy-MM-dd'T'HH:mm:ss.SSS'Z'", TimeZone.getTimeZone('UTC')),
        version: APP_VERSION,
    ]
    Map params = [
        uri: state.ingestUrl,
        requestContentType: 'application/json',
        contentType: 'application/json',
        headers: [Authorization: "Bearer ${state.sbToken}"],
        body: JsonOutput.toJson(payload),
        timeout: 15,
    ]
    asynchttpPost('postCallback', params, [name: eventName, deviceId: p.lockId])
}

// --- Lock and device control (#80) ---

// Paused by the settings migration until the next Done
Boolean lockControlActive() {
    return lockControlEnabled == true && state.lockControlOn == true && state.sbToken && !atomicState.settingsNote?.lockControlPaused
}

Boolean deviceControlActive() {
    return deviceControlEnabled == true && state.deviceControlOn == true && state.sbToken
}

// Optional requestId (a UUID) from the query or a JSON body; the body may be empty.
Map commandRequestId() {
    def raw = params.requestId
    if (raw == null) {
        try {
            def b = request?.JSON
            if (b instanceof Map) raw = b.requestId
        } catch (Exception e) {
            raw = null
        }
    }
    return requestIdFrom(raw)
}

// Per-device then app-wide limit. A call refused app-wide isn't counted for the device.
Boolean commandRateLimited(String deviceKey, String id, int deviceLimit, String appKey, int appLimit) {
    if (lockRateLimited(deviceKey, id, deviceLimit)) return true
    if (!rateLimited(appKey, appLimit)) return false
    Map all = state[deviceKey] ?: [:]
    List times = (all[id] ?: []) as List
    all[id] = times.take(times.size() - 1)
    state[deviceKey] = all
    return true
}

Map apiLock() {
    return lockCommand('lock')
}

Map apiUnlock() {
    return lockCommand('unlock')
}

Map apiLockRefresh() {
    return lockCommand('refresh')
}

// POST /locks/:lockId/lock|unlock|refresh on a managed lock. Answers at once;
// the lock's new state follows as a telemetry event.
Map lockCommand(String command) {
    if (!lockControlActive()) return notEnabled()
    def lock = findControlLock(params.lockId)
    if (!lock) return jsonResponse([error: 'lock_not_found'], 404)
    Map rid = commandRequestId()
    if (rid.response) return rid.response
    if (command == 'refresh' && !hasDeviceCommand(lock, 'refresh')) {
        return jsonResponse([error: 'not_supported', message: 'the lock driver has no refresh command'], 409)
    }
    String lockId = lock.id.toString()
    if (commandRateLimited('lockCommandLockTimes', lockId, LOCK_COMMAND_LOCK_LIMIT_PER_MIN, 'lockCommandTimes', LOCK_COMMAND_LIMIT_PER_MIN)) {
        return jsonResponse([error: 'rate_limited'], 429)
    }
    try {
        if (command == 'lock') lock.lock()
        else if (command == 'unlock') lock.unlock()
        else lock.refresh()
    } catch (Exception e) {
        return commandSendError(lock, 'lock', command, [], rid.id, e)
    }
    commandSent(lock, 'lock', command, [], rid.id)
    return jsonResponse([lockId: lockId, requested: true, requestId: rid.id], 202)
}

// GET /locks/:lockId/state: read from the device, not from cached app state.
Map apiLockState() {
    if (!lockControlActive()) return notEnabled()
    def lock = findControlLock(params.lockId)
    if (!lock) return jsonResponse([error: 'lock_not_found'], 404)
    Map out = [lockId: lock.id.toString(), lock: lock.currentValue('lock', true)?.toString()]
    BigDecimal battery = reportNumber(lock.currentValue('battery', true))
    if (battery != null) out.battery = battery
    String last = lastActivityOf(lock)
    if (last) out.lastActivity = last
    return jsonResponse(out)
}

String isoTime(Date d) {
    return d.format("yyyy-MM-dd'T'HH:mm:ss.SSS'Z'", TimeZone.getTimeZone('UTC'))
}

String lastActivityOf(dev) {
    try {
        def d = dev.getLastActivity()
        return d instanceof Date ? isoTime(d) : null
    } catch (Exception e) {
        return null
    }
}

Boolean hasDeviceCommand(dev, String command) {
    try {
        return dev.hasCommand(command) == true
    } catch (Exception e) {
        return false
    }
}

// GET /devices: the hub's temperatureScale and the devices selected for
// control, with what may be sent to each and their current state.
Map apiListDevices() {
    if (!deviceControlActive()) return notEnabled()
    List out = controlledDevices().values().collect { Map c ->
        def dev = c.device
        Map current = [:]
        c.caps.collectMany { CONTROL_ATTRIBUTES[it] }.unique().each { String a ->
            def v = dev.currentValue(a, true)
            if (v != null) current[a] = v
        }
        if (c.caps.contains('thermostat')) {
            List modes = supportedThermostatModes(dev, true)
            if (modes != null) current.supportedThermostatModes = modes
        }
        [id: dev.id.toString(), label: (dev.label ?: dev.displayName)?.toString(), capabilities: c.caps,
         commands: c.caps.collectMany { CONTROL_COMMANDS[it] }.unique(), state: current]
    }
    return jsonResponse([temperatureScale: location?.temperatureScale == 'C' ? 'C' : 'F', devices: out])
}

// POST /devices/:deviceId/command {command, args?, requestId?}: only a command
// on the device's allowlist, with valid args.
Map apiDeviceCommand() {
    if (!deviceControlActive()) return notEnabled()
    Map c = controlledDevices()[params.deviceId?.toString()]
    if (!c || isLockDevice(c.device)) return jsonResponse([error: 'device_not_found'], 404)
    def dev = c.device
    def body = request.JSON
    if (!(body instanceof Map)) return jsonResponse([error: 'invalid_body'], 400)
    Map rid = requestIdFrom(body.requestId)
    if (rid.response) return rid.response
    String command = body.command instanceof String ? body.command : null
    if (!command || !c.caps.collectMany { CONTROL_COMMANDS[it] }.contains(command)) {
        return jsonResponse([error: 'command_not_allowed', message: 'command not allowed for this device'], 400)
    }
    Map v = validateCommandArgs(dev, command, body.args)
    if (v.error) return jsonResponse([error: 'invalid_args', message: v.error], 400)
    String deviceId = dev.id.toString()
    if (commandRateLimited('deviceCommandDeviceTimes', deviceId, DEVICE_COMMAND_DEVICE_LIMIT_PER_MIN, 'deviceCommandTimes', DEVICE_COMMAND_LIMIT_PER_MIN)) {
        return jsonResponse([error: 'rate_limited'], 429)
    }
    try {
        sendDeviceCommand(dev, command, v.args)
    } catch (Exception e) {
        return commandSendError(dev, 'device', command, v.args, rid.id, e)
    }
    commandSent(dev, 'device', command, v.args, rid.id)
    return jsonResponse([deviceId: deviceId, command: command, requested: true, requestId: rid.id], 202)
}

// Returns [args: List] (normalised) or [error: String]. args is a list, absent
// for commands without arguments.
Map validateCommandArgs(dev, String command, def raw) {
    if (raw != null && !(raw instanceof List)) return [error: 'args must be a list']
    List args = raw ?: []
    if (command in ['on', 'off', 'open', 'close']) {
        return args ? [error: "${command} takes no args"] : [args: []]
    }
    if (args.size() != 1) return [error: "${command} takes exactly one arg"]
    def a = args[0]
    if (command == 'setLevel') {
        BigDecimal n = plainNumber(a)
        Integer level = n != null && n.stripTrailingZeros().scale() <= 0 ? n.intValue() : null
        if (level == null || level < 0 || level > 100) return [error: 'level must be a whole number 0-100']
        return [args: [level]]
    }
    if (command == 'setThermostatMode') {
        if (!(a instanceof String) || !THERMOSTAT_MODES.contains(a)) return [error: "mode must be one of ${THERMOSTAT_MODES.join(', ')}"]
        List supported = supportedThermostatModes(dev)
        if (supported != null && !supported.contains(a)) return [error: 'mode not supported by this thermostat']
        return [args: [a]]
    }
    // setHeatingSetpoint / setCoolingSetpoint, in the hub's temperature scale
    String scale = location?.temperatureScale == 'C' ? 'C' : 'F'
    List range = SETPOINT_RANGE[scale]
    BigDecimal t = plainNumber(a)
    if (t == null || t.stripTrailingZeros().scale() > 1 || t < range[0] || t > range[1]) {
        return [error: "setpoint must be a number ${range[0].stripTrailingZeros().toPlainString()}-${range[1].stripTrailingZeros().toPlainString()} °${scale} (at most one decimal)"]
    }
    return [args: [t.stripTrailingZeros().scale() <= 0 ? t.intValue() : t]]
}

// A JSON number, or a string holding a plain decimal ("50", "68.5"; no sign
// other than a leading minus, exponent, padding or leading zeros), or null
BigDecimal plainNumber(def a) {
    if (a instanceof Number) {
        try {
            return new BigDecimal(a.toString())
        } catch (Exception e) {
            return null
        }
    }
    if (a instanceof String && a ==~ /-?(0|[1-9]\d{0,5})(\.\d{1,6})?/) return new BigDecimal(a)
    return null
}

// The thermostat's supportedThermostatModes (a JSON list, or "[heat, off]"), or
// null when it doesn't report them.
List supportedThermostatModes(dev, boolean skipCache = false) {
    try {
        String raw = dev.currentValue('supportedThermostatModes', skipCache)?.toString()?.trim()
        if (!raw) return null
        def parsed
        try {
            parsed = parseJson(raw)
        } catch (Exception e) {
            parsed = raw.replaceAll(/^\[|\]$/, '').split(',').collect { it.trim().replaceAll(/^"|"$/, '') }.findAll { it }
        }
        return parsed instanceof List ? parsed.collect { it.toString() } : null
    } catch (Exception e) {
        return null
    }
}

// A fixed call per allowed command: nothing from the request picks the method.
void sendDeviceCommand(dev, String command, List args) {
    switch (command) {
        case 'on': dev.on(); break
        case 'off': dev.off(); break
        case 'open': dev.open(); break
        case 'close': dev.close(); break
        case 'setLevel': dev.setLevel(args[0]); break
        case 'setHeatingSetpoint': dev.setHeatingSetpoint(args[0]); break
        case 'setCoolingSetpoint': dev.setCoolingSetpoint(args[0]); break
        case 'setThermostatMode': dev.setThermostatMode(args[0]); break
        default: throw new IllegalArgumentException('command not allowed')
    }
}

void commandSent(dev, String target, String command, List args, String requestId) {
    log.info "SignalBricks Telemetry: ${command} requested on ${dev.displayName}"
    reportDeviceCommand(dev, target, command, args, requestId, 'requested')
}

// The driver threw. Only the class name: a driver's message is not ours to log.
Map commandSendError(dev, String target, String command, List args, String requestId, Exception e) {
    log.warn "SignalBricks Telemetry: ${command} on ${dev.displayName} could not be sent (${e.class.simpleName})"
    reportDeviceCommand(dev, target, command, args, requestId, 'send_error')
    return jsonResponse([error: 'send_error', message: 'the device driver refused the command'], 502)
}

// Sent like a telemetry event, so it arrives as event type
// hubitat.device_command for the portal's audit. Never carries a code.
void reportDeviceCommand(dev, String target, String command, List args, String requestId, String result) {
    if (!state.sbToken || !isHttps(state.ingestUrl)) return
    try {
        long seq = ((state.deviceCommandSeq ?: 0) as long) + 1
        state.deviceCommandSeq = seq
        String deviceId = dev.id.toString()
        Map data = [deviceId: deviceId, target: target, command: command, result: result, requestId: requestId]
        if (args) data.args = args
        Map payload = [
            id: "device_command:${requestId}:${seq}:${result}".toString(),
            deviceId: deviceId,
            name: 'device_command',
            displayName: dev.displayName,
            value: command,
            data: JsonOutput.toJson(data),
            date: isoTime(new Date(now())),
            version: APP_VERSION,
            hubFirmwareVersion: hubFirmwareVersion(),
        ]
        Map params = [
            uri: state.ingestUrl,
            requestContentType: 'application/json',
            contentType: 'application/json',
            headers: [Authorization: "Bearer ${state.sbToken}"],
            body: JsonOutput.toJson(payload),
            timeout: 15,
        ]
        asynchttpPost('postCallback', params, [name: 'device_command', deviceId: deviceId])
    } catch (Exception e) {
        // The command was sent; a failed report must not fail the request.
        log.warn "SignalBricks Telemetry: reporting ${command} on ${dev.displayName} failed (${e.class.simpleName})"
    }
}

String escapeHtml(String s) {
    return s?.replace('&', '&amp;')?.replace('<', '&lt;')?.replace('>', '&gt;')?.replace('"', '&quot;')
}

void logDebug(String msg) {
    if (debugLogging) log.debug "SignalBricks Telemetry: ${msg}"
}
