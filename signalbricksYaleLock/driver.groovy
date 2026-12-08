def getDriverVersion() { return "0.3.0" }	// **** DEVICE DRIVER VERSION.
/*
 * 	SignalBricks Yale Lock, version 0.3.0
 *   Derived from "Yale Assure Lock 2" version 1.07
 *
 *  Licensed under the Apache License, Version 2.0 (the "License"); you may not use this file except
 *  in compliance with the License. You may obtain a copy of the License at:
 *
 *      http://www.apache.org/licenses/LICENSE-2.0
 *
 *  Unless required by applicable law or agreed to in writing, software distributed under the License is distributed
 *  on an "AS IS" BASIS, WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied. See the License
 *  for the specific language governing permissions and limitations under the License.
 *
 *  Original: "Yale Assure Lock 2" v1.07 by Trunzoc/Sleuth (namespace Sleuth255),
 *  https://github.com/sleuth255/Yale_YRD4xx_Hubitat_driver
 *
 *  MODIFIED by SignalBricks (Spinrag, LLC), 2026, as "Yale DPS Lock", renamed
 *  "SignalBricks Yale Lock" in 0.3.0:
 *  - renamed; added Yale nexTouch fingerprints
 *  - door position sensor: configuration parameter 19 preference and read-back (dpsEnabled),
 *    contact from Access Control notifications 0x16/0x17, legacy alarm type 43 and, once the
 *    sensor is confirmed, the Door Lock doorCondition
 *  - lock codes rewritten for the Lock Codes capability as Hubitat's built-in drivers use it
 *    (codeChanged added/changed/deleted/failed, optional encryption, full read on getCodes);
 *    codes are never cleared or deleted by install, configure, updated or a driver switch
 *  - no code (PIN) value in any log line
 *  - all outgoing commands through zwaveSecureEncap
 *  - lock settings (sound, auto-relock and its time, wrong-code limit and lockout, operating
 *    mode, one-touch locking, eco mode): each preference mirrors the lock's value read back,
 *    and only a change from it is written; queued around code commands and reads;
 *    tamper alert; health check (ping); alarm 131 (keypad code refused) is never an unlock
 *  - first-generation Yale Assure fingerprints (YRL216-ZW2, older Yale module); configuration
 *    parameters a model doesn't have are never read or written, with Yale's ranges per model
 */

import groovy.json.JsonOutput
import groovy.transform.Field
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Semaphore
import java.util.concurrent.TimeUnit

@Field static final Map CC_VERSIONS = [0x62: 1, 0x63: 1, 0x70: 1, 0x71: 2, 0x80: 1, 0x85: 2, 0x86: 1, 0x6C: 1, 0x98: 1]
// User slots are 1..250: Yale reports its master code as slot 0 or 251, never a user slot
@Field static final int MAX_SLOT = 250
@Field static final int DPS_PARAM = 19
@Field static final int SOUND_PARAM = 1
@Field static final int MODE_PARAM = 8
// Configuration parameters read back (and written when their preference changes), with their
// preference; all are 1 byte. Order is send order. Operating mode (8) has no preference: only
// setOperatingMode changes it, so a stale device page can never re-send vacation or privacy
@Field static final Map CONFIG_PREFS = [1: "cfgSound", 2: "cfgAutoRelock", 3: "cfgAutoRelockTime", 4: "cfgWrongCodeLimit", 7: "cfgWrongCodeLockout",
                                        8: null, 11: "cfgOneTouch", 21: "cfgEcoMode", 19: "dpsMode"]
@Field static final Map CONFIG_ATTRS = [1: "audio", 2: "autolock", 3: "autolockTime", 4: "wrongCodeLimit", 7: "wrongCodeLockout",
                                        8: "operatingMode", 11: "onetouchlock", 21: "ecoMode"]
@Field static final Map CONFIG_LABELS = [1: "sound (parameter 1)", 2: "auto-relock (parameter 2)", 3: "auto-relock time (parameter 3)",
                                         4: "wrong-code limit (parameter 4)", 7: "wrong-code lockout (parameter 7)", 8: "operating mode (parameter 8)",
                                         11: "one-touch locking (parameter 11)", 19: "door position sensor (parameter 19)", 21: "eco mode (parameter 21)"]
@Field static final List ONOFF_PARAMS = [2, 11, 19, 21]
// Numeric parameters: lowest and highest value
@Field static final Map CONFIG_RANGES = [3: [5, 255], 4: [1, 7], 7: [10, 180]]
// First-generation Yale Assure modules, by product type: the parameters they have (from Yale's
// Z-Wave parameter lists), those only read, never written, and their ranges. No door position
// sensor (19) or eco mode (21). Any other product type: every parameter, CONFIG_RANGES
@Field static final Map MODELS = [
    // YRL216-ZW2 Assure Lever, Z-Wave Plus
    0x800B: [params: [1, 2, 3, 4, 7, 8, 11], readOnly: [], ranges: [3: [10, 127], 4: [3, 10], 7: [10, 127]]],
    // Older (not Z-Wave Plus) Yale module, such as on the Assure SL: no one-touch locking
    0x0004: [params: [1, 2, 3, 4, 7, 8], readOnly: [7], ranges: [3: [10, 127], 4: [3, 10], 7: [10, 127]]],
]
@Field static final Map MODES = [normal: 0, vacation: 1, privacy: 2]
// Yale numbers the sound levels by model: commercial (product type 0x80xx, such as nexTouch)
// from high, residential from silent
@Field static final Map SOUND_COMMERCIAL = [high: 1, low: 2, silent: 3]
@Field static final Map SOUND_RESIDENTIAL = [high: 3, low: 2, silent: 1]
// Product types with a known sound encoding (the fingerprints); any other: not written
@Field static final List COMMERCIAL_PRODS = [0x8001, 0x8008]
@Field static final List RESIDENTIAL_PRODS = [0x8104]
// First-generation Assure: 1 is high, 3 silent; 2 (low) only on models with spoken prompts
@Field static final Map SOUND_TWO_LEVEL = [high: 1, silent: 3]
@Field static final List TWO_LEVEL_PRODS = [0x800B, 0x0004]
// Yale Assure Lock 2 Touch modules (fingerprint reader), device ids as Hubitat stores them (decimal):
// 0x09D1..0x09D5 and 0x49D1..0x49D5 of the fingerprints
@Field static final List FINGERPRINT_IDS = [0x09D1, 0x09D2, 0x09D3, 0x09D5, 0x49D1, 0x49D2, 0x49D3, 0x49D5]
@Field static final int ECO_PARAM = 21
// A mismatched read-back is read once more after this long before it is reported
@Field static final int RECHECK_SEC = 5
// An eco mode Get with no answer after this long counts as unanswered; this many and the lock
// is taken not to have eco mode (remembered in device data)
@Field static final int ECO_CHECK_SEC = 40
@Field static final int ECO_MISSES = 2
// Read back on Refresh (the rest only on Save Preferences and Configure, to keep traffic low)
@Field static final List REFRESH_PARAMS = [8, 19]
// Alarm type 161 levels; the lock never reports the end of a tamper, so it clears after this long
@Field static final Map TAMPER_LEVELS = [1: "wrong-code limit exceeded", 2: "front escutcheon removed", 3: "handle opened"]
@Field static final int TAMPER_CLEAR_SEC = 60
// Health Check: 1 hour plus 2 minutes
@Field static final int CHECK_INTERVAL_SEC = 3720
@Field static final int READ_TIMEOUT_SEC = 15
@Field static final long PENDING_MS = 300000
// The lock ignores a User Code Get for a few seconds after a code change: read back at these
// times after a set or delete; the last one only warns if nothing confirmed it
@Field static final List VERIFY_SECS = [8, 20, 45, 60]
@Field static final int CHECK_DELAY_SEC = 8
// A read pauses for a set or delete (the lock drops sets sent between a read's Gets)
@Field static final int RESUME_SEC = 15
// The lock drops a Set sent within about a second of another code command: a set or delete
// goes out at least this long after the last User Code Get or Set
@Field static final int QUIET_SEC = 5
// A held set or delete goes out this long after it was queued even if the quiet gap never came
@Field static final long HOLD_CAP_MS = 30000
// The keypad is sluggish while codes are read: user activity pauses a read this long
@Field static final int ACTIVITY_PAUSE_SEC = 60
// At most this much activity pausing per read; then the read carries on regardless
@Field static final long ACTIVITY_CAP_MS = 600000
// Lock events this soon after the driver's own lock()/unlock() are its own, not someone at the lock
@Field static final long OWN_LOCK_MS = 20000
@Field static final ConcurrentHashMap CODE_LOCKS = new ConcurrentHashMap()
@Field static final ConcurrentHashMap READS = new ConcurrentHashMap()
// Read progress, pending code changes and timings, per device, in hub memory. Not in `state`:
// Hubitat loads `state` when an execution starts and writes it back whole when it ends, so an
// execution that started before another took the code lock would overwrite what that one stored
@Field static final ConcurrentHashMap CODE_STATE = new ConcurrentHashMap()

metadata {
    definition (name: "SignalBricks Yale Lock", namespace: "signalbricks", author: "SignalBricks (based on Yale Assure Lock 2 by Trunzoc/Sleuth)") {
        capability "Actuator"
        capability "Sensor"
        capability "Lock"
        capability "LockCodes"
        capability "ContactSensor"
        capability "Battery"
        capability "Configuration"
        capability "Refresh"
        capability "TamperAlert"
        capability "HealthCheck"

        attribute "dpsEnabled", "enum", ["true", "false"]
        attribute "lastCodeName", "string"
        attribute "audio", "enum", ["high", "low", "silent", "unknown"]
        attribute "autolock", "enum", ["enabled", "disabled", "unknown"]
        attribute "autolockTime", "number"
        attribute "wrongCodeLimit", "number"
        attribute "wrongCodeLockout", "number"
        attribute "operatingMode", "enum", ["normal", "vacation", "privacy", "unknown"]
        attribute "keypad", "enum", ["enabled", "disabled", "unknown"]
        attribute "onetouchlock", "enum", ["enabled", "disabled", "unknown"]
        attribute "ecoMode", "enum", ["enabled", "disabled", "unknown", "unsupported"]
        attribute "minCodeLength", "number"
        attribute "maxCodeLength", "number"

        command "setAutoRelock", [[name: "Auto-relock*", type: "ENUM", constraints: ["enabled", "disabled"]],
                                  [name: "Seconds", type: "NUMBER", description: "5 to 255; first-generation Assure 10 to 127; blank keeps the lock's time"]]
        command "setOperatingMode", [[name: "Mode*", type: "ENUM", constraints: ["normal", "vacation", "privacy"],
                                      description: "Vacation and privacy disable the keypad: no code, guest or other, opens the lock"]]
        command "setSound", [[name: "Level*", type: "ENUM", constraints: ["high", "low", "silent"]]]

        fingerprint mfr: "0129", prod: "800B", deviceId: "0F00", deviceJoinName: "Yale Assure Lever keypad Z-Wave Plus (YRL216-ZW2)"
        fingerprint mfr: "0129", prod: "0004", deviceId: "0800", deviceJoinName: "Yale Assure SL, older Z-Wave module"
        fingerprint mfr: "0129", prod: "8001", deviceId: "0B00", deviceJoinName: "Yale nexTouch wireless touchscreen (NTB610)"
        fingerprint mfr: "0129", prod: "8008", deviceId: "0A00", deviceJoinName: "Yale nexTouch (AUR-NTM-62)"
        fingerprint mfr: "0129", prod: "8104", deviceId: "05D3", deviceJoinName: "Yale Assure Lock 2 push button ZW2 module (YRD430)"
        fingerprint mfr: "0129", prod: "8104", deviceId: "05D5", deviceJoinName: "Yale Assure Lock 2 Touchscreen ZW2 module (YRD450)"
        fingerprint mfr: "0129", prod: "8104", deviceId: "05D1", deviceJoinName: "Yale Assure Lock 2 push button Key ZW2 module(YRD10)"
        fingerprint mfr: "0129", prod: "8104", deviceId: "05D2", deviceJoinName: "Yale Assure Lock 2 Touchscreen Key ZW2 module(YRD420)"
        fingerprint mfr: "0129", prod: "8104", deviceId: "09D3", deviceJoinName: "Yale Assure Lock 2 Touch push button ZW2 (YRD430-F)"
        fingerprint mfr: "0129", prod: "8104", deviceId: "09D5", deviceJoinName: "Yale Assure Lock 2 Touch Touchscreen ZW2 module (YRD450-F)"
        fingerprint mfr: "0129", prod: "8104", deviceId: "09D1", deviceJoinName: "Yale Assure Lock 2 Touch push button Key ZW2 module(YRD10-F)"
        fingerprint mfr: "0129", prod: "8104", deviceId: "09D2", deviceJoinName: "Yale Assure Lock 2 Touch Touchscreen Key ZW2 module(YRD420-F)"
        fingerprint mfr: "0129", prod: "8104", deviceId: "45D3", deviceJoinName: "Yale Assure Lock 2 push button ZW3 module (YRD430)"
        fingerprint mfr: "0129", prod: "8104", deviceId: "45D5", deviceJoinName: "Yale Assure Lock 2 Touchscreen ZW3 module (YRD450)"
        fingerprint mfr: "0129", prod: "8104", deviceId: "45D1", deviceJoinName: "Yale Assure Lock 2 push button Key ZW3 module(YRD410)"
        fingerprint mfr: "0129", prod: "8104", deviceId: "45D2", deviceJoinName: "Yale Assure Lock 2 Touchscreen Key ZW3 module(YRD420)"
        fingerprint mfr: "0129", prod: "8104", deviceId: "49D3", deviceJoinName: "Yale Assure Lock 2 Touch push button ZW3 (YRD430-F)"
        fingerprint mfr: "0129", prod: "8104", deviceId: "49D5", deviceJoinName: "Yale Assure Lock 2 Touch Touchscreen ZW3 module (YRD450-F)"
        fingerprint mfr: "0129", prod: "8104", deviceId: "49D1", deviceJoinName: "Yale Assure Lock 2 Touch push button Key ZW3 module(YRD410-F)"
        fingerprint mfr: "0129", prod: "8104", deviceId: "49D2", deviceJoinName: "Yale Assure Lock 2 Touch Touchscreen Key ZW3 module(YRD420-F)"
    }

    preferences {
        // Lock settings, the door sensor included, mirror the lock: each read-back sets its preference to the lock's value,
        // and Save Preferences writes only those changed from it. Blank until the first read-back
        input name: "dpsMode", type: "enum", title: "Door position sensor (parameter 19)", options: [["on": "On"], ["off": "Off"]]
        input name: "cfgAutoRelock", type: "enum", title: "Auto-relock (parameter 2)", options: [["on": "On"], ["off": "Off"]]
        input name: "cfgAutoRelockTime", type: "number", title: "Auto-relock time, seconds (parameter 3)", range: "5..255",
            description: "5 to 255; first-generation Assure 10 to 127"
        input name: "cfgSound", type: "enum", title: "Sound (parameter 1)", options: [["high": "High"], ["low": "Low"], ["silent": "Silent"]]
        input name: "cfgWrongCodeLimit", type: "number", title: "Wrong-code limit (parameter 4)", range: "1..10",
            description: "Wrong codes in a row before the keypad locks out (1 to 7; first-generation Assure 3 to 10)"
        input name: "cfgWrongCodeLockout", type: "number", title: "Keypad lockout after wrong codes, seconds (parameter 7)", range: "10..180",
            description: "10 to 180; first-generation Assure 10 to 127"
        input name: "cfgOneTouch", type: "enum", title: "One-touch locking (parameter 11)", options: [["on": "On"], ["off": "Off"]]
        input name: "cfgEcoMode", type: "enum", title: "Eco mode (parameter 21)", options: [["on": "On"], ["off": "Off"]],
            description: "Ignored on locks that don't answer parameter 21 (ecoMode unsupported)"
        input name: "optEncrypt", type: "bool", title: "Enable lock code encryption", defaultValue: false
        input name: "readGapSec", type: "number", title: "Seconds between code reads", range: "1..10", defaultValue: 1,
            description: "Pause between slots while reading all codes (the keypad is slower during a read)"
        input name: "activityPause", type: "bool", title: "Pause code reads when someone uses the lock", defaultValue: true
        input name: "txtEnable", type: "bool", title: "Enable descriptionText logging", defaultValue: true
        input name: "debugEnable", type: "bool", title: "Enable debug logging (off after 30 minutes)", defaultValue: false
        input name: "traceEnable", type: "bool", title: "Enable trace logging (off after 30 minutes)", defaultValue: false
    }
}

// --- Lifecycle: none of these deletes, rewrites or clears a code ---

def installed() {
    logInfo "installed: reading status from the lock"
    state.driverVersion = getDriverVersion()
    ensureCodeLength()
    initAttributes()
    refreshMaxCodes()
    runIn(15, "refresh")
    readCodesIfNeeded(30)
}

// The device is removed: drop its entries from hub memory
def uninstalled() {
    String id = "${device.id}"
    CODE_STATE.remove(id)
    READS.remove(id)
    CODE_LOCKS.remove(id)
}

def updated() {
    logInfo "updated: door position sensor ${dpsModeLabel()}"
    state.driverVersion = getDriverVersion()
    ["pendingCodes", "readNext", "readMax", "readRetries", "readMissed", "readUpdated", "readPaused", "readResumeAt", "readBuffered",
     "readActivityMs", "codeSeq", "lastCodeTxAt", "lastSetAt", "activityUntil", "rebuildIncomplete", "lastCodeSlot", "lockGetAt",
     "ownLockAt", "readPausedAt", "dpsConfirmed"].each { state.remove(it) }
    ensureCodeLength()
    initAttributes()
    unschedule("logsOff")
    if (settings.debugEnable || settings.traceEnable) runIn(1800, "logsOff")
    refreshMaxCodes()
    // Chosen settings written, all read back, after the slot count's quiet gap
    withCodeLock { queueSettings(false) }
    readCodesIfNeeded(30)
    // Encryption switched on or off: the same codes, re-stored in the chosen form
    withCodeLock {
        String raw = device.currentValue("lockCodes", true)?.toString()
        if (raw && raw.startsWith("{") == (settings.optEncrypt == true)) {
            Map codes = loadLockCodes()
            if (codes != null) publishLockCodes(codes)
        }
    }
}

def configure() {
    logInfo "configure: lifeline, door position sensor ${dpsModeLabel()}, lock settings, status"
    state.driverVersion = getDriverVersion()
    ensureCodeLength()
    initAttributes()
    List cmds = [
        zwave.associationV1.associationSet(groupingIdentifier: 1, nodeId: zwaveHubNodeId),
        zwave.associationV1.associationGet(groupingIdentifier: 1),
        zwave.doorLockV1.doorLockOperationGet(),
        zwave.batteryV1.batteryGet(),
        zwave.userCodeV1.usersNumberGet(),
    ]
    cs().lockGetAt = now()
    sendCmds(cmds)
    // The slot count Get (last of these) is a code command: settings wait out its quiet gap
    cs().lastCodeTxAt = now() + (cmds.size() - 1) * 500L
    // Changed settings written, all read back, queued around code traffic
    withCodeLock { queueSettings(true) }
    readCodesIfNeeded(10)
}

// The slot count only (maxCodes), so it is current before any code refresh; starts no read
private void refreshMaxCodes() {
    withCodeLock {
        // Not into a Set's quiet gap, nor ahead of a held one
        int wait = setQueued() ? QUIET_SEC : setQuietLeft()
        if (wait > 0) runIn(wait, "maxCodesLater")
        else sendCodeCmds([zwave.userCodeV1.usersNumberGet()])
    }
}

def maxCodesLater() {
    refreshMaxCodes()
}

// A full read keeps the keypad slow for minutes: only when lockCodes was never set or can't be read
private void readCodesIfNeeded(int secs) {
    String raw = device.currentValue("lockCodes", true)?.toString()
    if (raw && loadLockCodes() != null) return
    logInfo "${device.displayName}: lockCodes ${raw ? "can't be read" : 'not set'}; reading codes in ${secs} s"
    runIn(secs, "getCodes")
}

// Seconds between slot reads (preference, 1 to 10). A read collecting into memory (lockCodes
// unset, empty or unreadable) always runs at 1 s: until it ends lockCodes shows no codes, and
// the Integration app gives a lock slots x 3 s before taking that as its answer
private int readGap() {
    if (cs().readBuffered == true) return 1
    def v = settings.readGapSec
    Integer g = "${v}".isInteger() ? "${v}".toInteger() : 1
    return Math.min(Math.max(g, 1), 10)
}

private int readTimeoutSec() {
    return readGap() + READ_TIMEOUT_SEC
}

def refresh() {
    logDebug "refresh"
    cs().lockGetAt = now()
    sendCmds([
        zwave.doorLockV1.doorLockOperationGet(),
        zwave.batteryV1.batteryGet(),
    ])
    withCodeLock {
        REFRESH_PARAMS.findAll { paramSupported(it as int) }.each { queueConfig(it as int, null) }
        flushConfig()
    }
}

// Health Check: the lock state, as refresh asks it (not counted as someone at the lock)
def ping() {
    logDebug "ping"
    cs().lockGetAt = now()
    sendCmds([zwave.doorLockV1.doorLockOperationGet()])
}

def logsOff() {
    log.info "${device.displayName}: debug and trace logging off"
    device.updateSetting("debugEnable", [value: "false", type: "bool"])
    device.updateSetting("traceEnable", [value: "false", type: "bool"])
}

// Lock Code Manager reads codeLength as the most digits a PIN may have: a missing or invalid
// value (another driver can leave 0) becomes 8, Yale's longest; a valid 4..8 is never changed
private void ensureCodeLength() {
    String raw = device.currentValue("codeLength", true)?.toString()
    Integer len = raw?.isNumber() ? (raw as BigDecimal).intValue() : null
    if (len != null && len >= 4 && len <= 8 && raw ==~ /\d+(\.0+)?/) return
    logInfo "${device.displayName}: codeLength ${raw ?: 'not set'} is not 4 to 8; set to 8"
    sendEvent(name: "codeLength", value: 8)
}

private String dpsModeLabel() {
    return [on: "on", off: "off"][settings.dpsMode] ?: "not read yet"
}

// Health Check interval, Yale's code lengths (4 to 8 digits) and, if never set, tamper clear
private void initAttributes() {
    sendEvent(name: "checkInterval", value: CHECK_INTERVAL_SEC, unit: "s")
    sendEvent(name: "minCodeLength", value: 4)
    sendEvent(name: "maxCodeLength", value: 8)
    if (device.currentValue("tamper") == null) sendEvent(name: "tamper", value: "clear")
    if (!paramSupported(DPS_PARAM) && device.currentValue("dpsEnabled") != "false") {
        sendEvent(name: "dpsEnabled", value: "false", descriptionText: "${device.displayName} has no door position sensor parameter")
    }
    if (!paramSupported(ECO_PARAM) && device.currentValue("ecoMode") != "unsupported") {
        sendEvent(name: "ecoMode", value: "unsupported", descriptionText: "${device.displayName} eco mode is not supported")
    }
}

// The lock's product type from the device data (Hubitat stores it in decimal, such as 32769;
// 0x8001 and 800B are accepted too). Four bare digits could be hex or decimal: only when both read the same
private Integer productType() {
    String raw = device.getDataValue("deviceType")?.toString()?.trim()
    if (!raw) return null
    if (raw ==~ /(?i)0x[0-9a-f]{1,4}/) return Integer.parseInt(raw.substring(2), 16)
    if (raw ==~ /(?i)[0-9a-f]*[a-f][0-9a-f]*/ && raw.length() == 4) return Integer.parseInt(raw, 16)
    if (!(raw ==~ /\d{1,5}/)) return null
    if (raw.length() == 4 && Integer.parseInt(raw, 16) != raw.toInteger()) return null
    return raw.toInteger()
}

// A configuration parameter the lock has; true on any model not listed in MODELS
private boolean paramSupported(int param) {
    Map m = MODELS[productType()] as Map
    return m == null || param in (m.params as List)
}

private boolean paramWritable(int param) {
    Map m = MODELS[productType()] as Map
    return paramSupported(param) && !(param in ((m?.readOnly ?: []) as List))
}

// Lowest and highest value of a numeric parameter on this model
private List configRange(int param) {
    Map m = MODELS[productType()] as Map
    return ((m?.ranges as Map)?.get(param) ?: CONFIG_RANGES[param]) as List
}

// --- Lock settings (configuration parameters) ---

// Caller holds the code lock. Every parameter is read back. A setting is written only when its
// preference differs from the value last read back from the lock (the preferences mirror the
// lock), so re-saving the page or a remote Configure sends nothing new; before the first
// read-back nothing is written. The door sensor (parameter 19) works the same way.
// A write already queued (a command) stays unless this save changes the same parameter.
// Configure also asks parameter 21 on a lock taken not to have eco mode, as a way back
private void queueSettings(boolean configure) {
    Map old = (cs().configQueue ?: [:]) as Map
    // Operating mode was a preference in 0.2.0 to 0.2.5: a value left from then is never used
    if (settings.cfgOperatingMode != null) {
        device.removeSetting("cfgOperatingMode")
        logInfo "${device.displayName}: old operating mode preference removed; use the setOperatingMode command (the mode is shown in operatingMode)"
    }
    boolean noEco = ecoUnsupported()
    if (noEco && settings.cfgEcoMode) logInfo "${device.displayName}: eco mode preference ignored: this lock does not answer parameter 21"
    Map chosen = [:]
    CONFIG_PREFS.each { param, pref ->
        if (!paramWritable(param as int)) {
            // Said only for a value set by hand (a read-only setting's preference mirrors the lock)
            Integer last = lastRead(param as int)
            String c = pref && settings[pref] != null ? "${settings[pref]}".trim() : ""
            boolean supported = paramSupported(param as int)
            if (c && (!supported || (last != null && c != "${mirrorValue(param as int, last)}"))) {
                logInfo "${device.displayName}: ${CONFIG_LABELS[param]}: ${supported ? 'read only' : 'not supported'} on this lock; not written"
            }
            return
        }
        if (noEco && param == ECO_PARAM) return
        chosen[param] = pref ? changedByte(param as int, settings[pref]) : null
    }
    Map q = [:]
    old.each { k, v -> if (v != null && chosen[k] == null && paramWritable(k as int) && !(noEco && k == ECO_PARAM)) q[k] = v }
    cs().configQueue = q
    CONFIG_PREFS.each { param, pref ->
        if (!paramSupported(param as int)) return
        if (noEco && param == ECO_PARAM) {
            if (configure) queueConfig(ECO_PARAM, null)
            return
        }
        queueConfig(param as int, chosen[param] as Integer)
    }
    flushConfig()
}

// Caller holds the code lock. The byte to write for a preference, or null: blank, no read-back
// yet, or the same as the lock's value. An invalid value logs a warning
private Integer changedByte(int param, choice) {
    String c = choice == null ? "" : "${choice}".trim()
    if (c == "" || c == "null") return null
    Integer last = settledValue(param)
    if (last == null) {
        // Not read back since the hub started (or ever): never written, so a write lost in a
        // reboot is not sent again. If the page shows a change from the attribute, say so
        def shown = param == DPS_PARAM ? ["true": "on", "false": "off"][device.currentValue("dpsEnabled")?.toString()] : device.currentValue(CONFIG_ATTRS[param] as String)
        Integer was = shown == null ? null : encodeChoice(param, shown)
        Integer want = encodeChoice(param, c)
        if (was != null && want != null && was != want) {
            logInfo "${device.displayName}: ${CONFIG_LABELS[param]}: not read back since the hub started, so not written; reading it now (the preference will show the lock's value; set it again then)"
        }
        return null
    }
    if (c == "${mirrorValue(param, last)}") return null
    Integer v = configByte(param, choice)
    return v != null && v != last ? v : null
}

// The value last read back, from hub memory only: null after a hub reboot until the next
// read-back (the attribute may predate a write that was lost)
private Integer lastRead(int param) {
    return ((cs().configRead ?: [:]) as Map)[param] as Integer
}

// Caller holds the code lock. What a save or command compares with: a value just written and
// not yet confirmed (awaiting its read-back, or its re-read after a mismatch) counts as the
// lock's value until that resolves, so it is never sent twice; otherwise the last read-back
private Integer settledValue(int param) {
    Integer pending = ((cs().configRecheck ?: [:]) as Map)[param] as Integer
    if (pending == null) pending = ((cs().configWanted ?: [:]) as Map)[param] as Integer
    return pending != null ? pending : lastRead(param)
}

// The preference value for a value read back; null when it isn't in Yale's table
private def mirrorValue(int param, int value) {
    def shown = configShown(param, value)
    if (shown == "unknown") return null
    if (param in ONOFF_PARAMS) return shown == "enabled" ? "on" : "off"
    return shown
}

// The byte for a choice, or null (invalid, or a sound level on an unknown model); no logging
private Integer encodeChoice(int param, choice) {
    String c = choice == null ? "" : "${choice}".trim().toLowerCase()
    if (c == "" || c == "leave" || c == "null") return null
    if (param in ONOFF_PARAMS) return [on: 255, enabled: 255, off: 0, disabled: 0][c] as Integer
    if (param == MODE_PARAM) return MODES[c] as Integer
    if (param == SOUND_PARAM) return soundEncoding()?.get(c) as Integer
    List range = configRange(param)
    Integer n = c ==~ /\d+(\.0+)?/ ? (c as BigDecimal).intValue() : null
    return n != null && n >= (range[0] as int) && n <= (range[1] as int) ? n : null
}

// The byte to write for a preference or command choice; null for blank or "leave". An invalid
// choice logs a warning and is not sent
private Integer configByte(int param, choice) {
    String c = choice == null ? "" : "${choice}".trim().toLowerCase()
    if (c == "" || c == "leave" || c == "null") return null
    if (param == SOUND_PARAM && soundEncoding() == null) {
        log.warn "${device.displayName}: ${CONFIG_LABELS[param]}: the lock's product type is not known, so the level can't be encoded; not sent"
        return null
    }
    Integer v = encodeChoice(param, c)
    if (v == null) log.warn "${device.displayName}: ${CONFIG_LABELS[param]}: ${choice} is not a valid value; not sent"
    return v
}

// Sound encoding by model, from the product type. Only the fingerprinted product types are
// known; anything else is null
private Map soundEncoding() {
    Integer prod = productType()
    if (prod in COMMERCIAL_PRODS) return SOUND_COMMERCIAL
    if (prod in RESIDENTIAL_PRODS) return SOUND_RESIDENTIAL
    if (prod in TWO_LEVEL_PRODS) return SOUND_TWO_LEVEL
    return null
}

// Caller holds the code lock. A Get for the parameter, with a Set first when value is given;
// a later Get-only request never drops a queued Set
private void queueConfig(int param, Integer value) {
    Map q = (cs().configQueue ?: [:]) as Map
    if (value != null || !q.containsKey(param)) q[param] = value
    cs().configQueue = q
}

// Caller holds the code lock. Sends the queued configuration commands now if they may go,
// else schedules another try
private void flushConfig() {
    Map q = cs().configQueue as Map
    if (!q) return
    // Never a Get for a parameter the model doesn't have, nor a Set for one it only reads
    q = q.findAll { k, v -> paramSupported(k as int) }.collectEntries { k, v -> [(k): paramWritable(k as int) ? v : null] }
    cs().configQueue = q
    if (!q) return
    int wait = configWait()
    if (wait > 0) {
        runIn(wait, "configLater")
        return
    }
    cs().remove("configQueue")
    Map wanted = (cs().configWanted ?: [:]) as Map
    Map recheck = (cs().configRecheck ?: [:]) as Map
    List cmds = []
    // Parameters asked after 21 in this batch: only their answers show the lock was awake for 21
    List afterEco = null
    q.each { k, v ->
        int param = k as int
        if (afterEco != null) afterEco << param
        if (v != null) {
            cmds << zwave.configurationV1.configurationSet(parameterNumber: param, size: 1, configurationValue: [v as int])
            wanted[param] = v as int
            // A new write: an earlier write's pending re-check no longer applies
            recheck.remove(param)
            if (param == MODE_PARAM && v != 0) {
                log.warn "${device.displayName}: operating mode set to ${MODES.find { mk, mv -> mv == v }?.key}: the keypad will be disabled and guest codes will not open the lock until it is set back to normal"
            }
        }
        cmds << zwave.configurationV1.configurationGet(parameterNumber: param)
        if (param == ECO_PARAM) {
            cs().ecoGetAt = now()
            afterEco = []
            runIn(ECO_CHECK_SEC, "ecoCheck")
        }
    }
    if (afterEco != null) {
        cs().ecoAfter = afterEco
        cs().remove("ecoLaterAnsweredAt")
    }
    cs().configWanted = wanted
    cs().configRecheck = recheck
    // Treated like a code Set: no code command until the quiet gap after the last of these
    long last = now() + (cmds.size() - 1) * 500L
    cs().lastCodeTxAt = last
    cs().lastSetAt = last
    sendCmds(cmds)
}

def recheckConfig() {
    withCodeLock {
        ((cs().configRecheck ?: [:]) as Map).keySet().each { queueConfig(it as int, null) }
        flushConfig()
    }
}

private boolean ecoUnsupported() {
    return device.getDataValue("ecoMode") == "unsupported"
}

// Parameter 21 asked and not answered while the lock answered a parameter sent after it in the
// same batch (so it was awake for 21): after 2 such Gets the lock is taken not to have eco mode
def ecoCheck() {
    withCodeLock {
        long askedAt = (cs().ecoGetAt ?: 0) as long
        if (((cs().ecoAnsweredAt ?: 0) as long) >= askedAt) return
        if (((cs().ecoLaterAnsweredAt ?: 0) as long) < askedAt) {
            logDebug "eco mode (parameter 21): no answer, but nothing sent after it answered either; not counted"
            return
        }
        int misses = ((cs().ecoMisses ?: 0) as int) + 1
        cs().ecoMisses = misses
        logDebug "eco mode (parameter 21): no answer (${misses})"
        if (misses < ECO_MISSES || ecoUnsupported()) return
        device.updateDataValue("ecoMode", "unsupported")
        Map q = cs().configQueue as Map
        if (q?.get(ECO_PARAM) != null) q[ECO_PARAM] = null
        sendEvent(name: "ecoMode", value: "unsupported", descriptionText: "${device.displayName} eco mode is not supported")
        logInfo "${device.displayName}: eco mode (parameter 21) not answered ${misses} times; taken as unsupported, no longer read or written (Configure asks once more)"
    }
}

def configLater() {
    withCodeLock { flushConfig() }
}

// Caller holds the code lock. Seconds until configuration commands may go (0: now). Never while
// a code read is sending its Gets or is paused for someone at the lock (a code-change pause or
// the read's end sends them; 60 s is a backstop), while a set or delete is waiting or
// unconfirmed, or within the quiet gap after a code command
private int configWait() {
    if (cs().readNext != null && readRunning()) {
        if (!cs().readPaused) return 60
        long activity = ((cs().activityUntil ?: 0) as long) - now()
        if (activity > 0) return Math.max(QUIET_SEC, Math.ceil(activity / 1000d) as int)
    }
    if (livePending()) return QUIET_SEC
    long left = QUIET_SEC * 1000L - (now() - ((cs().lastCodeTxAt ?: 0) as long))
    return left > 0 ? Math.max(1, Math.ceil(left / 1000d) as int) : 0
}

// What a read-back value means; "unknown" for anything outside Yale's table
private def configShown(int param, int value) {
    if (param in ONOFF_PARAMS) return value == 255 ? "enabled" : (value == 0 ? "disabled" : "unknown")
    if (param == MODE_PARAM) return MODES.find { k, v -> v == value }?.key ?: "unknown"
    if (param == SOUND_PARAM) {
        Map enc = soundEncoding()
        // Low is 2 on every model; high and silent need the model
        if (enc == null) return value == 2 ? "low" : "unknown"
        return enc.find { k, v -> v == value }?.key ?: (value == 2 ? "low" : "unknown")
    }
    List range = configRange(param)
    return value >= (range[0] as int) && value <= (range[1] as int) ? value : "unknown"
}

// Commands write only a value that differs from the last read-back (or when none is known);
// the read-back then updates the preference
private void configCommand(Map writes) {
    withCodeLock {
        writes.each { param, value ->
            if (!paramWritable(param as int)) {
                log.warn "${device.displayName}: ${CONFIG_LABELS[param]} can't be set on this lock; not sent"
                return
            }
            Integer last = settledValue(param as int)
            if (last != null && last == (value as Integer)) logInfo "${device.displayName}: ${CONFIG_LABELS[param]} is already ${value}; not sent"
            else queueConfig(param as int, value as Integer)
        }
        flushConfig()
    }
}

// Commands for apps, validated and queued like the preferences
def setAutoRelock(enabled, seconds = null) {
    String on = "${enabled}".trim().toLowerCase()
    if (!(on in ["enabled", "disabled", "on", "off"])) {
        log.warn "${device.displayName}: setAutoRelock: ${enabled} is not enabled or disabled; not sent"
        return
    }
    Map writes = [2: configByte(2, on)]
    if (seconds != null && "${seconds}".trim()) {
        Integer secs = configByte(3, seconds)
        if (secs == null) return
        writes[3] = secs
    }
    logInfo "${device.displayName}: setting auto-relock ${writes[2] ? 'on' : 'off'}${writes[3] != null ? ', ' + writes[3] + ' s' : ''}"
    configCommand(writes)
}

def setOperatingMode(mode) {
    String m = "${mode}".trim().toLowerCase()
    if (!MODES.containsKey(m)) {
        log.warn "${device.displayName}: setOperatingMode: ${mode} is not normal, vacation or privacy; not sent"
        return
    }
    logInfo "${device.displayName}: setting operating mode ${m}"
    configCommand([8: configByte(MODE_PARAM, m)])
}

def setSound(level) {
    String l = "${level}".trim().toLowerCase()
    if (!(l in ["high", "low", "silent"])) {
        log.warn "${device.displayName}: setSound: ${level} is not high, low or silent; not sent"
        return
    }
    Integer v = configByte(SOUND_PARAM, l)
    if (v == null) return
    logInfo "${device.displayName}: setting sound ${l}"
    configCommand([1: v])
}

// --- Z-Wave parsing ---

def parse(String description) {
    // A lock switched from another driver may have no codeLength until Configure
    if (cs().codeLengthChecked == null) {
        cs().codeLengthChecked = true
        ensureCodeLength()
    }
    if (settings.traceEnable) logTrace "parse: ${safeRaw(description)}"
    def cmd = zwave.parse(description, CC_VERSIONS)
    if (cmd) zwaveEvent(cmd)
    else logDebug "parse: not parsed"
    return null
}

// Never throws, and never puts the frame in an exception message
private String safeRaw(String description) {
    try { return redactRaw(description) } catch (Exception e) { return "payload: (hidden)" }
}

// Raw frames are logged only for known-safe reports; every other payload (user codes,
// entry control, door lock logging, encapsulated frames...) is hidden
private String redactRaw(String description) {
    if (description == null) return null
    String command = (description =~ /command: ([0-9A-Fa-f]{4})/).with { it.find() ? it.group(1).toUpperCase() : "" }
    List bytes = []
    def pm = description =~ /payload: ([0-9A-Fa-f ]*)/
    if (pm.find()) bytes = pm.group(1).trim().split(/\s+/).findAll { it }.collect { Integer.parseInt(it, 16) }
    return safeFrame(command, bytes) ? description : description.replaceAll(/payload: [0-9A-Fa-f ]*/, "payload: (hidden) ")
}

private boolean safeFrame(String command, List b) {
    if (command == "8003" || command == "6203") return true            // battery, door lock operation report
    if (command == "7006") return b && b[0] in CONFIG_PREFS.keySet()       // configuration report, the lock settings only
    // Notification report: door and lock events of type 6 with no event parameters
    if (command == "7105" && b.size() >= 6 && b[4] == 6 && b[5] in [1, 2, 3, 4, 5, 9, 0x16, 0x17]) return b.size() == 6 || (b[6] & 0x1F) == 0
    return false
}

def zwaveEvent(hubitat.zwave.commands.supervisionv1.SupervisionGet cmd) {
    def inner = cmd.encapsulatedCommand(CC_VERSIONS)
    if (inner) zwaveEvent(inner)
    sendCmds([zwave.supervisionV1.supervisionReport(sessionID: cmd.sessionID, reserved: 0, moreStatusUpdates: false, status: 0xFF, duration: 0)])
}

def zwaveEvent(hubitat.zwave.commands.doorlockv1.DoorLockOperationReport cmd) {
    int mode = (cmd.doorLockMode ?: 0) as int
    logDebug "DoorLockOperationReport: mode ${mode}, doorCondition ${cmd.doorCondition}"
    // Not an answer to our own Get: someone used the lock
    if (now() - ((cs().lockGetAt ?: 0) as long) > 15000) userActivity(true)
    String value = mode == 0xFF ? "locked" : (mode == 0xFE ? "unknown" : "unlocked")
    sendEvent(name: "lock", value: value, descriptionText: "${device.displayName} is ${value}")
    // Bit 0 reads "open" on a lock without a sensor: used only once the sensor is confirmed
    if (dpsConfirmed() && cmd.doorCondition != null) setContact(((cmd.doorCondition as int) & 0x01) ? "closed" : "open", "lock status")
}

def zwaveEvent(hubitat.zwave.commands.alarmv2.AlarmReport cmd) {
    logDebug "AlarmReport: alarmType ${cmd.alarmType}, alarmLevel ${cmd.alarmLevel}, notification ${cmd.zwaveAlarmType}, event ${cmd.zwaveAlarmEvent}"
    handleAlarm(cmd.zwaveAlarmType as Integer, cmd.zwaveAlarmEvent as Integer, cmd.alarmType as Integer, cmd.alarmLevel as Integer, cmd.eventParameter as List)
}

def zwaveEvent(hubitat.zwave.commands.notificationv3.NotificationReport cmd) {
    logDebug "NotificationReport: notification ${cmd.notificationType}, event ${cmd.event}, alarmType ${cmd.v1AlarmType}, alarmLevel ${cmd.v1AlarmLevel}"
    handleAlarm(cmd.notificationType as Integer, cmd.event as Integer, cmd.v1AlarmType as Integer, cmd.v1AlarmLevel as Integer, cmd.eventParameter as List)
}

def zwaveEvent(hubitat.zwave.commands.configurationv1.ConfigurationReport cmd) {
    int param = cmd.parameterNumber as int
    // configurationValue holds the raw byte: scaledConfigurationValue is signed (255 reads -1)
    int value = cmd.configurationValue ? ((cmd.configurationValue[0] as int) & 0xFF) : ((cmd.scaledConfigurationValue ?: 0) as int) & 0xFF
    Map r = withCodeLock {
        Map recheck = (cs().configRecheck ?: [:]) as Map
        Map got = [asked: (cs().configWanted as Map)?.remove(param), again: recheck.remove(param)]
        // Written, but the lock reports something else: read once more before reporting it
        // (dev hub: the first read-back after a write can still show the old value)
        if (got.asked != null && got.asked != value) recheck[param] = got.asked
        cs().configRecheck = recheck
        Map read = (cs().configRead ?: [:]) as Map
        read[param] = value
        cs().configRead = read
        if (param in ((cs().ecoAfter ?: []) as List)) cs().ecoLaterAnsweredAt = now()
        if (param == ECO_PARAM) {
            cs().ecoAnsweredAt = now()
            cs().remove("ecoMisses")
        }
        got
    } as Map
    Integer asked = r?.asked as Integer
    boolean recheck = false
    if (asked != null && asked != value) {
        logDebug "${CONFIG_LABELS[param]}: written ${asked}, read ${value}; reading it again in ${RECHECK_SEC} s"
        runIn(RECHECK_SEC, "recheckConfig")
        asked = null
        recheck = true
    } else if (r?.again != null) {
        asked = r.again as Integer
    }
    if (param == ECO_PARAM && ecoUnsupported()) device.removeDataValue("ecoMode")
    // The preference shows the lock's value (not while a re-read is due: it may be stale)
    if (!recheck) mirrorPref(param, value)
    if (param != DPS_PARAM) {
        settingReport(param, value, asked)
        return
    }
    boolean on = value == 255
    // Read back off: door notifications seen earlier no longer confirm the sensor
    if (!on) cs().remove("doorSeen")
    sendEvent(name: "dpsEnabled", value: on ? "true" : "false", descriptionText: "${device.displayName} door position sensor is ${on ? 'on' : 'off'}")
    log.info "${device.displayName}: door position sensor (parameter 19) is ${on ? 'on' : 'off'} (value ${value})"
    if (asked != null && asked != value) log.warn "${device.displayName}: ${CONFIG_LABELS[param]} was set to ${asked} but the lock reports ${value}"
}

// Sets the setting's preference to the value read back (blank when it isn't in Yale's table).
// updateSetting doesn't run updated(); and as the preference then equals the last read-back,
// a save writes nothing for it, so this can't loop
private void mirrorPref(int param, int value) {
    String pref = CONFIG_PREFS[param] as String
    if (!pref) return
    def m = mirrorValue(param, value)
    def cur = settings[pref]
    if (m == null) {
        if (cur != null) device.removeSetting(pref)
    } else if (cur?.toString() != m.toString()) {
        device.updateSetting(pref, [value: m, type: CONFIG_RANGES[param] ? "number" : "enum"])
    }
}

private void settingReport(int param, int value, Integer asked) {
    String attr = CONFIG_ATTRS[param]
    if (!attr) {
        logDebug "ConfigurationReport: parameter ${param} = ${value}"
        return
    }
    def shown = configShown(param, value)
    logDebug "ConfigurationReport: parameter ${param} = ${value} (${shown})"
    if (asked != null && asked != value) log.warn "${device.displayName}: ${CONFIG_LABELS[param]} was set to ${asked} but the lock reports ${value}"
    // A number attribute never holds "unknown": its last good value stays
    if (shown == "unknown" && CONFIG_RANGES[param]) {
        log.warn "${device.displayName}: ${CONFIG_LABELS[param]}: the lock reports ${value}, which is not in Yale's range; ${attr} left as it was"
        return
    }
    if (shown == "unknown") log.warn "${device.displayName}: ${CONFIG_LABELS[param]}: the lock reports ${value}, which is not in Yale's table; shown as unknown"
    String desc = "${device.displayName} ${CONFIG_LABELS[param]} is ${shown}"
    if (device.currentValue(attr)?.toString() != shown.toString()) logInfo desc
    Map evt = [name: attr, value: shown, descriptionText: desc]
    if (param in [3, 7]) evt.unit = "s"
    sendEvent(evt)
    if (param == MODE_PARAM) {
        String keypad = shown == "normal" ? "enabled" : (shown == "unknown" ? "unknown" : "disabled")
        sendEvent(name: "keypad", value: keypad, descriptionText: "${device.displayName} keypad is ${keypad}")
        // Every time, not only on a change: a "normal" lost from the queue (hub reboot) shows up
        if (shown != "normal") {
            log.warn "${device.displayName}: the lock is in ${shown} operating mode (value ${value}): the keypad may be disabled and guest codes may not open it. The driver never changes this on its own; set Operating mode to Normal to restore the keypad."
        }
    }
}

def zwaveEvent(hubitat.zwave.commands.batteryv1.BatteryReport cmd) {
    // 0xFF is the low battery warning
    int percent = (cmd.batteryLevel as int) == 0xFF ? 1 : (cmd.batteryLevel as int)
    String desc = "${device.displayName} battery is ${percent}%"
    logInfo desc
    sendEvent(name: "battery", value: percent, unit: "%", descriptionText: desc)
}

def zwaveEvent(hubitat.zwave.commands.usercodev1.UsersNumberReport cmd) {
    int supported = (cmd.supportedUsers ?: 0) as int
    int max = supported > 0 ? Math.min(supported, MAX_SLOT) : MAX_SLOT
    logDebug "UsersNumberReport: lock supports ${supported} codes, maxCodes ${max}"
    sendEvent(name: "maxCodes", value: max)
    withCodeLock { if (cs().readNext == 0) startSlotRead(max) }
}

def zwaveEvent(hubitat.zwave.commands.usercodev1.UserCodeReport cmd) {
    int slot = cmd.userIdentifier as int
    int status = cmd.userIdStatus as int
    logDebug "UserCodeReport: slot ${slot}, status ${status}"
    withCodeLock {
        if (slot >= 1 && slot <= MAX_SLOT) applyCodeReport(slot, status, cmd.userCode?.toString())
        if (cs().readNext && cs().readNext == slot) {
            cs().readMissed = 0
            advanceRead(slot)
        }
        maybeResume()
    }
}

// Ids only: a command's text can carry a code
def zwaveEvent(hubitat.zwave.Command cmd) {
    String id
    try { id = "command class ${cmd.commandClassId}, command ${cmd.commandId}" } catch (Exception e) { id = "command" }
    logDebug "unhandled ${id}"
}

// --- Notifications (Access Control) and legacy Yale alarm types ---

private void handleAlarm(Integer type, Integer event, Integer v1Type, Integer v1Level, List params) {
    // Yale alarm 131: a code entered for a disabled user, or while the keypad is disabled
    // (vacation or privacy mode). The lock refused it; it comes with event 0xFE, never an unlock
    if (v1Type == 131) {
        userActivity(false)
        logInfo "${device.displayName}: keypad code for slot ${v1Level} refused (keypad or user disabled)"
        return
    }
    if (type == 6 && event) {
        accessControl(event, v1Type, v1Level, params)
    } else if (type == 8 && event) {
        log.warn "${device.displayName}: battery notification (event ${event})"
        sendCmds([zwave.batteryV1.batteryGet()])
    } else if (type == 7 && event) {
        userActivity(false)
        tamperDetected(v1Type == 161 ? tamperReason(v1Level) : "home security notification (event ${event})")
    } else {
        legacyAlarm(v1Type, v1Level)
    }
}

private void accessControl(int event, Integer v1Type, Integer v1Level, List params) {
    // Keypad, thumb-turn and manual use, keypad lockout; not door, RF or code-change events
    if (event in [0x01, 0x02, 0x05, 0x06, 0x10, 0x11, 0x13, 0xFE]) userActivity(event in [0x01, 0x02])
    switch (event) {
        case 0x01: lockEvent("locked", "physical", "was locked manually"); break
        case 0x02: lockEvent("unlocked", "physical", "was unlocked manually"); break
        case 0x03: lockEvent("locked", "digital", "was locked digitally"); break
        case 0x04: lockEvent("unlocked", "digital", "was unlocked digitally"); break
        case 0x05: lockEvent("locked", "physical", "was locked via keypad"); break
        case 0x06:
            // Some Yale modules report fingerprint unlocks as keypad unlocks with legacy type 0x91
            if (v1Type == 0x91) fingerprintUnlock()
            else codeUnlock(eventSlot(v1Level, params))
            break
        case 0x07: case 0x08: case 0x0A: case 0x0B:
            lockEvent("unknown", "physical", "is jammed or not fully locked")
            log.warn "${device.displayName} is jammed or not fully locked (event ${event})"
            break
        case 0x09: lockEvent("locked", "physical", "was auto-locked"); break
        case 0x0C:
            codesWiped()
            break
        // Keypad temporarily disabled, or too many wrong codes: the wrong-code limit was reached
        case 0x10: case 0x13: tamperDetected(TAMPER_LEVELS[1] as String); break
        case 0x0D: codeChangeNotice(noticeSlot(v1Type, v1Level, params), false); break
        case 0x0E: codeChangeNotice(noticeSlot(v1Type, v1Level, params), true); break
        case 0x0F: duplicateCode(eventSlot(v1Level, params) ?: (cs().lastCodeSlot as Integer)); break
        case 0x16: doorNotification("open"); break
        case 0x17: doorNotification("closed"); break
        case 0xFE:
            // Only a lock with a fingerprint reader unlocks this way; on others the event is not an unlock
            if (hasFingerprint()) fingerprintUnlock()
            else logDebug "access control event 0xFE (alarm type ${v1Type}); no fingerprint reader, lock state unchanged"
            break
        default: logDebug "access control event ${event} not handled"
    }
}

private void legacyAlarm(Integer type, Integer level) {
    if (type in [18, 19, 21, 22, 161]) userActivity(type in [21, 22])
    switch (type) {
        case 9: case 17: case 23: case 26:
            lockEvent("unknown", "physical", "is jammed")
            log.warn "${device.displayName} is jammed (alarm type ${type})"
            break
        case 18: lockEvent("locked", "physical", "was locked via keypad"); break
        case 19: codeUnlock(level); break
        case 21: lockEvent("locked", "physical", "was locked manually"); break
        case 22: lockEvent("unlocked", "physical", "was unlocked manually"); break
        case 24: lockEvent("locked", "digital", "was locked digitally"); break
        case 25: lockEvent("unlocked", "digital", "was unlocked digitally"); break
        case 27: lockEvent("locked", "physical", "was auto-locked"); break
        case 32:
            codesWiped()
            break
        case 33: codeChangeNotice(level ?: 0, false); break
        case 112: codeChangeNotice(level ?: 0, true); break
        case 113: duplicateCode(level ?: (cs().lastCodeSlot as Integer)); break
        case 43:
            if (level == 0) doorNotification("open")
            else if (level == 1) doorNotification("closed")
            break
        case 161: tamperDetected(tamperReason(level)); break
        case 130: case 167: case 168: case 169:
            logInfo "${device.displayName}: battery alarm (type ${type}); reading battery"
            sendCmds([zwave.batteryV1.batteryGet()])
            break
        case null: case 0: break
        default: logDebug "alarm type ${type} not handled"
    }
}

private String tamperReason(Integer level) {
    return TAMPER_LEVELS[level] ?: "alarm type 161 level ${level}"
}

// The lock never reports the end of a tamper: clear after 60 s, re-armed by another alert
private void tamperDetected(String why) {
    String desc = "${device.displayName} tamper alert: ${why}"
    log.warn desc
    sendEvent(name: "tamper", value: "detected", descriptionText: desc, isStateChange: true)
    runIn(TAMPER_CLEAR_SEC, "tamperClear")
}

def tamperClear() {
    String desc = "${device.displayName} tamper alert cleared"
    logInfo desc
    sendEvent(name: "tamper", value: "clear", descriptionText: desc)
}

// The slot of a code event: the user id of an embedded User Code Report (63 03 <slot> ...),
// else a single event parameter, else the legacy alarm level
private Integer eventSlot(Integer v1Level, List params) {
    List b = (params ?: []).collect { (it as int) & 0xFF }
    if (b.size() >= 3 && b[0] == 0x63 && b[1] == 0x03) return b[2]
    if (b.size() == 1) return b[0]
    return v1Level
}

private void lockEvent(String value, String type, String what) {
    String desc = "${device.displayName} ${what}"
    logInfo desc
    sendEvent(name: "lock", value: value, type: type, descriptionText: desc, isStateChange: true)
}

// Assure Lock 2 Touch (fingerprint) modules, from the device id in the device data
private boolean hasFingerprint() {
    String raw = device.getDataValue("deviceId")?.toString()?.trim()
    if (!raw) return false
    Integer id = null
    if (raw ==~ /(?i)0x[0-9a-f]{4}/) id = Integer.parseInt(raw.substring(2), 16)
    else if (raw ==~ /\d{1,5}/) id = raw.toInteger()
    return id in FINGERPRINT_IDS
}

private void fingerprintUnlock() {
    String desc = "${device.displayName} was unlocked by fingerprint"
    logInfo desc
    sendEvent(name: "lock", value: "unlocked", type: "physical", descriptionText: desc, isStateChange: true)
    sendEvent(name: "lastCodeName", value: "Fingerprint", isStateChange: true)
}

private void codeUnlock(Integer slot) {
    boolean user = slot != null && slot >= 1 && slot <= MAX_SLOT
    Map entry = user ? ((loadLockCodes() ?: [:])[slot.toString()] as Map) : null
    String name = user ? (entry?.name ?: "code #${slot}") : (slot == null ? "unknown code" : "master code")
    String desc = "${device.displayName} was unlocked by ${name}"
    Map evt = [name: "lock", value: "unlocked", type: "physical", descriptionText: desc, isStateChange: true]
    if (user) evt.data = encodeData([("${slot}".toString()): entry?.code != null ? [name: name, code: entry.code] : [name: name]])
    logInfo desc
    sendEvent(evt)
    sendEvent(name: "lastCodeName", value: name, isStateChange: true)
}

// The sensor is confirmed by parameter 19 read back on (dpsEnabled) or by a door notification
private boolean dpsConfirmed() {
    return device.currentValue("dpsEnabled", true)?.toString() == "true" || cs().doorSeen == true
}

private void doorNotification(String value) {
    cs().doorSeen = true
    setContact(value, "door sensor")
}

private void setContact(String value, String source) {
    String desc = "${device.displayName} door is ${value}"
    if (device.currentValue("contact") != value) logInfo "${desc} (${source})"
    sendEvent(name: "contact", value: value, descriptionText: desc)
}

// --- Lock Codes ---

def setCode(codePosition, pinCode, name = null) {
    ensureCodeLength()
    Integer slot = "${codePosition}".isInteger() ? "${codePosition}".toInteger() : null
    String pin = pinCode?.toString()?.trim()
    String codeName = name?.toString()?.trim() ?: "code #${slot ?: codePosition}"
    // Rejected input: one warning and nothing sent, no codeChanged (a caller retrying on
    // "failed" would retry forever); the caller's own verify and backoff apply
    if (slot == null || slot < 1 || slot > maxSlot()) {
        log.warn "${device.displayName}: setCode: slot ${codePosition} is not a user slot (1 to ${maxSlot()}); not sent"
        return
    }
    if (!(pin ==~ /\d{4,8}/)) {
        log.warn "${device.displayName}: setCode: slot ${slot}: the code must be 4 to 8 digits; not sent"
        return
    }
    withCodeLock {
        cs().lastCodeSlot = slot
        logInfo "${device.displayName}: setting code at slot ${slot} (${codeName})"
        setPending(slot, [name: codeName, code: encrypt(pin), seq: nextSeq(), sends: 1])
        pauseRead()
        queueWithBackstop(slot)
    }
}

// Any user slot 1..250, also above maxCodes (an entry left by another driver); never the
// master code (0, 251 and up), even if listed
def deleteCode(codePosition) {
    Integer slot = "${codePosition}".isInteger() ? "${codePosition}".toInteger() : null
    if (slot == null || slot < 1 || slot > MAX_SLOT) {
        log.warn "${device.displayName}: deleteCode: slot ${codePosition} is not a user slot (1 to ${MAX_SLOT}); not sent"
        return
    }
    String codeName = ((loadLockCodes() ?: [:])[slot.toString()] as Map)?.name ?: "code #${slot}"
    withCodeLock {
        cs().lastCodeSlot = slot
        logInfo "${device.displayName}: deleting code at slot ${slot} (${codeName})"
        setPending(slot, [name: codeName, delete: true, seq: nextSeq(), sends: 1])
        pauseRead()
        queueWithBackstop(slot)
    }
}

// Caller holds the code lock. Each send of a set or delete gets a new number; jobs carry it,
// so a job from an earlier send of the slot does nothing
private int nextSeq() {
    int seq = ((cs().codeSeq ?: 0) as int) + 1
    cs().codeSeq = seq
    return seq
}

// Caller holds the code lock: send the slot's pending set or delete now, or after the quiet gap
// Returns 0 when sent, else the seconds until the next try
private int queueChange(int slot) {
    Map p = getPending(slot.toString())
    if (!p || p.sent) return 0
    long since = now() - ((cs().lastCodeTxAt ?: 0) as long)
    boolean capped = now() - ((p.at ?: now()) as long) >= HOLD_CAP_MS
    if (since >= QUIET_SEC * 1000L || capped) {
        if (capped && since < QUIET_SEC * 1000L) log.warn "${device.displayName}: slot ${slot}: held for ${HOLD_CAP_MS / 1000} s; sent without the quiet gap"
        sendChange(slot, p)
        return 0
    }
    int secs = Math.max(1, Math.ceil((QUIET_SEC * 1000L - since) / 1000d) as int)
    runIn(secs, "sendPendingChange", [data: [slot: slot, seq: p.seq], overwrite: false])
    return secs
}

// Caller holds the code lock. Once per send number: if the change is still held, a backstop
// send job in case the first one is lost
private void queueWithBackstop(int slot) {
    int secs = queueChange(slot)
    Map p = getPending(slot.toString())
    if (p && !p.sent) {
        logInfo "${device.displayName}: slot ${slot}: ${p.delete ? 'delete' : 'set'} held, will send in ${secs} s"
        // Backstops if that job is lost, the last one at the hold cap
        runIn(QUIET_SEC + 10, "sendPendingChange", [data: [slot: slot, seq: p.seq], overwrite: false])
        runIn(((int) (HOLD_CAP_MS / 1000)) + 1, "sendPendingChange", [data: [slot: slot, seq: p.seq], overwrite: false])
    }
}

// Caller holds the code lock: send every held change that may go now (after a read ends)
private void sendQueued() {
    livePending().findAll { k, v -> !(v as Map).sent }.keySet().toList().each { queueChange("${it}".toInteger()) }
}

def sendPendingChange(Map data) {
    withCodeLock {
        Map p = getPending("${data.slot}".toString())
        if (p && p.seq == data.seq && !p.sent) queueChange(data.slot as int)
    }
}

// Caller holds the code lock
private void sendChange(int slot, Map p) {
    Map all = cs().pendingCodes ?: [:]
    all[slot.toString()] = p + [sent: true]
    cs().pendingCodes = all
    cs().lastSetAt = now()
    if (p.delete) {
        sendCodeCmds([zwave.userCodeV1.userCodeSet(userIdentifier: slot, userIdStatus: 0)])
        logInfo "${device.displayName}: slot ${slot}: delete sent"
    } else {
        String pin = decryptPending(p)
        if (!pin) {
            log.warn "${device.displayName}: slot ${slot}: the pending code can't be read; not sent"
            clearPending(slot.toString())
            maybeResume()
            return
        }
        sendCodeCmds([zwave.userCodeV1.userCodeSet(userIdentifier: slot, userIdStatus: 1, userCode: pin)])
        logInfo "${device.displayName}: slot ${slot}: set sent"
    }
    VERIFY_SECS.eachWithIndex { secs, i -> runIn(secs as int, "verifyPending", [data: [slot: slot, attempt: i + 1, seq: p.seq], overwrite: false]) }
}

// Caller holds the code lock. The lock didn't take the first send (empty after a set, still
// holding a code after a delete): send the same change once more, with fresh read-backs
private void resendChange(int slot, Map p) {
    Map all = cs().pendingCodes ?: [:]
    Map again = p + [seq: nextSeq(), sends: 2, readBack: 0, finalSent: false, sent: false, at: now()]
    all[slot.toString()] = again
    cs().pendingCodes = all
    scheduleExpiry()
    logInfo "${device.displayName}: slot ${slot}: the lock did not take the ${p.delete ? 'delete' : 'code'}; sending it once more"
    pauseRead()
    queueWithBackstop(slot)
}

// Caller holds the code lock
private boolean firstSend(Map p) {
    return ((p.sends ?: 1) as int) < 2 && ((p.readBack ?: 0) as int) >= 1
}

// Reads a pending slot back; once the last read-back time has passed with nothing confirming
// it, one warning (the pending entry then expires as usual)
def verifyPending(Map data) {
    withCodeLock {
        int slot = data.slot as int
        Map p = getPending(slot.toString())
        if (!p || p.seq != data.seq) return
        int attempt = data.attempt as int
        int wait = setQuietLeft()
        if (attempt < VERIFY_SECS.size() && wait > 0) {
            runIn(wait, "verifyPending", [data: data, overwrite: false])
            return
        }
        if (attempt < VERIFY_SECS.size()) {
            // From the last read-back on, an empty slot means the set failed
            Map all = cs().pendingCodes ?: [:]
            all[slot.toString()] = p + [readBack: attempt] + (attempt == VERIFY_SECS.size() - 1 ? [finalSent: true] : [:])
            cs().pendingCodes = all
            logDebug "slot ${slot}: reading it back (attempt ${attempt})"
            sendCodeCmds([zwave.userCodeV1.userCodeGet(userIdentifier: slot)])
        } else {
            log.warn "${device.displayName}: slot ${slot}: the lock has not confirmed the ${p.delete ? 'delete' : 'code'}"
        }
    }
}

// A code-change notification for a slot with no pending change: read it, after the lock's quiet time
def checkSlotLater(Map data) {
    withCodeLock {
        int slot = data.slot as int
        if (getPending(slot.toString())) return
        int wait = setQuietLeft()
        if (wait > 0) {
            runIn(wait, "checkSlotLater", [data: data, overwrite: false])
            return
        }
        logDebug "code change at slot ${slot}; reading it"
        sendCodeCmds([zwave.userCodeV1.userCodeGet(userIdentifier: slot)])
    }
}

def resumeRead() {
    withCodeLock { resumeReadNow() }
}

// Someone is at the lock (keypad, thumb-turn, manual lock or unlock, keypad lockout): a running
// read gives the keypad 60 s, re-armed by further activity, up to 10 minutes per read. A lock
// or unlock just after the driver's own lock()/unlock() is not activity.
private void userActivity(boolean lockMove) {
    if (settings.activityPause == false || cs().readBuffered == true) return
    if (lockMove && now() - ((cs().ownLockAt ?: 0) as long) < OWN_LOCK_MS) return
    withCodeLock {
        if (cs().readNext == null) return
        long used = (cs().readActivityMs ?: 0) as long
        if (used >= ACTIVITY_CAP_MS) return
        long until = now() + ACTIVITY_PAUSE_SEC * 1000L
        long from = Math.max(now(), cs().readPaused ? ((cs().readResumeAt ?: 0) as long) : now())
        long added = Math.max(0L, until - from)
        cs().readActivityMs = used + added
        if (used + added >= ACTIVITY_CAP_MS) log.warn "${device.displayName}: code read paused for lock activity 10 minutes in total; no more activity pauses in this read"
        cs().activityUntil = until
        pauseRead(ACTIVITY_PAUSE_SEC, "lock activity")
    }
}

// Caller holds the code lock. Stops sending the read's Gets for a while; never shortens a
// longer pause already running
private void pauseRead(int secs = RESUME_SEC, String why = "a code change") {
    if (cs().readNext == null) return
    long until = now() + secs * 1000L
    if (cs().readPaused && ((cs().readResumeAt ?: 0) as long) >= until) return
    if (!cs().readPaused) logInfo "${device.displayName}: code read paused at slot ${cs().readNext} for ${why}"
    cs().readPaused = true
    cs().readResumeAt = until
    cs().readUpdated = now()
    unschedule("readSlotNow")
    runIn(secs, "resumeRead")
    // Backstop if the resume job is lost: the timeout resumes a pause that is due
    runIn(secs + RESUME_SEC, "codeReadTimeout")
    // Queued settings may go while the read is paused (after the quiet gap)
    if (cs().configQueue) runIn(QUIET_SEC, "configLater")
}

// Caller holds the code lock
private void resumeReadNow() {
    if (!cs().readPaused) return
    if (setQueued()) {
        // A set or delete still waits for its quiet gap: the read's Gets wait for it
        runIn(QUIET_SEC, "resumeRead")
        return
    }
    cs().remove("readPaused")
    cs().remove("readResumeAt")
    unschedule("resumeRead")
    if (cs().readNext == null) return
    logDebug "code read resumed at slot ${cs().readNext}"
    // Retries carry over, so 3 unanswered slots still stop the read
    def retries = cs().readRetries
    readSlot(cs().readNext as int)
    cs().readRetries = retries ?: 0
}

// Caller holds the code lock: a set or delete waiting to be sent
private boolean setQueued() {
    return livePending().any { k, v -> !(v as Map).sent }
}

// Caller holds the code lock: resume a paused read once no change is waiting and the keypad
// has had its quiet time
private void maybeResume() {
    if (!cs().readPaused || livePending()) return
    if (now() < ((cs().activityUntil ?: 0) as long)) return
    resumeReadNow()
}

// Reads every user slot from the lock, one at a time. A readable lockCodes changes only where
// the lock reports something different; an unreadable one is replaced once, at the end of a
// read in which every slot answered. lockCodes is sent once more when the read is done.
def getCodes() {
    ensureCodeLength()
    withCodeLock { startRead() }
}

private void startRead() {
    if (readRunning()) {
        logInfo "${device.displayName}: getCodes: a read is already running (slot ${cs().readNext})"
        return
    }
    logInfo "${device.displayName}: reading codes from the lock"
    readStore().clear()
    // A pause left by an earlier read (its resume job lost) never carries over
    cs().remove("readPaused")
    cs().remove("readResumeAt")
    unschedule("resumeRead")
    cs().readMissed = 0
    cs().readActivityMs = 0
    // Unset, empty or unreadable lockCodes: slots are collected and published once, at the end,
    // so no partial list is ever seen mid-read
    String raw = device.currentValue("lockCodes", true)?.toString()
    cs().readBuffered = !raw || !loadLockCodes()
    readSlot(0, true)
}

// Caller holds the code lock
private boolean buffered() {
    return cs().readNext != null && cs().readBuffered == true
}

def setCodeLength(pinCodeLength) {
    Integer len = "${pinCodeLength}".isInteger() ? "${pinCodeLength}".toInteger() : null
    if (len == null || len < 4 || len > 8) {
        log.warn "${device.displayName}: setCodeLength: ${pinCodeLength} is not 4 to 8"
        return
    }
    // Recorded only: the lock's own code length setting is not changed
    logInfo "${device.displayName}: codeLength ${len}"
    sendEvent(name: "codeLength", value: len)
}

def codeReadTimeout() {
    withCodeLock { readTimeout() }
}

private void readTimeout() {
    if (cs().readNext == null) return
    if (cs().readPaused) {
        if (now() >= ((cs().readResumeAt ?: 0) as long)) resumeReadNow()
        return
    }
    int next = cs().readNext as int
    if (next == 0) {
        startSlotRead((device.currentValue("maxCodes") ?: MAX_SLOT) as int)
    } else if ((cs().readRetries ?: 0) < 2) {
        cs().readRetries = (cs().readRetries ?: 0) + 1
        sendReadGet()
    } else {
        int missed = ((cs().readMissed ?: 0) as int) + 1
        if (missed >= 3) {
            // An aborted read never rebuilds or publishes lockCodes (most slots were never asked);
            // an unreadable lockCodes stays unreadable, which the Integration app skips
            log.warn "${device.displayName}: getCodes: no answer for ${missed} slots in a row (up to slot ${next}); read stopped, lockCodes left as it was"
            endRead()
            if (loadLockCodes() != null) cs().remove("rebuildIncomplete")
            return
        }
        log.warn "${device.displayName}: getCodes: no answer for slot ${next}; left as it was"
        cs().readMissed = missed
        advanceRead(next)
    }
}

private boolean readRunning() {
    return cs().readNext != null && cs().readUpdated && now() - (cs().readUpdated as long) < 120000
}

// The lock wiped its codes: read every slot again, from slot 1, even mid-read
private void codesWiped() {
    log.warn "${device.displayName}: the lock reports all user codes deleted; reading codes again"
    withCodeLock {
        if (!readRunning()) {
            cs().remove("readNext")
            startRead()
        } else if ((cs().readNext as int) > 0) {
            readStore().clear()
            cs().readMissed = 0
            readSlot(1)
        }
    }
}

private void startSlotRead(int max) {
    cs().readMax = Math.min(Math.max(max, 1), MAX_SLOT)
    readSlot(1)
}

// Caller holds the code lock. Slot 0 asks for the number of slots. The Get goes out after the
// read gap (or now, for the first one), never while paused
private void readSlot(int slot, boolean immediate = false) {
    cs().readNext = slot
    cs().readRetries = 0
    cs().readUpdated = now()
    if (cs().readPaused) return
    // In milliseconds: no scheduler rounding. A read collecting into memory runs at 1 s
    if (immediate) sendReadGet()
    else runInMillis(readGap() * 1000L, "readSlotNow")
}

def readSlotNow() {
    withCodeLock {
        if (cs().readNext == null || cs().readPaused) return
        sendReadGet()
    }
}

// Caller holds the code lock
private void sendReadGet() {
    if (cs().readPaused) return
    int wait = setQueued() ? QUIET_SEC : setQuietLeft()
    if (wait > 0) {
        runIn(wait, "readSlotNow")
        return
    }
    int next = cs().readNext as int
    cs().readUpdated = now()
    sendCodeCmds([next == 0 ? zwave.userCodeV1.usersNumberGet() : zwave.userCodeV1.userCodeGet(userIdentifier: next)])
    runIn(readTimeoutSec(), "codeReadTimeout")
}

// Seconds until a Get may follow the last Set (0 when it may go now)
private int setQuietLeft() {
    long left = QUIET_SEC * 1000L - (now() - ((cs().lastSetAt ?: 0) as long))
    return left > 0 ? Math.max(1, Math.ceil(left / 1000d) as int) : 0
}

private void advanceRead(int slot) {
    int max = (cs().readMax ?: MAX_SLOT) as int
    if (slot < max) {
        readSlot(slot + 1)
        return
    }
    Map collected = new LinkedHashMap(readStore())
    boolean wasBuffered = cs().readBuffered == true
    endRead()
    Map codes = loadLockCodes()
    if (codes != null && !(wasBuffered && codes.isEmpty())) {
        cs().remove("rebuildIncomplete")
        publishLockCodes(codes)
        logInfo "${device.displayName}: codes read, ${codes.size()} on the lock"
    } else if ((1..max).every { collected.containsKey(it.toString()) }) {
        cs().remove("rebuildIncomplete")
        Map fresh = rebuilt(collected, max)
        publishLockCodes(fresh)
        if (codes != null) logInfo "${device.displayName}: codes read, ${fresh.size()} on the lock"
        else log.warn "${device.displayName}: lockCodes could not be read; rebuilt from the lock (${fresh.size()} codes, names reset)"
    } else {
        rebuildIncomplete(collected, max)
    }
}

// Unreadable lockCodes and a read that reached the last slot but in which some slots didn't
// answer: left as it was the first time; the second time in a row, published with those
// slots (all asked, none answered) shown as occupied (no code), so no occupied slot looks free
private void rebuildIncomplete(Map collected, int max) {
    int times = ((cs().rebuildIncomplete ?: 0) as int) + 1
    if (times < 2) {
        cs().rebuildIncomplete = times
        log.warn "${device.displayName}: lockCodes could not be read and not every slot answered; left as it was (run Get Codes again)"
        return
    }
    cs().remove("rebuildIncomplete")
    Map fresh = rebuilt(collected, max)
    (1..max).each { int s -> if (!collected.containsKey(s.toString())) fresh[s.toString()] = [name: "code #${s}"] }
    publishLockCodes(fresh)
    log.warn "${device.displayName}: lockCodes could not be read and 2 reads in a row were incomplete; rebuilt with unanswered slots shown as occupied (${fresh.size()} slots)"
}

// Occupied slots from a read; an unknown status (0xFE) counts as occupied, without a code
private Map rebuilt(Map collected, int max) {
    Map fresh = [:]
    collected.each { k, v -> if (!v.empty) fresh[k] = v.unknown ? [name: "code #${k}"] : v }
    return fresh
}

private void endRead() {
    unschedule("codeReadTimeout")
    unschedule("resumeRead")
    readStore().clear()
    unschedule("readSlotNow")
    ["readNext", "readMax", "readRetries", "readMissed", "readUpdated", "readPaused", "readResumeAt", "readBuffered", "readActivityMs"].each { cs().remove(it) }
    // A change held during the read goes out now (or after its quiet gap), then queued settings
    sendQueued()
    flushConfig()
}

// Caller holds the code lock
private void applyCodeReport(int slot, int status, String reported) {
    String key = "${slot}"
    boolean reading = cs().readNext != null
    Map pending = getPending(key)
    Map codes = loadLockCodes()
    // Unreadable, or a read collecting into memory: nothing is published here (a partial list
    // would make occupied slots look free); the read replaces lockCodes once it is complete
    boolean readable = codes != null && !buffered()
    if (!readable) codes = [:]
    Map old = codes[key] as Map

    if (status == 0 && pending && !pending.delete && firstSend(pending)) {
        if (reading) readStore()[key] = old ?: [unknown: true]
        resendChange(slot, pending)
        return
    }
    if (status == 0 && pending && !pending.delete && !pending.finalSent) {
        // The lock may not have applied the set yet: keep waiting for its notice or the next
        // read-back; no event and the slot is left as it is
        logDebug "slot ${slot}: still empty while a set is waiting; waiting"
        if (reading) readStore()[key] = old ?: [unknown: true]
        return
    }
    if (status == 0) {
        if (reading) readStore()[key] = [empty: true]
        clearPending(key)
        if (old) {
            codes.remove(key)
            publishLockCodes(codes)
            codeEvent("deleted", key, old)
        } else if (pending?.delete) {
            codeEvent("deleted", key, [name: pending.name])
        }
        if (pending && !pending.delete) codeEvent("failed", key, [name: pending.name])
        if (!readable) unreadableCodes()
        return
    }
    // 0xFE (status not available) or anything else unknown: leave the slot as it is (a read
    // counts it as answered, status unknown)
    if (status != 1 && status != 2) {
        if (reading) readStore()[key] = old ?: [unknown: true]
        return
    }

    String pin = reported?.trim()
    // Masked or empty: what we know; a 1-digit code is a truncated report (ZW3)
    if (!pin || pin ==~ /\*+/) pin = old?.code ?: (pending && !pending.delete ? decryptPending(pending) : null)
    if (pin != null && pin.length() == 1) pin = null

    if (pending?.delete && !pending.finalSent) {
        // Still holding a code: once more after a read-back showed it, else wait for the next one
        if (reading) readStore()[key] = old ?: [unknown: true]
        if (firstSend(pending)) resendChange(slot, pending)
        return
    }
    if (pending?.delete) {
        clearPending(key)
        codeEvent("failed", key, old ?: [name: pending.name])
        log.warn "${device.displayName}: slot ${slot} still holds a code after delete"
        pending = null
    }
    if (pin == null && pending) {
        // A set is waiting and this report has no usable code: keep waiting, slot unchanged
        if (reading) readStore()[key] = old ?: [unknown: true]
        return
    }
    String expected = pending ? decryptPending(pending) : null
    if (expected != null && pin != null && expected != pin) {
        // Not the code just set (yet): record what the lock holds, keep waiting for the set
        logDebug "slot ${slot}: the lock doesn't hold the code just set (yet)"
        pending = null
    } else if (pending) {
        clearPending(key)
    }
    // Collecting into memory: a name this read already learned for the slot (a confirmed set)
    Map known = !readable ? (readStore()[key] as Map) : null
    String name = pending?.name ?: old?.name ?: (known?.empty || known?.unknown ? null : known?.name) ?: "code #${slot}"
    // Occupied with no usable code: recorded as occupied, without a code
    Map entry = (old ?: [:]) + [name: name]
    if (pin != null) entry.code = pin
    if (reading) readStore()[key] = entry
    boolean differs = !old || old.code != entry.code || old.name != name
    if (differs) {
        codes[key] = entry
        if (readable) publishLockCodes(codes)
    }
    if (readable ? (differs || pending) : pending) codeEvent(old ? "changed" : "added", key, entry)
    if (!readable) unreadableCodes()
}

private void unreadableCodes() {
    if (cs().readNext != null) return
    log.warn "${device.displayName}: lockCodes can't be read (encryption key?); reading every code from the lock"
    startRead()
}

// The lock's own "user code added" (0x0E, alarm 112) or "user code deleted" (0x0D, alarm 33).
// For a slot with a matching pending change it is the confirmation (the lock may not answer a
// Get for a while); otherwise the slot is read after the lock's quiet time
// The slot a code-change notice names; null when it carries none (no event parameter and no
// legacy alarm), so a legacy level of 0 is the master code, not "no slot"
private Integer noticeSlot(Integer v1Type, Integer v1Level, List params) {
    if (params) return eventSlot(v1Level, params)
    return v1Type ? v1Level : null
}

private void codeChangeNotice(Integer slot, boolean added) {
    // Slot 0 and 251 and up are the master code: never a confirmation, nothing to read
    if (slot != null && (slot < 1 || slot > MAX_SLOT)) {
        logDebug "master code change notice; ignored"
        return
    }
    Integer target = slot
    if (target == null) {
        // No slot at all: the last slot set or deleted, only if it is the one change of this kind waiting
        target = withCodeLock {
            List waiting = livePending().findAll { k, v -> added ? !v.delete : v.delete }.keySet().toList()
            Integer last = cs().lastCodeSlot as Integer
            waiting.size() == 1 && last != null && waiting[0] == last.toString() ? last : null
        } as Integer
        if (target == null) {
            Integer last = cs().lastCodeSlot as Integer
            if (last) runIn(CHECK_DELAY_SEC, "checkSlotLater", [data: [slot: last], overwrite: false])
            return
        }
    }
    if (withCodeLock { confirmFromNotice(target, added) } != true) {
        runIn(CHECK_DELAY_SEC, "checkSlotLater", [data: [slot: target], overwrite: false])
    }
}

// Caller holds the code lock
private boolean confirmFromNotice(int slot, boolean added) {
    String key = slot.toString()
    Map p = getPending(key)
    // A slot changed again before the first notice: the notice can't tell which change it
    // confirms, so only a read-back does
    if (!p || p.noNotice || (p.delete ? added : !added)) return false
    String pin = added ? decryptPending(p) : null
    if (added && pin == null) return false
    Map codes = loadLockCodes()
    boolean readable = codes != null && !buffered()
    if (!readable) codes = [:]
    Map old = codes[key] as Map
    clearPending(key)
    logDebug "slot ${slot}: ${added ? 'code' : 'delete'} confirmed by the lock's notification"
    if (added) {
        Map entry = (old ?: [:]) + [name: p.name, code: pin]
        codes[key] = entry
        if (cs().readNext != null) readStore()[key] = entry
        if (readable) publishLockCodes(codes)
        codeEvent(old ? "changed" : "added", key, entry)
    } else {
        if (cs().readNext != null) readStore()[key] = [empty: true]
        if (old) {
            codes.remove(key)
            publishLockCodes(codes)
        }
        codeEvent("deleted", key, old ?: [name: p.name])
    }
    if (!readable) unreadableCodes()
    maybeResume()
    return true
}

private void duplicateCode(Integer slot) {
    if (slot == null || slot < 1 || slot > MAX_SLOT) return
    Map pending = withCodeLock {
        Map p = getPending(slot.toString())
        clearPending(slot.toString())
        maybeResume()
        p ?: [:]
    }
    log.warn "${device.displayName}: slot ${slot}: the lock refused the code (duplicate)"
    codeEvent("failed", "${slot}", [name: pending?.name ?: "code #${slot}"])
}

private void codeEvent(String value, String key, Map entry) {
    String name = entry?.name ?: "code #${key}"
    Map slotData = entry?.code != null ? [name: name, code: entry.code] : [name: name]
    String desc = "${device.displayName} code ${key} (${name}) ${value}"
    logInfo desc
    sendEvent(name: "codeChanged", value: value, data: encodeData([(key): slotData]), descriptionText: desc, isStateChange: true)
}

private String encodeData(Map data) {
    String json = JsonOutput.toJson(data)
    return settings.optEncrypt ? encrypt(json) : json
}

// lockCodes as a map, whether stored plain or encrypted (as the built-in drivers do); null when unreadable
private Map loadLockCodes() {
    String raw = device.currentValue("lockCodes", true)?.toString()
    if (!raw) return [:]
    String text = raw.startsWith("{") ? raw : null
    if (text == null) {
        try { text = decrypt(raw) } catch (Exception e) { text = null }
    }
    if (!text) return null
    try {
        def m = parseJson(text)
        return m instanceof Map ? (Map) m : null
    } catch (Exception e) {
        return null
    }
}

// Every listed slot is kept, including any above maxCodes left by another driver
private void publishLockCodes(Map codes) {
    Map shown = codes.findAll { k, v -> "${k}".isInteger() }.sort { a, b -> "${a.key}".toInteger() <=> "${b.key}".toInteger() }
    String json = JsonOutput.toJson(shown)
    sendEvent(name: "lockCodes", value: settings.optEncrypt ? encrypt(json) : json, isStateChange: true, descriptionText: "${device.displayName} lock codes updated")
}

private int maxSlot() {
    Integer max = device.currentValue("maxCodes") as Integer
    return max ? Math.min(max, MAX_SLOT) : MAX_SLOT
}

private Map cs() {
    String id = "${device.id}"
    CODE_STATE.putIfAbsent(id, Collections.synchronizedMap(new HashMap()))
    return CODE_STATE.get(id)
}

// Slots answered during a read, in hub memory only (codes never go to state in clear)
private Map readStore() {
    String id = "${device.id}"
    READS.putIfAbsent(id, new ConcurrentHashMap())
    return READS.get(id)
}

// One update of lockCodes, pending codes or read progress at a time per device. Not
// reentrant: only entry points (commands, reports, scheduled handlers) take it, the private
// helpers they call never do. Waits up to 30 s, then skips the update with a warning.
private withCodeLock(Closure c) {
    String id = "${device.id}"
    CODE_LOCKS.putIfAbsent(id, new Semaphore(1))
    Semaphore sem = CODE_LOCKS.get(id)
    if (!sem.tryAcquire(30, TimeUnit.SECONDS)) {
        log.warn "${device.displayName}: lock codes busy for 30 s; update skipped"
        return null
    }
    try { return c() } finally { sem.release() }
}

// Pending set/delete per slot, expiring after 5 minutes; the code is kept encrypted so state never shows it
private void setPending(int slot, Map p) {
    boolean again = getPending(slot.toString()) != null
    Map all = cs().pendingCodes ?: [:]
    all[slot.toString()] = p + [at: now()] + (again ? [noNotice: true] : [:])
    cs().pendingCodes = all
    scheduleExpiry()
}

// Caller holds the code lock: a job that reports a change still unsent when it expires
private void scheduleExpiry() {
    runIn(((int) (PENDING_MS / 1000)) + 1, "expirePending", [overwrite: false])
}

def expirePending() {
    withCodeLock { livePending() }
}

// Pending changes not yet expired; expired ones are dropped
private Map livePending() {
    Map all = cs().pendingCodes ?: [:]
    Map live = all.findAll { k, v -> now() - (((v as Map).at ?: 0) as long) <= PENDING_MS }
    if (live.size() != all.size()) {
        all.each { k, v -> if (!live.containsKey(k)) expiredUnsent(k as String, v as Map) }
        cs().pendingCodes = live
    }
    return live
}

private Map getPending(String key) {
    Map p = (cs().pendingCodes ?: [:])[key] as Map
    if (p && now() - ((p.at ?: 0) as long) > PENDING_MS) {
        expiredUnsent(key, p)
        clearPending(key)
        return null
    }
    return p
}

private void expiredUnsent(String key, Map p) {
    if (p?.sent) return
    log.warn "${device.displayName}: slot ${key}: a queued ${p?.delete ? 'delete' : 'set'} expired without being sent"
    codeEvent("failed", key, [name: p?.name ?: "code #${key}"])
}

private void clearPending(String key) {
    Map all = cs().pendingCodes ?: [:]
    if (all.containsKey(key)) {
        all.remove(key)
        cs().pendingCodes = all
    }
}

private String decryptPending(Map p) {
    try { return p?.code ? decrypt(p.code as String) : null } catch (Exception e) { return null }
}

// --- Lock ---

def lock() {
    logDebug "lock"
    cs().lockGetAt = now()
    cs().ownLockAt = now()
    sendCmds([zwave.doorLockV1.doorLockOperationSet(doorLockMode: 0xFF), zwave.doorLockV1.doorLockOperationGet()], 4000)
}

def unlock() {
    logDebug "unlock"
    cs().lockGetAt = now()
    cs().ownLockAt = now()
    sendCmds([zwave.doorLockV1.doorLockOperationSet(doorLockMode: 0x00), zwave.doorLockV1.doorLockOperationGet()], 4000)
}

// --- Helpers ---

// User Code commands: their time is kept for the quiet gap before a set or delete
private void sendCodeCmds(List cmds) {
    cs().lastCodeTxAt = now()
    sendCmds(cmds)
}

// Every outgoing command is encapsulated by the hub for the lock's security (S2, S0 or none)
private void sendCmds(List cmds, int delay = 500) {
    sendHubCommand(new hubitat.device.HubMultiAction(delayBetween(cmds.collect { zwaveSecureEncap(it) }, delay), hubitat.device.Protocol.ZWAVE))
}

private void logInfo(String msg) { if (settings.txtEnable != false) log.info msg }
private void logDebug(String msg) { if (settings.debugEnable) log.debug "${device.displayName}: ${msg}" }
private void logTrace(String msg) { if (settings.traceEnable) log.trace "${device.displayName}: ${msg}" }