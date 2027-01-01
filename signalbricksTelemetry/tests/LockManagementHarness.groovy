// Behavioural smoke test for the lock-management handlers with a stubbed
// Hubitat sandbox. Fake values only.
import groovy.json.JsonSlurper
import org.codehaus.groovy.control.CompilerConfiguration

abstract class HubitatStub extends Script {
    // A hub whose 1.9.0 settings migration has finished
    Map state = [settingsMigration: [done: true]]
    // Same store as state here; the hub writes atomicState through immediately.
    Map getAtomicState() { state }
    Map params = [:]
    Map request = [:]
    // 1.9.0 settings (#82): every lock picked under Locks is managed.
    // `app.codeLocks = [...]` in this harness is shorthand for "these locks are
    // selected"; the app's pre-1.8.0 codeLocks setting reads as gone.
    def lockList = null
    List managedDevices = []
    def managedLocks = null
    def getLocks() { List all = ((lockList ?: []) + managedDevices).unique { it.id.toString() }; all ?: lockList }
    void setLocks(def v) { lockList = v }
    def getCodeLocks() { null }
    void setCodeLocks(def v) { managedDevices = (v ?: []) as List }
    def contactSensors = null, temperatureSensors = null, humiditySensors = null
    def controlSwitches = null, controlGarageDoors = null, controlDoors = null, controlThermostats = null, controlValves = null
    Boolean lockControlEnabled = false, deviceControlEnabled = false
    Boolean lockManagementEnabled = true
    Boolean includeDoorCodes = false
    List subscriptions = []
    void subscribe(def devices, String attribute, String handler) { subscriptions << attribute }
    Boolean debugLogging = false
    def maxManagedSlot = null
    def approvedAdoptedSlots = null
    def fullControlLocks = null
    Boolean fullControlEnabled = null
    List removedSettings = []
    List logged = []
    List posts = []
    def log = [info: { logged << it }, warn: { logged << it }, debug: { logged << it }, error: { logged << it }]
    def app = new FakeApp(this)
    def location = [name: 'Test', hub: [firmwareVersionString: '2.4.1.177']]
    void definition(Map m) {}
    void preferences(Closure c) {}
    void mappings(Closure c) {}
    Map render(Map m) { m }
    Long fakeNow = null
    long now() { fakeNow ?: System.currentTimeMillis() }
    List scheduled = []
    void runIn(Number secs, String handler, Map opts = [:]) {
        if (opts?.overwrite != false) scheduled.removeAll { it.handler == handler }
        scheduled << [secs: secs, handler: handler, data: opts?.data]
    }
    void schedule(String cron, String handler) {
        scheduled.removeAll { it.handler == handler }
        scheduled << [cron: cron, handler: handler]
    }
    void unschedule(String handler = null) { if (handler) scheduled.removeAll { it.handler == handler } else scheduled.clear() }
    void unsubscribe() {}
    String getHubUID() { '00000000-0000-4000-8000-00000000abcd' }
    String getFullApiServerUrl() { "https://cloud.hubitat.com/api/${getHubUID()}/apps/42" }
    // The hub's local endpoint (#91): a String, null, or an Exception to throw
    def localUrl = null
    String getFullLocalApiServerUrl() { if (localUrl instanceof Exception) throw localUrl; localUrl }
    def parseJson(String s) { new JsonSlurper().parseText(s) }
    String createAccessToken() { state.accessToken = 'tok-' + UUID.randomUUID(); state.accessToken }
    Boolean throwOnPost = false
    void asynchttpPost(String cb, Map p, Map d) {
        if (throwOnPost) throw new IllegalArgumentException("post failed: ${p.body}")
        posts << [cb: cb, params: p, data: d]
    }
    String decrypt(String s) { throw new RuntimeException('no decrypt') }
}

// Hubitat AsyncResponse: getData() on success, getErrorData() on error.
class FakeResp {
    int status; String body
    Boolean hasError() { status >= 400 }
    int getStatus() { status }
    String getData() { if (hasError()) throw new IllegalStateException('no data on error'); body }
    String getErrorData() { body }
}

class FakeApp {
    def owner
    def id = 42
    FakeApp(o) { owner = o }
    void removeSetting(String n) { owner.removedSettings << n; owner.setProperty(n, null) }
    void updateSetting(String n, Map v) { owner.setProperty(n, v.value) }
}

class FakeLock {
    String id; String displayName; String name; String label
    List caps = ['Lock', 'LockCodes']
    Boolean hasCapability(String c) { caps.contains(c) }
    Map attrs = [:]
    List calls = []
    // Off: commands are only recorded. On: they update lockCodes, except the
    // next `dropCommands` ones (a lock that silently drops a change).
    Boolean applyCommands = false
    int dropCommands = 0
    Boolean throwOnSet = false
    // A driver that throws on delete with the slot's code in its message
    Boolean throwOnDelete = false
    def currentValue(String a, Boolean skipCache = false) { attrs[a] }
    void setCode(Integer slot, String code, String name) {
        calls << ['setCode', slot, name]
        if (throwOnSet) throw new IllegalStateException("setCode(${slot}, ${code}, ${name}) failed")
        apply { it[slot.toString()] = [name: name, code: code] }
    }
    void deleteCode(Integer slot) {
        calls << ['deleteCode', slot]
        if (throwOnDelete) throw new IllegalStateException("deleteCode(${slot}) failed for code ${(new JsonSlurper().parseText(attrs.lockCodes) as Map)[slot.toString()]?.code}")
        apply { it.remove(slot.toString()) }
    }
    void apply(Closure c) {
        if (!applyCommands) return
        if (dropCommands > 0) { dropCommands--; return }
        Map codes = new JsonSlurper().parseText(attrs.lockCodes) as Map
        c(codes)
        attrs.lockCodes = groovy.json.JsonOutput.toJson(codes)
    }
}

def cfg = new CompilerConfiguration()
cfg.scriptBaseClass = HubitatStub.name
def shell = new GroovyShell(this.class.classLoader, new Binding(), cfg)
def app = shell.parse(new File(args[0]).text)
app.run()

def lock = new FakeLock(id: '7', displayName: 'Front', name: 'Front', label: 'Front')
lock.attrs.maxCodes = '250.0'
lock.attrs.lockCodes = '{"1":{"name":"SBA: Owner","code":"11111111"},"5":{"name":"Old","code":"55555555"},"12":{"name":"SBM: Cleaner","code":"22222222"},"30":{"name":"ORB123","code":"33333333"},"40":{"name":"Legacy","code":"44444444"}}'
// A second selected lock that the slot rules never list (not onboarded).
def lock2 = new FakeLock(id: '8', displayName: 'Back', name: 'Back', label: 'Back')
lock2.attrs.maxCodes = 250
lock2.attrs.lockCodes = '{"1":{"name":"SBA: Owner","code":"66666666"},"12":{"name":"SBM: Cleaner","code":"77777777"}}'
app.codeLocks = [lock, lock2]
app.state.sbToken = 'ingest-fake'
app.state.ingestUrl = 'https://ingest.test/v1/webhooks/hubitat'
app.state.lockMgmtLastEnabled = true

def body = { Map r -> r.data ? new JsonSlurper().parseText(r.data) : null }
int fails = 0
def check = { String label, boolean ok -> println((ok ? 'PASS ' : 'FAIL ') + label); if (!ok) fails++ }

app.request = [JSON: [slot: 2, code: '12345678', name: 'SBA: x']]
app.params = [lockId: '7']
check('write refused before config', app.apiSetCode().status == 403)

app.request = [JSON: [admin: [from: 1, to: 10], managed: [from: 10, to: 25]]]
check('overlap rejected', app.apiSetLockConfig().status == 400)
app.request = [JSON: [admin: [from: 1, to: 10], managed: [from: 11, to: 30]]]
check('range above ceiling rejected', app.apiSetLockConfig().status == 400)
app.request = [JSON: [admin: [from: 1, to: 10], managed: [from: 11, to: 25], locks: ['7': [managed: [from: 11, to: 200]]]]]
check('per-lock range above ceiling rejected', app.apiSetLockConfig().status == 400)
app.request = [JSON: [admin: [from: 1, to: 10], managed: [from: 11, to: 25], locks: ['99': [adopted: [40]]]]]
check('unknown lock rejected', app.apiSetLockConfig().status == 400)
app.request = [JSON: [admin: [from: 0, to: 10], managed: [from: 11, to: 25]]]
check('slot 0 rejected', app.apiSetLockConfig().status == 400)

app.request = [JSON: [admin: [from: 1, to: 10], managed: [from: 11, to: 25], locks: ['7': [adopted: [30, 40]]]]]
def cfgResp = app.apiSetLockConfig()
check('valid config accepted', cfgResp.status == 200)
check('adopted above ceiling pending', body(cfgResp).pendingApproval == ['7:30', '7:40'])

def slotsResp = app.apiListSlots()
check('slots carry no codes', !slotsResp.data.contains('1111') && !slotsResp.data.contains('"code"'))
check('slot classes before approval', body(slotsResp).slots.collect { it.allowedAs } == ['admin', 'admin', 'managed', null, null])

app.request = [JSON: [slot: 40, code: '12345678', name: 'Legacy']]
check('unapproved adopted refused', app.apiSetCode().status == 403)
check('approval options list both', (app.pendingAdoptedOptions().keySet() as List) == ['7:30', '7:40'])
check('booking option flagged', app.pendingAdoptedOptions()['7:30'].contains('booking code'))
app.approvedAdoptedSlots = ['7:30', '7:40']
check('approved adopted keeps name', app.apiSetCode().status == 202)

app.request = [JSON: [slot: 30, code: '12345678', name: 'Legacy 2']]
check('ORB slot write refused', app.apiSetCode().status == 403)
app.params = [lockId: '7', slot: '30']
check('ORB slot delete refused', app.apiDeleteCode().status == 403)
check('ORB slot reveal refused', app.apiRevealCode().status == 403)
app.params = [lockId: '7']
check('ORB slot not listed as allowed', body(app.apiListSlots()).slots.find { it.slot == 30 }.allowedAs == null)

app.request = [JSON: [slot: 2, code: '12345678', name: 'SBA: Owner 2']]
check('admin write to empty slot ok', app.apiSetCode().status == 202)
app.request = [JSON: [slot: 2, code: '12345678', name: 'Owner 2']]
check('admin write needs SBA:', app.apiSetCode().status == 403)
app.request = [JSON: [slot: 12, code: '12345678', name: 'SBA: wrong class']]
check('managed write needs SBM:', app.apiSetCode().status == 403)
app.request = [JSON: [slot: 2, code: '12345678', name: 'SBA: Forbes']]
check('write name Forbes allowed', app.apiSetCode().status == 202)
app.request = [JSON: [slot: 2, code: '12345678', name: 'SBA: Orbit']]
check('write name Orbit allowed', app.apiSetCode().status == 202)
app.request = [JSON: [slot: 2, code: '12345678', name: 'SBA: ORB1']]
check('write name with " ORB" refused', app.apiSetCode().status == 403)
['SBA: FORBES'].each { n ->
    app.request = [JSON: [slot: 2, code: '12345678', name: n]]
    check("write name '${n}' allowed", app.apiSetCode().status == 202)
}
// signalbricksIntegration claims ORB<digits> anywhere: refuse it in written names
[[2, 'SBA:ORB12'], [2, 'SBA: Guest-ORB12'], [12, 'SBM:x-ORB5'], [2, 'SBA: orb123'], [12, 'SBM: x-Orb5']].each { slot, n ->
    app.request = [JSON: [slot: slot, code: '12345678', name: n]]
    check("write name '${n}' refused", app.apiSetCode().status == 403)
}
app.request = [JSON: [slot: 40, code: '12345678', name: 'Guest-ORB12']]
check('adopted write with ORB<digit> name refused', app.apiSetCode().status == 403)
// Guard matrix
check('guard: Forbes not booking', !app.isBookingName('Forbes'))
check('guard: ORB123-Guest booking', app.isBookingName('ORB123-Guest'))
check('guard: GT: ORB123-Guest booking', app.isBookingName('GT: ORB123-Guest'))
check('guard: orb123 not booking', !app.isBookingName('orb123'))
check('guard: Guest-ORB12345 booking (idAtEnd)', app.isBookingName('Guest-ORB12345'))
check('guard: Guest -ORB12345 booking (idAtEnd with a space)', app.isBookingName('Guest -ORB12345'))
check('guard: Orbit not booking', !app.isBookingName('Orbit'))
check('guard: Re-Orbit not booking', !app.isBookingName('Re-Orbit'))
// platform#581: ORB followed by a digit anywhere, whatever comes before it
['GT:ORB123-x', 'G:ORB1-x', 'Name -ORB123', 'GT: ORB123-x', 'xORB9', 'Guest-ORB12345'].each { n ->
    check("guard: '${n}' booking", app.isBookingName(n))
}
['ORBIT', 'Corbin', 'ORB', 'ORB-Guest', 'orb123', 'Orb1', 'SBA: ORBIT'].each { n ->
    check("guard: '${n}' not booking", !app.isBookingName(n))
}
['SBA: Corbin'].each { n ->
    app.request = [JSON: [slot: 2, code: '12345678', name: n]]
    check("write name '${n}' allowed", app.apiSetCode().status == 202)
}
['SBA: GT:ORB123-x', 'SBA: G:ORB1-x', 'SBA: Name -ORB123', 'SBA: ORBIT'].each { n ->
    app.request = [JSON: [slot: 2, code: '12345678', name: n]]
    check("write name '${n}' refused", app.apiSetCode().status == 403)
}
app.request = [JSON: [slot: 2, code: '12345678', name: 'SBA: Café']]
check('non-ASCII name refused', app.apiSetCode().status == 400)
app.request = [JSON: [slot: 2, code: '12345678', name: 'SBA: a\nb']]
check('control char name refused', app.apiSetCode().status == 400)
app.request = [JSON: [slot: 5, code: '12345678', name: 'SBA: take over']]
check('overwrite of unmarked code in admin range refused', app.apiSetCode().status == 403)
app.request = [JSON: [slot: 26, code: '12345678', name: 'SBM: x']]
check('booking range refused', app.apiSetCode().status == 403)
app.request = [JSON: [slot: 2, code: '12ab', name: 'SBA: x']]
check('non-digit code refused', app.apiSetCode().status == 400)

app.maxManagedSlot = 1000
app.request = [JSON: [admin: [from: 1, to: 10], managed: [from: 11, to: 300]]]
check('raised local ceiling allows wider range', app.apiSetLockConfig().status == 200)
app.request = [JSON: [slot: 300, code: '12345678', name: 'SBM: x']]
check('slot beyond maxCodes "250.0" refused', app.apiSetCode().status == 400)
app.maxManagedSlot = null
check('lowering ceiling refuses old wide range', app.slotClass('7', 100) == null)
app.request = [JSON: [admin: [from: 1, to: 10], managed: [from: 11, to: 25], locks: ['7': [adopted: [40]]]]]
app.apiSetLockConfig()

app.approvedAdoptedSlots = ['7:30', '7:40']
app.request = [JSON: [admin: [from: 1, to: 10], managed: [from: 11, to: 25], locks: ['7': [adopted: [40]]]]]
app.apiSetLockConfig()
check('approvals pruned to listed adopted slots', app.approvedAdoptedSlots == ['7:40'])
app.request = [JSON: [admin: [from: 1, to: 10], managed: [from: 11, to: 25]]]
app.apiSetLockConfig()
check('approvals removed when none listed', app.approvedAdoptedSlots == null)
app.request = [JSON: [admin: [from: 1, to: 10], managed: [from: 11, to: 25], locks: ['7': [adopted: [40]]]]]
app.apiSetLockConfig()
app.approvedAdoptedSlots = ['7:40']

// Un-listed lock: nothing allowed, no fallback to the default ranges
app.state.revealTimes = []
app.params = [lockId: '8']
app.request = [JSON: [slot: 2, code: '12345678', name: 'SBA: New']]
check('un-listed lock: set refused', app.apiSetCode().status == 403)
app.params = [lockId: '8', slot: '1']
check('un-listed lock: delete refused', app.apiDeleteCode().status == 403)
check('un-listed lock: reveal refused', app.apiRevealCode().status == 403)
app.params = [lockId: '8']
def slots8 = body(app.apiListSlots()).slots
check('un-listed lock: slots allowedAs none', slots8.size() == 2 && slots8.every { it.allowedAs == null })
app.params = [lockId: '7']
check('listed lock unchanged', body(app.apiListSlots()).slots.find { it.slot == 1 }.allowedAs == 'admin')
app.params = [lockId: '7', slot: '1']
check('listed lock: reveal still ok', app.apiRevealCode().status == 200)
// Listing it with {} gives it the default ranges
app.request = [JSON: [admin: [from: 1, to: 10], managed: [from: 11, to: 25], locks: ['7': [adopted: [40]], '8': [:]]]]
check('config listing lock 8 accepted', app.apiSetLockConfig().status == 200)
app.params = [lockId: '8']
app.request = [JSON: [slot: 2, code: '12345678', name: 'SBA: New']]
check('listed-with-defaults lock: set ok', app.apiSetCode().status == 202)
app.request = [JSON: [admin: [from: 1, to: 10], managed: [from: 11, to: 25], locks: ['7': [adopted: [40]]]]]
app.apiSetLockConfig()
app.approvedAdoptedSlots = ['7:40']
app.state.revealTimes = []

// Booking guard on current names: Forbes passes, "ORB123-Guest" / "GT: ORB123-Guest" refused
app.state.revealTimes = []
app.params = [lockId: '7', slot: '5']
lock.attrs.lockCodes = lock.attrs.lockCodes.replace('"name":"Old"', '"name":"SBA: Forbes"')
check('reveal SBA: Forbes allowed', app.apiRevealCode().status == 200)
lock.attrs.lockCodes = lock.attrs.lockCodes.replace('"name":"SBA: Forbes"', '"name":"ORB123-Guest"')
check('ORB123-Guest refused', app.apiDeleteCode().status == 403)
lock.attrs.lockCodes = lock.attrs.lockCodes.replace('"name":"ORB123-Guest"', '"name":"GT: ORB123-Guest"')
check('GT: ORB123-Guest refused', app.apiDeleteCode().status == 403)
lock.attrs.lockCodes = lock.attrs.lockCodes.replace('"name":"GT: ORB123-Guest"', '"name":"Guest-ORB12345"')
check('Guest-ORB12345 refused', app.apiDeleteCode().status == 403)
lock.attrs.lockCodes = lock.attrs.lockCodes.replace('"name":"Guest-ORB12345"', '"name":"Guest -ORB12345"')
check('Guest -ORB12345 refused', app.apiDeleteCode().status == 403)
['GT:ORB123-x', 'G:ORB1-x', 'Name -ORB123'].inject('Guest -ORB12345') { prev, n ->
    lock.attrs.lockCodes = lock.attrs.lockCodes.replace("\"name\":\"${prev}\"", "\"name\":\"${n}\"")
    check("current name '${n}' refused (write, delete, reveal)", app.apiDeleteCode().status == 403 && app.apiRevealCode().status == 403 &&
        { app.request = [JSON: [slot: 5, code: '12345678', name: 'SBA: x']]; app.apiSetCode().status == 403 }())
    n
}
['SBA: ORBIT'].inject('Name -ORB123') { prev, n ->
    lock.attrs.lockCodes = lock.attrs.lockCodes.replace("\"name\":\"${prev}\"", "\"name\":\"${n}\"")
    app.state.revealTimes = []
    check("current name '${n}' refused (fails closed, as on registered slots)", app.apiRevealCode().status == 403)
    n
}
['SBA: Corbin'].inject('SBA: ORBIT') { prev, n ->
    lock.attrs.lockCodes = lock.attrs.lockCodes.replace("\"name\":\"${prev}\"", "\"name\":\"${n}\"")
    app.state.revealTimes = []
    check("current name '${n}' not a booking code (reveal allowed)", app.apiRevealCode().status == 200)
    n
}
lock.attrs.lockCodes = lock.attrs.lockCodes.replace('"name":"SBA: Corbin"', '"name":"Old"')
app.state.revealTimes = []

app.params = [lockId: '7', slot: '12']
check('delete managed ok', app.apiDeleteCode().status == 202)
app.params = [lockId: '7', slot: '5']
check('delete unmarked admin-range code refused', app.apiDeleteCode().status == 403)
check('reveal unmarked admin-range code refused', app.apiRevealCode().status == 403)

app.state.revealTimes = []
app.params = [lockId: '7', slot: '1']
def rev = app.apiRevealCode()
check('reveal SBA ok', rev.status == 200 && body(rev).code == '11111111')
app.params = [lockId: '7', slot: '40']
check('reveal approved adopted ok', app.apiRevealCode().status == 200)
app.params = [lockId: '7', slot: '1']
(1..8).each { app.apiRevealCode() }
check('reveal rate-limited', app.apiRevealCode().status == 429)

check('no codes logged', !app.logged.any { it.toString() =~ /1111|2222|3333|4444|5555|12345678/ })

app.lockManagementEnabled = false
check('disabled -> 404', app.apiListLocks().status == 404)

// Off -> on takes effect on Done and rotates the token before any registration
app.state.remove('lockMgmtLastEnabled')
app.lockManagementEnabled = true
app.state.accessToken = 'tok-abandoned-reconnect'
int postsBefore = app.posts.size()
check('ticked, page only: not on yet, token kept', app.syncFeatures(false) == false && app.state.lockMgmtLastEnabled == null &&
    app.state.accessToken == 'tok-abandoned-reconnect' && app.apiListLocks().status == 404)
check('enable handled without registering', app.syncFeatures(true) == false && app.posts.size() == postsBefore)
check('token rotated on enable', app.state.accessToken != 'tok-abandoned-reconnect' && app.state.lockMgmtLastEnabled == true)

// Disable without Done (submitOnChange): rotate, clear rules, notify
app.lockManagementEnabled = true
app.state.lockMgmtLastEnabled = true
app.state.lockMgmtRegistered = true
String oldToken = 'tok-old'
app.state.accessToken = oldToken
app.lockManagementEnabled = false
int before = app.posts.findAll { it.cb == 'registerCallback' }.size()
check('in-flight changes exist before disable', app.state.pendingCodeChanges?.values()?.any { it.status == 'pending' })
check('sync handled disable', app.syncFeatures(false) == true)
check('pending changes (and codes) dropped on disable', app.state.pendingCodeChanges == null && !app.scheduled.any { it.handler == 'verifyCodeChanges' })
check('in-flight changes reported failed on disable', app.posts.any { it.params.body?.contains('lock_management_disabled') })
check('token rotated on disable', app.state.accessToken != oldToken)
check('rules cleared on disable', app.state.lockConfig == null && app.approvedAdoptedSlots == null)
def reg = new JsonSlurper().parseText(app.posts[-1].params.body)
check('disable notified', app.posts.findAll { it.cb == 'registerCallback' }.size() == before + 1 && reg.lockManagement == false && reg.codeManagement == false && reg.appAccessToken == null)
check('second sync no-op', app.syncFeatures(false) == false)

app.lockManagementEnabled = true
app.state.lockMgmtLastEnabled = true
lock.attrs.lockCodes = 'ENCRYPTEDBLOB'
app.params = [lockId: '7']
check('encrypted unreadable -> 409', app.apiListSlots().status == 409)

app.registerWithPlatform()
reg = new JsonSlurper().parseText(app.posts[-1].params.body)
check('register url', app.posts[-1].params.uri == 'https://ingest.test/v1/webhooks/hubitat/register')
check('register payload', reg.lockManagement == true && reg.codeManagement == true && reg.lockControl == false && reg.deviceControl == false && reg.appAccessToken && reg.appId == '42')
app.state.ingestUrl = 'http://ingest.test/v1/webhooks/hubitat'
before = app.posts.size()
app.registerWithPlatform()
check('no token over http', app.posts.size() == before)

// --- Register only when needed; reconnect instead of a raw 403 (#522) ---
app.state.ingestUrl = 'https://ingest.test/v1/webhooks/hubitat'
def registers = { app.posts.findAll { it.cb == 'registerCallback' } }
def regBody = { new JsonSlurper().parseText(registers()[-1].params.body) }
app.posts.clear(); app.logged.clear()
app.lockManagementEnabled = false
app.state.lockMgmtLastEnabled = false
app.state.remove('lockMgmtRegistered'); app.state.remove('lockMgmtRegisteredAt')
app.updated()
check('off and never registered: Done sends no register', registers().isEmpty())
app.registerWithPlatform(false)
check('off and never registered: disconnect-style disable not sent', registers().isEmpty())
app.state.lockMgmtRegisteredAt = '2026-10-20 10:00'
app.updated()
check('off, registered on 1.2.0 (registeredAt only): disable sent', registers().size() == 1 && regBody().lockManagement == false && regBody().appAccessToken == null)
app.posts.clear()
app.state.lockMgmtRegistered = true
app.state.remove('lockMgmtRegisteredAt')
app.updated()
check('off, previously registered: disable sent', registers().size() == 1 && regBody().lockManagement == false)
app.posts.clear()
app.lockManagementEnabled = true
app.state.lockMgmtLastEnabled = true
app.state.lockMgmtRegistered = false
app.updated()
check('on: register sent even if never registered', registers().size() == 1 && regBody().lockManagement == true && regBody().appAccessToken)

// 403 TOKEN_NOT_BOUND_TO_APP on enable: reconnect message, no raw 403, no retry
app.posts.clear(); app.logged.clear(); app.scheduled.clear()
app.state.remove('lockMgmtRegisterError')
app.registerCallback(new FakeResp(status: 403, body: '{"error":"Forbidden","code":"TOKEN_NOT_BOUND_TO_APP"}'), [enabled: true])
check('403 unbound: reconnect required', app.state.lockMgmtReconnectRequired == true)
check('403 unbound: no raw error shown', app.state.lockMgmtRegisterError == null)
check('403 unbound: logs the reconnect message', app.logged.any { it.toString().contains('Reconnect to SignalBricks to enable lock management') } && !app.logged.any { it.toString().contains('403') })
check('403 unbound: no retry (no post, nothing scheduled)', app.posts.isEmpty() && app.scheduled.isEmpty())
check('403 unbound: not marked registered', app.state.lockMgmtRegistered == false)
app.logged.clear()
app.registerCallback(new FakeResp(status: 403, body: '{"error":"Forbidden","code":"TOKEN_NOT_BOUND_TO_APP"}'), [enabled: true])
check('403 unbound again: not logged again', app.logged.isEmpty())

// 200 reconnect_required on a disable: same message, registration state kept
app.state.remove('lockMgmtReconnectRequired')
app.state.lockMgmtRegistered = true
app.state.remove('lockMgmtRegisteredAt')
app.registerCallback(new FakeResp(status: 200, body: '{"lock_management":false,"connected":false,"reconnect_required":true}'), [enabled: false])
check('200 reconnect_required: reconnect required', app.state.lockMgmtReconnectRequired == true && app.state.lockMgmtRegisterError == null)
check('200 reconnect_required: not counted as registered or cleared', app.state.lockMgmtRegistered == true && app.state.lockMgmtRegisteredAt == null)
check('200 reconnect_required: no retry', app.posts.isEmpty() && app.scheduled.isEmpty())

// Other errors still show the status
app.registerCallback(new FakeResp(status: 403, body: '{"error":"Forbidden"}'), [enabled: true])
check('other 403: error shown', app.state.lockMgmtRegisterError?.endsWith('HTTP 403'))
app.registerCallback(new FakeResp(status: 500, body: 'not json'), [enabled: true])
check('unparseable error body: error shown', app.state.lockMgmtRegisterError?.endsWith('HTTP 500'))

// Bound token: enable then disable clear the message and track registration
app.registerCallback(new FakeResp(status: 200, body: '{"lock_management":true,"connected":true,"registered_at":"2026-10-26T12:00:00.000Z"}'), [enabled: true])
check('bound enable: registered, message cleared', app.state.lockMgmtRegistered == true && app.state.lockMgmtReconnectRequired == null && app.state.lockMgmtRegisterError == null && app.state.lockMgmtRegisteredAt)
app.registerCallback(new FakeResp(status: 200, body: '{"lock_management":false,"connected":false,"registered_at":"2026-10-26T12:00:00.000Z"}'), [enabled: false])
check('bound disable: no longer registered', app.state.lockMgmtRegistered == false)
app.posts.clear()
app.lockManagementEnabled = false
app.state.lockMgmtLastEnabled = false
app.updated()
check('after a registered disable: Done sends nothing', registers().isEmpty())

// Disconnect clears the flags
app.state.lockMgmtReconnectRequired = true
app.state.lockMgmtRegistered = true
app.appButtonHandler('btnDisconnect')
check('disconnect sends the disable when registered', registers().size() == 1 && regBody().lockManagement == false)
check('disconnect clears registration flags', app.state.lockMgmtRegistered == null && app.state.lockMgmtReconnectRequired == null)
app.state.sbToken = 'ingest-fake'
app.posts.clear(); app.logged.clear(); app.scheduled.clear()

// --- Set/delete verification, retry and result events (#520) ---
app.lockManagementEnabled = true
app.state.lockMgmtLastEnabled = true
app.state.ingestUrl = 'https://ingest.test/v1/webhooks/hubitat'
def lock3 = new FakeLock(id: '9', displayName: 'Side', name: 'Side', label: 'Side', applyCommands: true)
lock3.attrs.maxCodes = 30
lock3.attrs.lockCodes = '{"1":{"name":"SBA: Owner","code":"80801111"},"20":{"name":"Legacy","code":"80802020"}}'
app.codeLocks = [lock, lock2, lock3]
def cfg9 = [admin: [from: 1, to: 10], managed: [from: 11, to: 25], locks: ['9': [adopted: [20]]]]
app.request = [JSON: cfg9]
check('config with lock 9 accepted', app.apiSetLockConfig().status == 200)
app.posts.clear(); app.logged.clear(); app.scheduled.clear()
app.fakeNow = System.currentTimeMillis()
app.state.remove('pendingCodeChanges'); app.state.retryTimes = []
List responses = []
def call = { String handler -> def r = app."${handler}"(); responses << r; r }
def results = {
    app.posts.findAll { it.params.body?.contains('"lock_code_result"') }.collect {
        def b = new JsonSlurper().parseText(it.params.body)
        b + [d: new JsonSlurper().parseText(b.data)]
    }
}
// Moves the clock to the scheduled verification job and runs it; returns the job.
def tick = {
    def job = app.scheduled.find { it.handler == 'verifyCodeChanges' }
    if (!job) return null
    app.scheduled.remove(job)
    app.fakeNow += (job.secs as long) * 1000L
    app.verifyCodeChanges()
    job
}
def verifyJobs = { app.scheduled.findAll { it.handler == 'verifyCodeChanges' } }
def pendingFor = { Integer slot -> app.state.pendingCodeChanges?.get("9:${slot}".toString()) }
String R1 = '3f2a1b4c-5d6e-4f70-8a9b-0c1d2e3f4a5b'

// Confirmed on the first check, platform requestId echoed
app.params = [lockId: '9']
app.request = [JSON: [slot: 3, code: '90903333', name: 'SBA: Cleaner', requestId: R1.toUpperCase()]]
def setResp = call('apiSetCode')
check('set 202 echoes platform requestId (lower-cased)', setResp.status == 202 && body(setResp).requestId == R1)
check('set response has no code', !setResp.data.contains('90903333') && !body(setResp).containsKey('code'))
check('pending kept with code in state', pendingFor(3)?.code == '90903333' && pendingFor(3).attempts == 1 && pendingFor(3).requestId == R1)
check('first check scheduled at 30s', verifyJobs()*.secs == [30])
check('expiry scheduled ~24h', app.scheduled.find { it.handler == 'expirePendingCodeChanges' }?.secs >= 86399)
tick()
def r1 = results()[-1]
check('confirmed result event', r1.name == 'lock_code_result' && r1.value == 'confirmed' && r1.deviceId == '9')
check('confirmed payload', r1.d == [lockId: '9', slot: 3, action: 'set', result: 'confirmed', attempts: 1, requestId: R1, name: 'SBA: Cleaner'])
check('confirmed change cleared', pendingFor(3) == null && !verifyJobs())
check('result sent to ingest URL with ingestion token', app.posts[-1].params.uri == 'https://ingest.test/v1/webhooks/hubitat' && app.posts[-1].params.headers.Authorization == 'Bearer ingest-fake')

// Request ids
app.request = [JSON: [slot: 3, code: '90903334', name: 'SBA: Cleaner', requestId: 'not-a-uuid']]
check('invalid requestId -> 400', call('apiSetCode').status == 400)
app.request = [JSON: [slot: 3, code: '90903334', name: 'SBA: Cleaner']]
def genResp = call('apiSetCode')
check('missing requestId -> hub UUID', body(genResp).requestId ==~ /[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}/)
tick()
check('changed code under the same name confirmed by code match', results()[-1].value == 'confirmed')
app.request = [JSON: [slot: 3, code: '90903335', name: 'SBA: Cleaner']]
lock3.dropCommands = 1
call('apiSetCode')
tick()
check('same name but old code is not confirmed', results()[-1].value == 'confirmed' && results().size() == 2 && pendingFor(3)?.status == 'pending')
tick(); tick()
check('...then confirmed after re-send', results()[-1].d.attempts == 2 && results()[-1].value == 'confirmed')

// Retry then confirmed, with backoff
lock3.dropCommands = 1
app.request = [JSON: [slot: 4, code: '90904444', name: 'SBA: Plumber']]
call('apiSetCode')
int n = results().size()
tick()
check('not applied at 30s: final check at 120s', pendingFor(4).check == 2 && verifyJobs()*.secs == [90] && results().size() == n)
tick()
check('re-sent after attempt 1', lock3.calls.count { it == ['setCode', 4, 'SBA: Plumber'] } == 2 && pendingFor(4).attempts == 2)
tick()
check('confirmed on attempt 2', results()[-1].value == 'confirmed' && results()[-1].d.attempts == 2 && pendingFor(4) == null)

// Failed after max attempts, backoff on later attempts
lock3.dropCommands = 99
app.request = [JSON: [slot: 5, code: '90905555', name: 'SBA: Painter']]
call('apiSetCode')
List finalDelays = []
while (true) {
    def job = tick()
    if (!job) break
    if (pendingFor(5)?.status == 'pending' && pendingFor(5).check == 2) finalDelays << verifyJobs()[0].secs
}
def failed = results()[-1]
check('failed after 3 attempts', failed.value == 'failed' && failed.d.attempts == 3 && failed.d.reason == 'not_applied')
check('exactly 3 sends', lock3.calls.count { it == ['setCode', 5, 'SBA: Painter'] } == 3)
check('final checks back off (120s, 150s, 180s after send)', finalDelays == [90, 120, 150])
check('failed change kept for retry', pendingFor(5)?.status == 'failed' && pendingFor(5).code == '90905555')

// Retry endpoint
lock3.dropCommands = 0
app.params = [lockId: '9', slot: '5']
app.request = [JSON: [:]]
def retryResp = call('apiRetryCode')
check('retry 202 with same requestId', retryResp.status == 202 && body(retryResp).requestId == failed.d.requestId && body(retryResp).action == 'set')
check('retry response has no code', !retryResp.data.contains('90905555'))
check('retry resets attempts', pendingFor(5).attempts == 1 && pendingFor(5).status == 'pending')
tick()
check('retry confirmed', results()[-1].value == 'confirmed' && results()[-1].d.attempts == 1 && pendingFor(5) == null)
check('retry with nothing pending -> 404', call('apiRetryCode').status == 404)
app.params = [lockId: '9', slot: '9']
check('retry on a never-changed slot -> 404', call('apiRetryCode').status == 404)
app.params = [lockId: '9', slot: 'x']
check('retry invalid slot -> 400', call('apiRetryCode').status == 400)
app.state.retryTimes = []
app.params = [lockId: '9', slot: '9']
(1..10).each { call('apiRetryCode') }
check('retry rate-limited (10/min)', call('apiRetryCode').status == 429)
app.state.retryTimes = []

// Auto-retry stops once the slot is no longer allowed
lock3.dropCommands = 99
app.params = [lockId: '9']
app.request = [JSON: [slot: 6, code: '90906666', name: 'SBA: Guard']]
call('apiSetCode')
tick()
app.request = [JSON: [admin: [from: 1, to: 5], managed: [from: 11, to: 25], locks: ['9': [adopted: [20]]]]]
app.apiSetLockConfig()
check('narrowed rules: in-flight change reported failed', results()[-1].value == 'failed' && results()[-1].d.reason == 'slot_not_allowed' && results()[-1].d.attempts == 1)
check('narrowed rules: change (and code) dropped', pendingFor(6) == null)
tick()
check('only one send', lock3.calls.count { it[0] == 'setCode' && it[1] == 6 } == 1)
app.params = [lockId: '9', slot: '6']
check('retry after narrowing -> 404', call('apiRetryCode').status == 404)
app.request = [JSON: cfg9]
app.apiSetLockConfig()

// Superseded (set by set, then set by delete)
String RA = 'aaaaaaaa-0000-4000-8000-000000000001'
String RB = 'bbbbbbbb-0000-4000-8000-000000000002'
String RC = 'cccccccc-0000-4000-8000-000000000003'
lock3.dropCommands = 0
lock3.applyCommands = false
app.params = [lockId: '9']
app.request = [JSON: [slot: 7, code: '90907777', name: 'SBM: First', requestId: RA]]
check('refused request creates no pending change', call('apiSetCode').status == 403 && pendingFor(7) == null)
app.request = [JSON: [slot: 7, code: '90907777', name: 'SBA: First', requestId: RA]]
call('apiSetCode')
app.request = [JSON: [slot: 7, code: '90907778', name: 'SBA: Second', requestId: RB]]
call('apiSetCode')
def sup = results()[-1]
check('superseded result for the old request', sup.value == 'superseded' && sup.d.requestId == RA && sup.d.slot == 7 && sup.d.attempts == 1)
check('new request is the pending one', pendingFor(7).requestId == RB && pendingFor(7).code == '90907778')
lock3.applyCommands = true
int before7 = results().size()
tick()
check('stale check for superseded request does nothing', results().size() == before7)
lock3.attrs.lockCodes = groovy.json.JsonOutput.toJson((new JsonSlurper().parseText(lock3.attrs.lockCodes) as Map) + ['7': [name: 'SBA: Second', code: '90907778']])
app.params = [lockId: '9', slot: '7', requestId: RC]
app.request = [:]
def delResp = call('apiDeleteCode')
check('delete 202 echoes query requestId', delResp.status == 202 && body(delResp).requestId == RC)
check('delete supersedes the set', results()[-1].value == 'superseded' && results()[-1].d.requestId == RB)
check('delete pending holds no code', pendingFor(7).action == 'delete' && !pendingFor(7).containsKey('code'))
while (tick()) {}
def del = results()[-1]
check('delete confirmed', del.value == 'confirmed' && del.d.action == 'delete' && del.d.requestId == RC && del.d.name == 'SBA: Second')
app.params = [lockId: '9', slot: '7', requestId: 'zzz']
check('delete invalid requestId -> 400', call('apiDeleteCode').status == 400)

// Adopted slot: name not SBA:/SBM:, so not reported
app.params = [lockId: '9', slot: '20']
call('apiDeleteCode')
tick()
check('adopted delete confirmed without name', results()[-1].value == 'confirmed' && !results()[-1].d.containsKey('name'))

// Initialize (Done) reschedules in-flight checks
lock3.dropCommands = 99
app.params = [lockId: '9']
app.request = [JSON: [slot: 8, code: '90908888', name: 'SBA: Resume']]
call('apiSetCode')
app.initialize()
check('initialize resumes verification', verifyJobs()*.secs == [30] && pendingFor(8).check == 1 && app.scheduled.any { it.handler == 'expirePendingCodeChanges' })

// Expiry: a failed change goes after 24h; one still in flight is reported failed
while (tick()) {}
check('slot 8 failed', pendingFor(8)?.status == 'failed')
app.request = [JSON: [slot: 9, code: '90909999', name: 'SBA: Late']]
call('apiSetCode')
app.fakeNow += 24L * 60 * 60 * 1000 + 1000
app.expirePendingCodeChanges()
check('expired in-flight change reported failed', results()[-1].value == 'failed' && results()[-1].d.reason == 'expired' && results()[-1].d.slot == 9)
check('expired changes (and codes) cleared', app.state.pendingCodeChanges == null && !app.scheduled.any { it.handler == 'expirePendingCodeChanges' })
app.params = [lockId: '9', slot: '8']
check('retry after expiry -> 404', call('apiRetryCode').status == 404)

// Slot taken over since the request (#520 review): no re-send, change dropped
def putSlot = { Integer slot, String name, def code ->
    Map m = new JsonSlurper().parseText(lock3.attrs.lockCodes) as Map
    if (name == null) m.remove(slot.toString()) else m[slot.toString()] = [name: name, code: code]
    lock3.attrs.lockCodes = groovy.json.JsonOutput.toJson(m)
}
app.state.writeTimes = []
lock3.dropCommands = 99
app.params = [lockId: '9']
app.request = [JSON: [slot: 11, code: '91911111', name: 'SBM: Temp']]
call('apiSetCode')
tick()
putSlot(11, 'SBM: Other', '91919999')
tick()
check('set: slot taken by another name -> failed slot_changed', results()[-1].value == 'failed' && results()[-1].d.reason == 'slot_changed' && results()[-1].d.slot == 11)
check('set: not re-sent, change dropped', lock3.calls.count { it[0] == 'setCode' && it[1] == 11 } == 1 && pendingFor(11) == null)
putSlot(12, 'SBM: Old', '91912222')
app.params = [lockId: '9', slot: '12']
call('apiDeleteCode')
tick()
putSlot(12, 'SBM: New', '91912223')
tick()
check('delete: slot renamed since request -> failed slot_changed', results()[-1].d.reason == 'slot_changed' && results()[-1].d.action == 'delete' && pendingFor(12) == null)
check('delete: not re-sent', lock3.calls.count { it == ['deleteCode', 12] } == 1)
// Set over an existing SBM: code: the slot may still hold its earlier name
putSlot(14, 'SBM: Before', '91914440')
lock3.dropCommands = 1
app.params = [lockId: '9']
app.request = [JSON: [slot: 14, code: '91914444', name: 'SBM: After']]
call('apiSetCode')
tick(); tick(); tick()
check('set: slot still holding its earlier name is re-sent and confirmed', results()[-1].value == 'confirmed' && results()[-1].d.attempts == 2)
// Retry endpoint refuses (and drops) a failed change whose slot changed
lock3.dropCommands = 99
app.request = [JSON: [slot: 13, code: '91913333', name: 'SBM: Retry']]
call('apiSetCode')
while (tick()) {}
check('slot 13 failed and kept', pendingFor(13)?.status == 'failed')
putSlot(13, 'SBM: Someone', '91913334')
int nRes = results().size()
app.params = [lockId: '9', slot: '13']
def chResp = call('apiRetryCode')
check('retry on changed slot -> 409 slot_changed', chResp.status == 409 && body(chResp).error == 'slot_changed')
check('retry on changed slot: dropped, failure not re-reported', pendingFor(13) == null && results().size() == nRes)
lock3.dropCommands = 0

// Lock removed from lock code management: failed and dropped
lock3.dropCommands = 99
app.params = [lockId: '9']
app.request = [JSON: [slot: 15, code: '91915555', name: 'SBM: Gone']]
call('apiSetCode')
app.codeLocks = [lock, lock2]
tick()
check('lock no longer selected -> failed lock_not_found, dropped', results()[-1].d.reason == 'lock_not_found' && pendingFor(15) == null)
app.codeLocks = [lock, lock2, lock3]
lock3.dropCommands = 0

// Cap on pending changes
Map full = [:]
(1..99).each { full["9:${200 + it}".toString()] = [lockId: '9', slot: 200 + it, action: 'delete', requestId: R1, attempts: 3, createdAt: app.now(), status: 'failed', seq: 1] }
full['9:16'] = [lockId: '9', slot: 16, action: 'delete', requestId: R1, attempts: 3, createdAt: app.now(), status: 'failed', seq: 1]
app.state.pendingCodeChanges = full
app.request = [JSON: [slot: 17, code: '91917777', name: 'SBM: Cap']]
def capResp = call('apiSetCode')
check('100 pending -> 429 too_many_pending', capResp.status == 429 && body(capResp).error == 'too_many_pending')
app.request = [JSON: [slot: 16, code: '91916666', name: 'SBM: Replace']]
check('replacing a pending slot is allowed at the cap', call('apiSetCode').status == 202 && pendingFor(16).code == '91916666')
app.state.remove('pendingCodeChanges')
app.scheduled.clear()

// Write rate limit (30/min, separate from reveal/retry)
lock3.applyCommands = false
app.state.writeTimes = []
app.request = [JSON: [slot: 17, code: '91917777', name: 'SBM: Rate']]
(1..30).each { call('apiSetCode') }
check('31st set in a minute -> 429', call('apiSetCode').status == 429)
check('one pending change and one check job per slot after 30 sets', app.state.pendingCodeChanges.size() == 1 && verifyJobs().size() == 1)
app.params = [lockId: '9', slot: '17']
check('retry has its own bucket', call('apiRetryCode').status == 202)
app.fakeNow += 61000L
app.params = [lockId: '9']
check('write limit resets after a minute', call('apiSetCode').status == 202)
app.state.remove('pendingCodeChanges')
app.scheduled.clear()
lock3.applyCommands = true

// An unnamed code appearing in a slot that was empty is not ours (adopted
// slot 20, where no SBA:/SBM: marker rule applies)
lock3.dropCommands = 99
app.params = [lockId: '9']
app.request = [JSON: [slot: 20, code: '91922222', name: 'Fresh Legacy']]
call('apiSetCode')
check('empty slot: prevName is null', pendingFor(20).prevName == null)
tick()
lock3.attrs.lockCodes = groovy.json.JsonOutput.toJson((new JsonSlurper().parseText(lock3.attrs.lockCodes) as Map) + ['20': [code: '91922229']])
tick()
check('unnamed before and now -> slot_unnamed, not re-sent', results()[-1].d.reason == 'slot_unnamed' && results()[-1].d.slot == 20 && lock3.calls.count { it[0] == 'setCode' && it[1] == 20 } == 1)
putSlot(20, null, null)

// A driver placeholder name ("Code 20", none) never counts as ours on a
// re-send (signalbricks platform #1730): only the slot's code does, the one
// it held at request time (prevCode) or the change's own.
// (A closure: the script body is at the JVM method size limit.)
def placeholderCases = {
    int phLogMark = app.logged.size(), phPostMark = app.posts.size(), phRespMark = responses.size()
    def phSets = { lock3.calls.count { it[0] == 'setCode' && it[1] == 20 } }
    def phDeletes = { lock3.calls.count { it == ['deleteCode', 20] } }
    ['Code 20', 'Code20', 'User #20', '20', '  '].each { ph ->
        putSlot(20, ph, '91920000')
        lock3.dropCommands = 99
        app.params = [lockId: '9']
        app.request = [JSON: [slot: 20, code: '91920001', name: 'Owner Two']]
        call('apiSetCode')
        check("set over ${ph.inspect()}: prevName and request-time code kept", pendingFor(20)?.prevName == ph && pendingFor(20)?.prevCode == '91920000')
        tick()
        // Another code under the same placeholder name
        putSlot(20, ph, '91920009')
        int sets = phSets()
        tick()
        check("set over ${ph.inspect()}: other code -> re-send refused (slot_placeholder_name), dropped", results()[-1].value == 'failed' && results()[-1].d.reason == 'slot_placeholder_name' &&
            results()[-1].d.slot == 20 && pendingFor(20) == null)
        check("set over ${ph.inspect()}: not re-sent", phSets() == sets)
    }
    // Still the request-time code: re-sent and confirmed
    putSlot(20, 'Code 20', '91920040')
    lock3.dropCommands = 1
    app.request = [JSON: [slot: 20, code: '91920041', name: 'Owner Two']]
    call('apiSetCode')
    tick(); tick(); tick()
    check('set over a placeholder holding the request-time code: re-sent and confirmed', results()[-1].value == 'confirmed' && results()[-1].d.slot == 20 && results()[-1].d.attempts == 2)
    // The change's own code under the placeholder name (a driver that renames): re-sent
    putSlot(20, 'Code 20', '91920042')
    lock3.dropCommands = 99
    app.request = [JSON: [slot: 20, code: '91920043', name: 'Owner Two']]
    call('apiSetCode')
    tick()
    putSlot(20, 'Code 20', '91920043')
    int ownSets = phSets()
    tick()
    check('set: own code under the placeholder name -> re-sent', phSets() == ownSets + 1 && pendingFor(20)?.status == 'pending' && pendingFor(20)?.attempts == 2)
    app.state.remove('pendingCodeChanges'); app.scheduled.clear()
    // No request-time code (empty slot then, or a masked code): refused
    putSlot(20, null, null)
    app.request = [JSON: [slot: 20, code: '91920011', name: 'Code 20']]
    call('apiSetCode')
    check('empty slot at request: no request-time code', !pendingFor(20).containsKey('prevCode'))
    tick()
    putSlot(20, 'Code 20', '91920019')
    int noSnapSets = phSets()
    tick()
    check('no request-time code: re-send refused', results()[-1].d.reason == 'slot_placeholder_name' && phSets() == noSnapSets)
    putSlot(20, 'Code 20', '****')
    app.request = [JSON: [slot: 20, code: '91920012', name: 'Owner Two']]
    call('apiSetCode')
    check('masked code at request: no request-time code', !pendingFor(20).containsKey('prevCode'))
    tick()
    noSnapSets = phSets()
    tick()
    check('masked code at request: re-send refused', results()[-1].d.reason == 'slot_placeholder_name' && phSets() == noSnapSets)
    // No request-time code: the change's own name and code confirm as usual...
    putSlot(20, null, null)
    app.request = [JSON: [slot: 20, code: '91920013', name: 'Code 20']]
    call('apiSetCode')
    tick()
    putSlot(20, 'Code 20', '91920013')
    tick()
    check('no request-time code: own placeholder name and own code -> confirmed', results()[-1].value == 'confirmed' && results()[-1].d.slot == 20 && pendingFor(20) == null)
    // ...but its own code under the old placeholder name is refused
    putSlot(20, 'Code 20', '****')
    app.request = [JSON: [slot: 20, code: '91920014', name: 'Owner Two']]
    call('apiSetCode')
    tick()
    putSlot(20, 'Code 20', '91920014')
    noSnapSets = phSets()
    tick()
    check('no request-time code: own code under the old placeholder name -> refused', results()[-1].d.reason == 'slot_placeholder_name' && phSets() == noSnapSets && pendingFor(20) == null)
    // Delete: re-sent while the slot holds the request-time code, refused once it holds another
    putSlot(20, 'Code 20', '91920050')
    lock3.dropCommands = 1
    app.params = [lockId: '9', slot: '20']
    call('apiDeleteCode')
    check('delete: request-time code kept', pendingFor(20)?.prevCode == '91920050')
    tick(); tick(); tick()
    check('delete of a placeholder slot holding the request-time code: re-sent and confirmed', results()[-1].value == 'confirmed' && results()[-1].d.action == 'delete' && results()[-1].d.attempts == 2)
    putSlot(20, 'Code 20', '91920020')
    lock3.dropCommands = 99
    int deletes = phDeletes()
    call('apiDeleteCode')
    tick()
    putSlot(20, 'Code 20', '91920029')
    tick()
    check('delete: other code under the placeholder name -> re-send refused, dropped', results()[-1].d.action == 'delete' && results()[-1].d.reason == 'slot_placeholder_name' &&
        pendingFor(20) == null && phDeletes() == deletes + 1)
    // Retry endpoint: the same rule
    def phPending = { Map extra -> app.state.pendingCodeChanges = ['9:20': [lockId: '9', slot: 20, action: 'set', name: 'Owner Two', prevName: 'Code 20', code: '91920021', requestId: R1,
        attempts: 3, createdAt: app.now(), status: 'failed', reason: 'not_applied', seq: 1] + extra] }
    putSlot(20, 'Code 20', '91920020')
    app.params = [lockId: '9', slot: '20']
    phPending([:])
    def phRetry = call('apiRetryCode')
    check('retry, no request-time code (older pending change) -> 409 slot_placeholder_name, dropped', phRetry.status == 409 && body(phRetry).error == 'slot_placeholder_name' && pendingFor(20) == null)
    phPending([prevCode: '91920029'])
    phRetry = call('apiRetryCode')
    check('retry, other code under the placeholder name -> 409 slot_placeholder_name', phRetry.status == 409 && body(phRetry).error == 'slot_placeholder_name' && pendingFor(20) == null)
    phPending([prevCode: '91920020'])
    phRetry = call('apiRetryCode')
    check('retry, slot still holds the request-time code -> 202, re-sent', phRetry.status == 202 && pendingFor(20)?.status == 'pending')
    app.state.remove('pendingCodeChanges'); app.scheduled.clear()
    // Real names still re-send as before: custom (adopted) and SBA:
    // No request-time code kept where no placeholder name is involved
    lock3.dropCommands = 99
    putSlot(20, 'Owner', '91920032')
    app.params = [lockId: '9']
    app.request = [JSON: [slot: 20, code: '91920033', name: 'Owner Three']]
    call('apiSetCode')
    check('set over a custom name: no request-time code kept', pendingFor(20) != null && !pendingFor(20).containsKey('prevCode'))
    putSlot(8, 'SBA: Shelf', '90908880')
    app.params = [lockId: '9', slot: '8']
    call('apiDeleteCode')
    check('delete of an SBA: slot: no request-time code kept', pendingFor(8)?.action == 'delete' && !pendingFor(8).containsKey('prevCode'))
    app.state.remove('pendingCodeChanges'); app.scheduled.clear()
    putSlot(8, null, null)
    lock3.dropCommands = 1
    putSlot(20, 'Owner', '91920030')
    app.params = [lockId: '9']
    app.request = [JSON: [slot: 20, code: '91920031', name: 'Owner Three']]
    call('apiSetCode')
    tick(); tick(); tick()
    check('set over a custom name: re-sent and confirmed', results()[-1].value == 'confirmed' && results()[-1].d.slot == 20 && results()[-1].d.attempts == 2)
    lock3.dropCommands = 1
    putSlot(7, 'SBA: Desk', '90907770')
    app.request = [JSON: [slot: 7, code: '90907771', name: 'SBA: Desk Two']]
    call('apiSetCode')
    tick(); tick(); tick()
    check('set over an SBA: name: re-sent and confirmed', results()[-1].value == 'confirmed' && results()[-1].d.slot == 7 && results()[-1].d.attempts == 2)
    // No code from these cases (request-time, new or the slot's) in a log line, an event or a response
    List phCodes = ['91920032', '90908880', '91920019', '91920000', '91920001', '91920009', '91920040', '91920042', '91920050', '91920029', '91920020', '90907770']
    check('placeholder cases: no code in logs, events or responses', !app.logged.drop(phLogMark).any { l -> phCodes.any { l.toString().contains(it) } } &&
        !app.posts.drop(phPostMark).any { pp -> phCodes.any { pp.params.body?.contains(it) } } && !responses.drop(phRespMark).any { rr -> phCodes.any { rr?.data?.toString()?.contains(it) } })
    check('placeholder cases: refusals logged with their reason', app.logged.drop(phLogMark).any { it.toString().contains('(slot_placeholder_name)') })
    putSlot(7, null, null)
    putSlot(20, null, null)
    lock3.dropCommands = 99
    app.state.remove('pendingCodeChanges'); app.scheduled.clear()
    // Same placeholder rule as SignalBricks' looksLikePlaceholderName: JavaScript's
    // \s for spaces (not U+200B, U+0085, U+180E or U+2060) and ASCII digits only
    ['Code 27', 'code #3', 'User 5', 'Slot 9', '27', ' ', 'User Code 4', 'Lock Code 12', 'PIN 2', 'Position 7', 'Code14', 'Code No. 8', '', null, '\u0009Code 3\u0009', '\u000ACode 3\u000A', '\u000BCode 3\u000B', '\u000CCode 3\u000C', '\u000DCode 3\u000D', '\u0020Code 3\u0020', '\u00A0Code 3\u00A0', '\u1680Code 3\u1680', '\u2000Code 3\u2000', '\u2005Code 3\u2005', '\u200ACode 3\u200A', '\u2028Code 3\u2028', '\u2029Code 3\u2029', '\u202FCode 3\u202F', '\u205FCode 3\u205F', '\u3000Code 3\u3000', '\uFEFFCode 3\uFEFF', 'Code\u00A03', '\u3000'].each { nm ->
        check("placeholder: ${nm?.inspect()}", app.isPlaceholderName(nm))
    }
    ['Owner', 'Code Red', 'Cleaner 2', 'Slot machine', 'SBA: Code 1', 'SBM: 12', 'Code 1a', 'Code 3\u200B', 'Code 3\u0085', 'Code 3\u180E', 'Code 3\u2060', '\u200B', 'Code \u0663'].each { nm ->
        check("not a placeholder: ${nm.inspect()}", !app.isPlaceholderName(nm))
    }
}
placeholderCases()

// A driver that throws on re-send fails only that change, never logging the message
app.request = [JSON: [slot: 19, code: '91919191', name: 'SBM: Throw']]
call('apiSetCode')
app.request = [JSON: [slot: 21, code: '91912121', name: 'SBM: Bystander']]
call('apiSetCode')
tick()
lock3.throwOnSet = true
app.logged.clear()
tick()
lock3.throwOnSet = false
def thrown = results().find { it.d.slot == 19 && it.d.reason == 'send_error' }
check('driver exception -> failed send_error, dropped', thrown != null && thrown.value == 'failed' && pendingFor(19) == null)
check('exception logged by class name only', app.logged.any { it.toString().contains('IllegalStateException') } && !app.logged.any { it.toString().contains('91919191') || it.toString().contains('failed)') && it.toString().contains('setCode(') })
check('other due change also handled and job rescheduled', results().any { it.d.slot == 21 && it.d.reason == 'send_error' } || (pendingFor(21) != null && verifyJobs().size() == 1))
app.state.remove('pendingCodeChanges'); app.scheduled.clear()

// The first send throws (#33): 502 send_error, nothing held, the call given
// back to its rate limit, and the code in no log line, response or event
lock3.dropCommands = 99
def leaked = { String c, int postMark ->
    app.logged.any { it.toString().contains(c) || it.toString().contains('Code(') } ||
        responses.any { it?.data?.toString()?.contains(c) } || app.posts.drop(postMark).any { it.params.body?.contains(c) }
}
String SR = 'dddddddd-0000-4000-8000-000000000004'
app.params = [lockId: '9']
app.request = [JSON: [slot: 22, code: '91922220', name: 'SBM: Before throw', requestId: SR]]
call('apiSetCode')
int resMark = results().size()
int postMark = app.posts.size()
app.logged.clear()
app.state.writeTimes = [app.now()]
lock3.throwOnSet = true
app.request = [JSON: [slot: 22, code: '91922222', name: 'SBM: Throw first']]
def firstSet = call('apiSetCode')
lock3.throwOnSet = false
check('set: first send throws -> 502 send_error', firstSet.status == 502 && body(firstSet).error == 'send_error')
check('set: first send throws -> write refunded, earlier change kept and not superseded',
    app.state.writeTimes.size() == 1 && pendingFor(22)?.requestId == SR && pendingFor(22).code == '91922220' && results().size() == resMark)
check('set: first send throws -> logged by class name only', app.logged.any { it.toString().contains('IllegalStateException') } && !leaked('91922222', postMark))
app.state.remove('pendingCodeChanges'); app.scheduled.clear()
check('set: first send throws on an empty slot -> nothing pending, no job', { lock3.throwOnSet = true; def r = call('apiSetCode'); lock3.throwOnSet = false; r.status == 502 }() && pendingFor(22) == null && !verifyJobs())

// The send works but reporting the old change as superseded throws: the new
// change stays stored, the request still succeeds and the write is not refunded
String SS = 'dddddddd-0000-4000-8000-000000000005'
app.params = [lockId: '9']
app.request = [JSON: [slot: 22, code: '91922225', name: 'SBM: Before report throw', requestId: SR]]
call('apiSetCode')
app.state.writeTimes = [app.now()]
app.logged.clear()
postMark = app.posts.size()
app.throwOnPost = true
app.request = [JSON: [slot: 22, code: '91922226', name: 'SBM: Report throws', requestId: SS]]
def reportThrows = call('apiSetCode')
app.throwOnPost = false
check('superseded report throws -> 202, new change stored, write kept',
    reportThrows.status == 202 && pendingFor(22)?.requestId == SS && verifyJobs().size() == 1 && app.state.writeTimes.size() == 2)
check('superseded report throws -> logged by class name only', app.logged.any { it.toString().contains('superseded report failed') && it.toString().contains('IllegalArgumentException') } && !leaked('91922226', postMark) && !leaked('91922225', postMark))
app.state.remove('pendingCodeChanges'); app.scheduled.clear()

putSlot(25, 'SBM: Delete me', '91925555')
postMark = app.posts.size()
app.logged.clear()
app.state.writeTimes = [app.now()]
lock3.throwOnDelete = true
app.params = [lockId: '9', slot: '25']
app.request = [:]
def firstDel = call('apiDeleteCode')
lock3.throwOnDelete = false
check('delete: first send throws -> 502 send_error, nothing pending, write refunded',
    firstDel.status == 502 && body(firstDel).error == 'send_error' && pendingFor(25) == null && !verifyJobs() && app.state.writeTimes.size() == 1)
check('delete: first send throws -> logged by class name only', app.logged.any { it.toString().contains('IllegalStateException') } && !leaked('91925555', postMark))
putSlot(25, null, null)

// Retry: a failed change held for retry, then an in-flight one
app.params = [lockId: '9']
app.request = [JSON: [slot: 22, code: '91922223', name: 'SBM: Retry throw']]
call('apiSetCode')
while (tick()) {}
check('slot 22 failed and kept for retry', pendingFor(22)?.status == 'failed')
resMark = results().size()
postMark = app.posts.size()
app.logged.clear()
app.state.retryTimes = [app.now()]
lock3.throwOnSet = true
app.params = [lockId: '9', slot: '22']
def firstRetry = call('apiRetryCode')
lock3.throwOnSet = false
check('retry: send throws -> 502 send_error, retry refunded', firstRetry.status == 502 && body(firstRetry).error == 'send_error' && app.state.retryTimes.size() == 1)
check('retry: send throws -> change (and code) dropped, no job, failure not re-reported', pendingFor(22) == null && !verifyJobs() && results().size() == resMark)
check('retry: send throws -> logged by class name only', app.logged.any { it.toString().contains('IllegalStateException') } && !leaked('91922223', postMark))
app.params = [lockId: '9']
app.request = [JSON: [slot: 22, code: '91922224', name: 'SBM: Retry in flight']]
call('apiSetCode')
postMark = app.posts.size()
app.logged.clear()
lock3.throwOnSet = true
app.params = [lockId: '9', slot: '22']
def flightRetry = call('apiRetryCode')
lock3.throwOnSet = false
def flightResult = results()[-1]
check('retry in flight: send throws -> 502, reported failed send_error, dropped',
    flightRetry.status == 502 && flightResult.value == 'failed' && flightResult.d.reason == 'send_error' && flightResult.d.slot == 22 && pendingFor(22) == null && !verifyJobs())
check('retry in flight: code in no log line, response or event', !leaked('91922224', postMark))
app.state.remove('pendingCodeChanges'); app.scheduled.clear()
app.state.writeTimes = []; app.state.retryTimes = []

// Both the check and its cleanup throw: the change is still dropped, nothing rethrown
lock3.dropCommands = 99
app.request = [JSON: [slot: 19, code: '91919192', name: 'SBM: Twice']]
call('apiSetCode')
tick()
lock3.throwOnSet = true
app.throwOnPost = true
app.logged.clear()
boolean rethrown = false
try { tick() } catch (Exception e) { rethrown = true }
lock3.throwOnSet = false
app.throwOnPost = false
check('double failure: not rethrown, change (and code) dropped', !rethrown && pendingFor(19) == null && !verifyJobs())
check('double failure: logs key + class names only', app.logged.any { it.toString().contains('9:19') && it.toString().contains('IllegalArgumentException') } && !app.logged.any { it.toString().contains('91919192') || it.toString().contains('post failed') })

// Done/update drops changes for locks no longer selected
lock3.dropCommands = 99
app.request = [JSON: [slot: 23, code: '91923232', name: 'SBM: Kept']]
call('apiSetCode')
while (tick()) {}
check('slot 23 failed and kept', pendingFor(23)?.status == 'failed')
app.request = [JSON: [slot: 24, code: '91924242', name: 'SBM: Flight']]
call('apiSetCode')
int beforeSweep = results().size()
app.codeLocks = [lock, lock2]
app.initialize()
def swept = results().drop(beforeSweep)
check('sweep: both changes dropped', app.state.pendingCodeChanges == null && !verifyJobs())
check('sweep: only the in-flight one reported (lock_not_found)', swept.size() == 1 && swept[0].d.slot == 24 && swept[0].d.reason == 'lock_not_found')
app.codeLocks = [lock, lock2, lock3]
lock3.dropCommands = 0

// Code comparison: strings, numbers only as the driver reported them
check('sameCode: string match', app.sameCode('01234', '01234'))
check('sameCode: string leading zero differs', !app.sameCode('1234', '01234'))
check('sameCode: numeric report vs leading-zero code', app.sameCode(1234, '01234'))
check('sameCode: numeric report exact', app.sameCode(1234, '1234') && !app.sameCode(12345, '1234'))
app.params = [lockId: '9']
app.request = [JSON: [slot: 18, code: '01818', name: 'SBM: Zero']]
call('apiSetCode')
putSlot(18, 'SBM: Zero', 1818)
tick()
check('numeric lockCodes value confirms a leading-zero code', results()[-1].value == 'confirmed' && results()[-1].d.slot == 18)

// Names confirm ignoring case: some drivers change a name's case
app.state.writeTimes = []
lock3.dropCommands = 99
app.state.remove('pendingCodeChanges')
[['sbm: case', '91917171'], ['SBM: CASE', '91917172']].each { reported, c ->
    putSlot(17, null, null)
    app.request = [JSON: [slot: 17, code: c, name: 'SBM: Case']]
    call('apiSetCode')
    putSlot(17, reported, c)
    int caseRes = results().size()
    tick()
    check("case: '${reported}' confirms 'SBM: Case' on the first check", results().size() == caseRes + 1 && results()[-1].value == 'confirmed' && results()[-1].d.slot == 17 && pendingFor(17) == null)
}
check('case: the result carries the name sent', results()[-1].d.name == 'SBM: Case')
// A name that isn't ours, with the same code, still doesn't confirm
[['SBM: Other', 'slot_changed'], ['gt:orb77-cy', 'booking_code'], ['SBM: Cases', 'slot_changed']].each { other, reason ->
    putSlot(17, null, null)
    app.request = [JSON: [slot: 17, code: '91917173', name: 'SBM: Case']]
    call('apiSetCode')
    putSlot(17, other, '91917173')
    int caseRes = results().size()
    tick()
    check("case: '${other}' is not confirmed", results().size() == caseRes && pendingFor(17)?.status == 'pending')
    tick()
    check("case: '${other}' then fails ${reason}, never confirmed", results().size() == caseRes + 1 && results()[-1].value == 'failed' && results()[-1].d.reason == reason)
}
// A name the booking rule reads as a booking code never confirms by case
putSlot(17, null, null)
app.request = [JSON: [slot: 17, code: '91917175', name: 'SBM: Orbit']]
check('case booking: SBM: Orbit accepted', call('apiSetCode').status == 202)
putSlot(17, 'SBM: ORBIT', '91917175')
int caseBk = results().size()
tick()
check("case booking: 'SBM: ORBIT' does not confirm 'SBM: Orbit'", results().size() == caseBk && pendingFor(17)?.status == 'pending')
tick()
check("case booking: then fails booking_code, never confirmed", results().size() == caseBk + 1 && results()[-1].value == 'failed' && results()[-1].d.reason == 'booking_code')
check('sameName: exact booking-looking name still matches', app.sameName('SBM: ORBIT', [name: 'SBM: ORBIT']) && !app.sameName('SBM: ORBIT', [name: 'SBM: Orbit']))
// A change that only changes the case compares exactly
putSlot(17, 'SBM: case', '91917174')
app.request = [JSON: [slot: 17, code: '91917174', name: 'SBM: Case']]
call('apiSetCode')
int caseOnly = results().size()
tick()
check('case-only rename: the old name does not confirm it', results().size() == caseOnly && pendingFor(17)?.status == 'pending')
putSlot(17, 'SBM: Case', '91917174')
tick()
check('case-only rename: confirmed once the lock shows the new name', results().size() == caseOnly + 1 && results()[-1].value == 'confirmed')
check('sameName: plain compare ignores case', app.sameName('sbm: x', [name: 'SBM: X']) && app.sameName('SBM: X', [name: 'sbm: x', prevName: 'SBM: Y']) && !app.sameName('SBM: Y', [name: 'SBM: X']))
check('sameName: null only matches null', !app.sameName(null, [name: 'SBM: X']) && !app.sameName('SBM: X', [:]) && app.sameName(null, [:]))
putSlot(17, null, null)
app.fakeNow = null

// Disconnect drops pending changes too
app.params = [lockId: '9']
app.request = [JSON: [slot: 10, code: '90901010', name: 'SBA: Bye']]
call('apiSetCode')
app.appButtonHandler('btnDisconnect')
check('disconnect reports and clears', results()[-1].d.reason == 'disconnected' && app.state.pendingCodeChanges == null)

// No code anywhere outside app state
List codes = ['91917175', '91917171', '91917172', '91917173', '91917174', '91919192', '91922222', '91922229', '91919191', '91912121', '91923232', '91924242', '91911111', '91913333', '91914444', '91915555', '91916666', '91917777', '01818', '90903333', '90903334', '90903335', '90904444', '90905555', '90906666', '90907777', '90907778', '90908888', '90909999', '90901010']
String everything = (app.posts.collect { it.params.body } + app.logged.collect { it.toString() } + responses.collect { it.data } + app.scheduled.collect { it.data?.toString() }).join('\n')
check('no code in any event, log, response or scheduled job', !codes.any { everything.contains(it) })
check('result events carry only contract keys', results().every { (it.d.keySet() - ['lockId', 'slot', 'action', 'result', 'attempts', 'reason', 'requestId', 'name']).isEmpty() })

// --- Fingerprints (signalbricks/platform#532) ---
app.state.sbToken = 'ingest-fake'
app.state.ingestUrl = 'https://ingest.test/v1/webhooks/hubitat'
app.lockManagementEnabled = true
app.state.lockMgmtLastEnabled = true
app.approvedAdoptedSlots = null
app.maxManagedSlot = null
app.posts.clear(); app.logged.clear(); app.scheduled.clear()
List fpResponses = []
def fcall = { String handler -> def r = app."${handler}"(); fpResponses << r; r }
byte[] keyBytes = (1..32).collect { (byte) (it * 7) } as byte[]
String KEY = keyBytes.encodeBase64().toString()
byte[] key2Bytes = (1..32).collect { (byte) (255 - it) } as byte[]
String KEY2 = key2Bytes.encodeBase64().toString()
byte[] key3Bytes = (1..32).collect { (byte) (it * 3 + 1) } as byte[]
String KEY3 = key3Bytes.encodeBase64().toString()
// Independent RFC 2104 HMAC-SHA256 (MessageDigest only), first 16 hex chars
def hmac16 = { byte[] k, String msg ->
    def sha = { byte[] b -> java.security.MessageDigest.getInstance('SHA-256').digest(b) }
    byte[] kk = new byte[64]
    System.arraycopy(k.length > 64 ? sha(k) : k, 0, kk, 0, Math.min(k.length > 64 ? 32 : k.length, 64))
    byte[] ipad = kk.collect { (byte) (it ^ 0x36) } as byte[]
    byte[] opad = kk.collect { (byte) (it ^ 0x5c) } as byte[]
    sha((opad as List) + (sha(((ipad as List) + (msg.getBytes('UTF-8') as List)) as byte[]) as List) as byte[]).encodeHex().toString().substring(0, 16)
}
check('fp: RFC 4231 case 2 vector', app.codeFingerprint('Jefe'.getBytes('UTF-8'), 'what do ya want for nothing?') == '5bdcc146bf60754e')
check('fp: matches independent HMAC', app.codeFingerprint(keyBytes, '12340001') == hmac16(keyBytes, '12340001'))

def lockA = new FakeLock(id: '10', displayName: 'FpA', name: 'FpA', label: 'FpA')
lockA.attrs.maxCodes = 250
lockA.attrs.lockCodes = groovy.json.JsonOutput.toJson([
    '1': [name: 'SBA: Owner', code: '12340001'],
    '2': [name: 'Old', code: '55550002'],          // unmarked in admin range: included
    '3': [name: 'SBA: ORB5', code: '55550003'],     // booking-guard name: excluded
    '4': [name: 'SBA: Empty', code: ''],            // empty: excluded
    '12': [name: 'SBM: Cleaner', code: '12340012'],
    '26': [name: 'Above', code: '55550026'],        // above ceiling, not adopted: excluded
    '30': [name: 'ORB123', code: '55550030'],       // booking, adopted+approved: excluded
    '40': [name: 'Legacy', code: '55550040'],       // adopted, not approved: excluded
    '41': [name: 'Legacy 2', code: '12340001'],     // adopted + approved: included
])
def lockB = new FakeLock(id: '11', displayName: 'FpB', name: 'FpB', label: 'FpB')
lockB.attrs.maxCodes = 250
lockB.attrs.lockCodes = groovy.json.JsonOutput.toJson([
    '1': [name: 'Owner renamed', code: '12340001'],
    '12': [name: 'SBM: Cleaner', code: '99990012'],
    '13': [name: 'SBM: Numeric', code: 12340012],
])
def lockC = new FakeLock(id: '12', displayName: 'FpC', name: 'FpC', label: 'FpC')
lockC.attrs.lockCodes = groovy.json.JsonOutput.toJson(['1': [name: 'SBA: Owner', code: '12340001']])
app.codeLocks = [lockA, lockB, lockC]
List fpCodes = ['12340001', '55550002', '55550003', '12340012', '55550026', '55550030', '55550040', '99990012']
Map fpCfg = [admin: [from: 1, to: 10], managed: [from: 11, to: 25], locks: ['10': [adopted: [30, 40, 41]], '11': [:]]]
app.state.remove('fingerprintKey'); app.state.fingerprintTimes = []

app.params = [lockId: '10']
app.request = [JSON: fpCfg]
check('fp: config without key accepted', fcall('apiSetLockConfig').status == 200)
def missing = fcall('apiListFingerprints')
check('fp: no key -> 409 fingerprint_key_missing', missing.status == 409 && body(missing).error == 'fingerprint_key_missing')
check('fp: GET lockConfig says no key', body(fcall('apiGetLockConfig')).fingerprintKeySet == false)
[['bad', 'not base64'], [(new byte[16]).encodeBase64().toString(), '16 bytes'], [(new byte[33]).encodeBase64().toString(), '33 bytes'],
 [KEY.replace('=', ''), 'unpadded'], [' ' + KEY, 'leading space'], [KEY + '\n', 'trailing newline'], [KEY.substring(0, 42) + '_=', 'base64url char'], [12345, 'number']].each { k, why ->
    app.request = [JSON: fpCfg + [fingerprintKey: k]]
    def r = fcall('apiSetLockConfig')
    check("fp: invalid key (${why}) -> 400, nothing stored", r.status == 400 && body(r).error == 'invalid_config' && app.state.fingerprintKey == null && !r.data.contains(k.toString()))
}
app.request = [JSON: fpCfg + [fingerprintKey: KEY, locks: ['99': [:]]]]
check('fp: invalid config with valid key -> 400, key not stored', fcall('apiSetLockConfig').status == 400 && app.state.fingerprintKey == null)
app.request = [JSON: fpCfg + [fingerprintKey: KEY]]
def setKey = fcall('apiSetLockConfig')
check('fp: key accepted, stored, not echoed', setKey.status == 200 && app.state.fingerprintKey == KEY && !setKey.data.contains(KEY) && body(setKey).fingerprintKeySet == true && !body(setKey).config.containsKey('fingerprintKey'))
def getCfg = fcall('apiGetLockConfig')
check('fp: GET lockConfig never returns the key', !getCfg.data.contains(KEY) && !getCfg.data.contains('"fingerprintKey"') && body(getCfg).fingerprintKeySet == true)
app.request = [JSON: fpCfg]
fcall('apiSetLockConfig')
check('fp: POST without key keeps it', app.state.fingerprintKey == KEY)
app.request = [JSON: fpCfg + [fingerprintKey: null]]
fcall('apiSetLockConfig')
check('fp: POST with null key keeps it', app.state.fingerprintKey == KEY)
app.approvedAdoptedSlots = ['10:30', '10:41']

def fpA = fcall('apiListFingerprints')
def slotsA = body(fpA).slots
check('fp: 200 {lockId, slots}', fpA.status == 200 && body(fpA).lockId == '10' && body(fpA).keySet() == ['lockId', 'slots'] as Set)
check('fp: allowed occupied slots only (no booking, empty, unapproved, above ceiling)', slotsA*.slot == [1, 2, 12, 41])
check('fp: each entry is {slot, fp} with 16 lower-case hex', slotsA.every { it.keySet() == ['slot', 'fp'] as Set && it.fp ==~ /[0-9a-f]{16}/ })
check('fp: value is HMAC-SHA256(key, code) truncated', slotsA.find { it.slot == 1 }.fp == hmac16(keyBytes, '12340001'))
check('fp: same code, same lock -> same fp', slotsA.find { it.slot == 1 }.fp == slotsA.find { it.slot == 41 }.fp)
check('fp: different codes -> different fp', slotsA*.fp.unique().size() == 3)
app.params = [lockId: '11']
def slotsB = body(fcall('apiListFingerprints')).slots
check('fp: same code across locks -> same fp (name ignored)', slotsB.find { it.slot == 1 }.fp == slotsA.find { it.slot == 1 }.fp)
check('fp: different code in same slot on another lock -> different fp', slotsB.find { it.slot == 12 }.fp != slotsA.find { it.slot == 12 }.fp)
check('fp: numeric lockCodes value fingerprints as its digits', slotsB.find { it.slot == 13 }.fp == slotsA.find { it.slot == 12 }.fp)
app.params = [lockId: '12']
def fpC = fcall('apiListFingerprints')
check('fp: un-listed lock -> no slots', fpC.status == 200 && body(fpC).slots == [])
app.params = [lockId: '999']
check('fp: unknown lock -> 404', fcall('apiListFingerprints').status == 404)
app.params = [lockId: '10']
app.approvedAdoptedSlots = null
check('fp: approval withdrawn -> adopted slot above ceiling dropped', body(fcall('apiListFingerprints')).slots*.slot == [1, 2, 12])
app.approvedAdoptedSlots = ['10:30', '10:41']
String savedCodes = lockA.attrs.lockCodes
lockA.attrs.lockCodes = 'ENCRYPTEDBLOB'
def unread = fcall('apiListFingerprints')
check('fp: unreadable lockCodes -> 409 lock_codes_unreadable', unread.status == 409 && body(unread).error == 'lock_codes_unreadable')
lockA.attrs.lockCodes = savedCodes

// A different key while one is held waits for the operator's approval (#19)
app.state.fingerprintTimes = []
check('fpkey: replies say no key change is pending', body(setKey).fingerprintKeyPending == false && body(getCfg).fingerprintKeyPending == false)
app.request = [JSON: fpCfg + [fingerprintKey: KEY2]]
def swap = fcall('apiSetLockConfig')
check('fpkey: different key not taken; POST reply says not set and pending', swap.status == 200 && app.state.fingerprintKey == KEY &&
    body(swap).fingerprintKeySet == false && body(swap).fingerprintKeyPending == true && !swap.data.contains(KEY2))
check('fpkey: the rules in that POST still apply', app.state.lockConfig.locks.keySet() == ['10', '11'] as Set)
check('fpkey: GET says a key is held and a change is pending', body(fcall('apiGetLockConfig')).fingerprintKeySet == true && body(fcall('apiGetLockConfig')).fingerprintKeyPending == true)
check('fpkey: fingerprints stay on the held key', body(fcall('apiListFingerprints')).slots.find { it.slot == 1 }.fp == hmac16(keyBytes, '12340001'))
check('fpkey: one warning in the log', app.logged.count { it.toString().contains('new fingerprint key') && it.toString().contains('approved in the app') } == 1)
check('fpkey: pending key counts as lock state', app.holdsLockState())
String req1 = app.state.fingerprintKeyPending.id
String sha8 = java.security.MessageDigest.getInstance('SHA-256').digest(key2Bytes).encodeHex().toString().take(8)
check('fpkey: key check is the first 8 hex of SHA-256 of the key bytes', app.state.fingerprintKeyPending.check == sha8 && app.fingerprintKeyCheck(KEY2) == sha8)
check('fpkey: key check not in the reply or the log', !swap.data.contains(sha8) && !app.logged.any { it.toString().contains(sha8) })
check('fpkey: request id is 8 hex characters', req1 ==~ /[0-9a-f]{8}/)
fcall('apiSetLockConfig')
check('fpkey: same new key again keeps the request and does not warn again', app.state.fingerprintKeyPending.id == req1 && app.state.fingerprintKey == KEY &&
    app.logged.count { it.toString().contains('approved in the app') } == 1)
// Another key replaces the request; approving the request shown earlier does nothing
app.request = [JSON: fpCfg + [fingerprintKey: KEY3]]
fcall('apiSetLockConfig')
String req2 = app.state.fingerprintKeyPending.id
check('fpkey: a third key replaces the pending request', req2 != req1 && app.state.fingerprintKeyPending.key == KEY3 && app.state.fingerprintKey == KEY)
app.appButtonHandler("btnApproveFpKey_${req1}".toString())
check('fpkey: approving an older request does nothing', app.state.fingerprintKey == KEY && app.state.fingerprintKeyPending.id == req2)
app.appButtonHandler('btnApproveFpKey_')
check('fpkey: approval without the request id does nothing', app.state.fingerprintKey == KEY && app.state.fingerprintKeyPending != null)
app.appButtonHandler('btnRejectFpKey')
check('fpkey: reject drops the request and keeps the key', app.state.fingerprintKey == KEY && app.state.fingerprintKeyPending == null)
// The warning comes once per key per day, even when keys alternate
int warnsBefore = app.logged.count { it.toString().contains('approved in the app') }
[KEY2, KEY3, KEY2].each { k -> app.request = [JSON: fpCfg + [fingerprintKey: k]]; fcall('apiSetLockConfig') }
check('fpkey: alternating keys warned at most once each per day', app.logged.count { it.toString().contains('approved in the app') } == warnsBefore)
Long savedNow = app.fakeNow
app.fakeNow = app.now() + 86_400_001L
app.request = [JSON: fpCfg + [fingerprintKey: KEY3]]
fcall('apiSetLockConfig')
check('fpkey: warned again after a day', app.logged.count { it.toString().contains('approved in the app') } == warnsBefore + 1)
// The per-key warning record keeps only the newest 20 keys
List floodKeys = (1..25).collect { i -> ((1..32).collect { (byte) (i * 5 + it) } as byte[]).encodeBase64().toString() }
floodKeys.eachWithIndex { k, i -> app.fakeNow += 1000; app.request = [JSON: fpCfg + [fingerprintKey: k]]; fcall('apiSetLockConfig') }
Map warnedNow = app.state.fingerprintKeyWarned
check('fpkey: warning record capped at the newest 20 keys', warnedNow.size() == 20 &&
    floodKeys.takeRight(20).every { warnedNow.containsKey(app.fingerprintKeyCheck(it)) } && !floodKeys.take(5).any { warnedNow.containsKey(app.fingerprintKeyCheck(it)) })
check('fpkey: warning record holds no key', !floodKeys.any { k -> app.state.fingerprintKeyWarned.toString().contains(k) })
app.fakeNow = savedNow
app.appButtonHandler('btnRejectFpKey')
// The held key sent again clears a pending request
app.request = [JSON: fpCfg + [fingerprintKey: KEY2]]
fcall('apiSetLockConfig')
app.request = [JSON: fpCfg + [fingerprintKey: KEY]]
def same = fcall('apiSetLockConfig')
check('fpkey: held key sent again -> taken, request dropped', body(same).fingerprintKeySet == true && body(same).fingerprintKeyPending == false && app.state.fingerprintKeyPending == null)
app.request = [JSON: fpCfg]
fcall('apiSetLockConfig')
check('fpkey: POST without a key leaves it as is', body(fpResponses[-1]).fingerprintKeySet == true && app.state.fingerprintKey == KEY)

// Approving it makes the new key the one in use, and changes every fingerprint
app.request = [JSON: fpCfg + [fingerprintKey: KEY2]]
fcall('apiSetLockConfig')
app.appButtonHandler("btnApproveFpKey_${app.state.fingerprintKeyPending.id}".toString())
check('fpkey: approved -> key replaced, request gone', app.state.fingerprintKey == KEY2 && app.state.fingerprintKeyPending == null)
def slotsA2 = body(fcall('apiListFingerprints')).slots
check('fp: new key replaces old', app.state.fingerprintKey == KEY2 && slotsA2.find { it.slot == 1 }.fp == hmac16(key2Bytes, '12340001') && slotsA2.find { it.slot == 1 }.fp != slotsA.find { it.slot == 1 }.fp)
def again = fcall('apiSetLockConfig')
check('fpkey: the approved key sent again -> taken', body(again).fingerprintKeySet == true && body(again).fingerprintKeyPending == false)

// Rate limit: own bucket of 10/min
app.state.fingerprintTimes = []
app.state.revealTimes = []
(1..10).each { fcall('apiListFingerprints') }
def limited = fcall('apiListFingerprints')
check('fp: 11th call in a minute -> 429', limited.status == 429 && body(limited).error == 'rate_limited')
app.params = [lockId: '10', slot: '1']
check('fp: reveal has its own bucket', app.apiRevealCode().status == 200)
app.state.fingerprintTimes = []

// Survey-only locks: listed for reading (slots, fingerprints), never written
def lockD = new FakeLock(id: '13', displayName: 'FpD', name: 'FpD', label: 'FpD')
lockD.attrs.maxCodes = 250
lockD.attrs.lockCodes = groovy.json.JsonOutput.toJson([
    '0': [name: 'Zero', code: '55550000'],
    '1': [name: 'Old', code: '12340001'],
    '2': [name: 'Someone', code: '55550002'],
    '5': [name: 'ORB9-Guest', code: '55550005'],
    '6': [name: 'Empty', code: ''],
    '7': [name: 'GT:ORB7-x', code: '55550007'],
    '8': [name: 'G:ORB1-x', code: '55550008'],
    '9': [name: 'Name -ORB123', code: '55550009'],
    '10': [name: 'Corbin', code: '55550010'],
    '12': [name: 'SBM: Cleaner', code: '12340012'],
    '30': [name: 'Above', code: '55550030'],
])
app.codeLocks = [lockA, lockB, lockC, lockD]
fpCodes += ['55550000', '55550005', '55550007', '55550008', '55550009', '55550010', '91930003', '91930004']
app.state.fingerprintTimes = []; app.state.writeTimes = []; app.state.revealTimes = []; app.state.retryTimes = []
[[surveyOnly: true, adopted: [1]], [surveyOnly: true, admin: [from: 1, to: 10]], [surveyOnly: 'yes'], [surveyOnly: 1]].each { e ->
    app.request = [JSON: fpCfg + [locks: fpCfg.locks + ['13': e]]]
    check("survey: invalid entry ${e} -> 400", fcall('apiSetLockConfig').status == 400 && app.state.lockConfig.locks['13'] == null)
}
// A normal lock with a change in flight, then switched to survey-only
app.request = [JSON: fpCfg + [locks: fpCfg.locks + ['13': [:]]]]
fcall('apiSetLockConfig')
app.params = [lockId: '13']
app.request = [JSON: [slot: 3, code: '91930003', name: 'SBA: Pending']]
check('survey: normal lock accepts a set', fcall('apiSetCode').status == 202 && app.state.pendingCodeChanges['13:3'])
int dSets = lockD.calls.size()
Map surveyCfg = fpCfg + [locks: fpCfg.locks + ['13': [surveyOnly: true]]]
app.request = [JSON: surveyCfg]
def sv = fcall('apiSetLockConfig')
check('survey: entry accepted and stored as {surveyOnly: true}', sv.status == 200 && body(sv).config.locks['13'] == [surveyOnly: true])
check('survey: switching drops the in-flight change, reported failed', app.state.pendingCodeChanges?.get('13:3') == null && results().any { it.d.lockId == '13' && it.d.slot == 3 && it.d.reason == 'slot_not_allowed' })
app.verifyCodeChanges()
check('survey: verify sends nothing to it', lockD.calls.size() == dSets)
def svSlots = fcall('apiListSlots')
check('survey: /slots readable, surveyOnly flag, nothing allowed', svSlots.status == 200 && body(svSlots).surveyOnly == true && body(svSlots).slots.every { it.allowedAs == null } && !svSlots.data.contains('12340001'))
app.params = [lockId: '10']
check('survey: other locks report surveyOnly false', body(fcall('apiListSlots')).surveyOnly == false)
app.params = [lockId: '13']
def svFp = fcall('apiListFingerprints')
check('survey: fingerprints for occupied in-ceiling slots, no booking/empty/above', svFp.status == 200 && body(svFp).slots*.slot == [1, 2, 10, 12])
check('survey: GT:ORB / G:ORB / -ORB<digit> names excluded, Corbin included', !(body(svFp).slots*.slot).any { it in [5, 7, 8, 9] } && 10 in body(svFp).slots*.slot)
check('survey: info log names lock and count, no fp or code', app.logged.any { it.toString() == 'SignalBricks Telemetry: fingerprints listed for FpD (4 slots)' } && !app.logged.any { it.toString().contains(body(svFp).slots[0].fp) || it.toString().contains('12340001') })
check('survey: fp comparable with onboarded locks', body(svFp).slots.find { it.slot == 1 }.fp == hmac16(key2Bytes, '12340001'))
app.request = [JSON: [slot: 2, code: '91930004', name: 'SBA: Take']]
def svSet = fcall('apiSetCode')
check('survey: set on occupied slot -> 403 slot_not_allowed', svSet.status == 403 && body(svSet).error == 'slot_not_allowed')
app.request = [JSON: [slot: 3, code: '91930004', name: 'SBA: New']]
check('survey: set on empty slot -> 403', fcall('apiSetCode').status == 403)
app.request = [JSON: [slot: 12, code: '91930004', name: 'SBM: Cleaner']]
check('survey: set over SBM: code -> 403', fcall('apiSetCode').status == 403)
app.params = [lockId: '13', slot: '12']
app.request = [:]
check('survey: delete -> 403', body(fcall('apiDeleteCode')).error == 'slot_not_allowed')
def svRev = app.apiRevealCode()
check('survey: reveal -> 403, no code', svRev.status == 403 && !svRev.data.contains('12340012'))
// A held failed change (e.g. from before the switch) can't be retried
app.state.pendingCodeChanges = ['13:12': [lockId: '13', slot: 12, action: 'set', name: 'SBM: Cleaner', prevName: 'SBM: Cleaner', code: '91930004', requestId: R1, attempts: 3, createdAt: app.now(), status: 'failed', seq: 1]]
def svRetry = fcall('apiRetryCode')
check('survey: retry -> 403 and dropped, nothing sent', svRetry.status == 403 && app.state.pendingCodeChanges == null && lockD.calls.size() == dSets)
// Onboarding replaces the entry with a normal one: writes allowed again
app.request = [JSON: fpCfg + [locks: fpCfg.locks + ['13': [:]]]]
fcall('apiSetLockConfig')
app.params = [lockId: '13']
check('survey: switched to normal -> slots allowed', body(fcall('apiListSlots')).slots.find { it.slot == 12 }.allowedAs == 'managed' && body(fcall('apiListSlots')).surveyOnly == false)
app.request = [JSON: [slot: 3, code: '91930003', name: 'SBA: Onboarded']]
check('survey: switched to normal -> set ok', fcall('apiSetCode').status == 202)
check('survey: normal lock fingerprints follow the ranges', body(fcall('apiListFingerprints')).slots*.slot == [1, 2, 10, 12])
app.state.remove('pendingCodeChanges'); app.scheduled.clear()
app.codeLocks = [lockA, lockB, lockC]
app.request = [JSON: fpCfg]
fcall('apiSetLockConfig')
app.state.fingerprintTimes = []

// --- Batch fingerprints (#17): GET /fingerprints[?ids=] ---
// Same rules as the per-lock endpoint: compare against it lock by lock,
// including a survey-only lock and an un-listed one.
app.codeLocks = [lockA, lockB, lockC, lockD]
app.request = [JSON: fpCfg + [locks: fpCfg.locks + ['13': [surveyOnly: true]]]]
fcall('apiSetLockConfig')
app.state.fingerprintTimes = []; app.state.fingerprintBatchTimes = []
def batch = { Map p = [:] -> app.params = p; app.state.fingerprintBatchTimes = []; fcall('apiListFingerprintsBatch') }
def perLock = { String id -> app.params = [lockId: id]; app.state.fingerprintTimes = []; body(fcall('apiListFingerprints')).slots }
def all = batch()
List allLocks = body(all).locks
check('batch: 200 {locks} in selection order', all.status == 200 && body(all).keySet() == ['locks'] as Set && allLocks*.id == ['10', '11', '12', '13'])
check('batch: each entry is {id, slots}', allLocks.every { it.keySet() == ['id', 'slots'] as Set })
check('batch: rules parity with per-lock endpoint (ranges, adopted+approved, un-listed, survey-only)',
    ['10', '11', '12', '13'].every { id -> allLocks.find { it.id == id }.slots == perLock(id) })
check('batch: expected slots per lock', allLocks*.slots.collect { it*.slot } == [[1, 2, 12, 41], [1, 12, 13], [], [1, 2, 10, 12]])
check('batch: same code across locks -> same fp', allLocks[0].slots.find { it.slot == 1 }.fp == allLocks[3].slots.find { it.slot == 1 }.fp && allLocks[0].slots[0].fp == hmac16(key2Bytes, '12340001'))
app.approvedAdoptedSlots = null
check('batch: approval withdrawn -> adopted slot above ceiling dropped', body(batch()).locks[0].slots*.slot == [1, 2, 12])
app.approvedAdoptedSlots = ['10:30', '10:41']
check('batch: info log names counts only', app.logged.any { it.toString() == 'SignalBricks Telemetry: fingerprints listed for 4 locks (10 slots)' })

// ids filter
check('batch: ids filter keeps the requested order', body(batch(ids: '11,10')).locks*.id == ['11', '10'])
check('batch: ids with spaces and duplicates', body(batch(ids: ' 13 , 13,10')).locks*.id == ['13', '10'])
check('batch: ids as a list', body(batch(ids: ['12', '11'])).locks*.id == ['12', '11'])
def unknown = batch(ids: '10,999')
check('batch: unselected id -> per-lock lock_not_found, call still 200', unknown.status == 200 && body(unknown).locks == [[id: '10', slots: allLocks[0].slots], [id: '999', error: 'lock_not_found']])
['', 'abc', '10,,11', '10;11', '-1', '1234567890123', (1..101).join(',')].each { ids ->
    def r = batch(ids: ids)
    check("batch: invalid ids '${ids.size() > 20 ? ids.take(20) + '...' : ids}' -> 400 invalid_ids", r.status == 400 && body(r).error == 'invalid_ids')
}
check('batch: 100 ids accepted', batch(ids: (1..100).join(',')).status == 200)

// A lock whose codes can't be read fails on its own, not the whole call
String savedB = lockB.attrs.lockCodes
lockB.attrs.lockCodes = 'ENCRYPTEDBLOB'
def partial = batch()
List partialLocks = body(partial).locks
check('batch: unreadable lock -> its entry has lock_codes_unreadable, call 200', partial.status == 200 &&
    partialLocks.find { it.id == '11' } == [id: '11', error: 'lock_codes_unreadable', message: 'lockCodes could not be read or decrypted'])
check('batch: other locks still listed', partialLocks*.id == ['10', '11', '12', '13'] && partialLocks.find { it.id == '10' }.slots == allLocks[0].slots && partialLocks.find { it.id == '13' }.slots == allLocks[3].slots)
app.params = [lockId: '11']; app.state.fingerprintTimes = []
check('batch: per-lock endpoint still 409 for that lock', fcall('apiListFingerprints').status == 409)
lockB.attrs.lockCodes = savedB

// Rate limit: own bucket of 4/min; one batch = one read; per-lock bucket separate
app.params = [:]
app.state.fingerprintBatchTimes = []; app.state.fingerprintTimes = []
List okBatch = (1..4).collect { fcall('apiListFingerprintsBatch').status }
def limitedBatch = fcall('apiListFingerprintsBatch')
check('batch: 4 calls a minute ok, 5th -> 429 rate_limited', okBatch == [200] * 4 && limitedBatch.status == 429 && body(limitedBatch).error == 'rate_limited')
check('batch: calls leave the per-lock bucket alone', (app.state.fingerprintTimes ?: []).isEmpty())
app.params = [lockId: '10']
check('batch: per-lock endpoint still works while batch is limited', fcall('apiListFingerprints').status == 200)
app.state.fingerprintBatchTimes = []
app.state.fingerprintTimes = (1..10).collect { app.now() }
app.params = [:]
check('batch: per-lock limit reached -> batch still works', fcall('apiListFingerprintsBatch').status == 200 && fcall('apiListFingerprints').status == 429)
app.state.fingerprintTimes = []

// Edge cases
app.codeLocks = []
check('batch: no selected locks -> {locks: []}', body(batch()).locks == [])
app.codeLocks = [lockA, lockB, lockC]
app.request = [JSON: fpCfg]
fcall('apiSetLockConfig')
String heldKey = app.state.fingerprintKey
app.state.remove('fingerprintKey')
def noKey = batch()
check('batch: no key -> 409 fingerprint_key_missing', noKey.status == 409 && body(noKey).error == 'fingerprint_key_missing')
app.state.fingerprintKey = heldKey
check('batch: no code or key in any batch response', !fpResponses.findAll { it.data }.any { r -> fpCodes.any { r.data.contains(it) } || r.data.contains(KEY2) })
app.state.fingerprintBatchTimes = []

// Off -> 404
app.lockManagementEnabled = false
app.params = [lockId: '10']
check('fp: lock management off -> 404', fcall('apiListFingerprints').status == 404)
app.params = [:]
check('batch: lock management off -> 404', fcall('apiListFingerprintsBatch').status == 404)
app.state.fingerprintBatchTimes = [app.now()]
app.params = [lockId: '10']

// Disable clears the key; re-enabling needs a new one
app.state.lockMgmtLastEnabled = true
app.syncFeatures(false)
check('fp: key cleared on disable', app.state.fingerprintKey == null && app.state.fingerprintTimes == null && app.state.fingerprintBatchTimes == null)
check('fpkey: pending request cleared on disable', app.state.fingerprintKeyPending == null)
app.lockManagementEnabled = true
app.syncFeatures(true)
app.request = [JSON: fpCfg]
fcall('apiSetLockConfig')
check('fp: after re-enable -> 409 fingerprint_key_missing', body(fcall('apiListFingerprints')).error == 'fingerprint_key_missing')
app.params = [:]
check('batch: after re-enable -> 409 fingerprint_key_missing', body(fcall('apiListFingerprintsBatch')).error == 'fingerprint_key_missing')
app.params = [lockId: '10']

// Disconnect clears the key
app.request = [JSON: fpCfg + [fingerprintKey: KEY]]
fcall('apiSetLockConfig')
check('fp: key set again', app.state.fingerprintKey == KEY)
app.request = [JSON: fpCfg + [fingerprintKey: KEY3]]
fcall('apiSetLockConfig')
check('fpkey: first key after re-enable is taken, a different one waits', app.state.fingerprintKey == KEY && app.state.fingerprintKeyPending?.key == KEY3)
app.appButtonHandler('btnDisconnect')
check('fp: key cleared on disconnect', app.state.fingerprintKey == null)
check('fpkey: pending request cleared on disconnect', app.state.fingerprintKeyPending == null)

// Neither key nor codes anywhere outside app state
List keyForms = [KEY, KEY2, KEY3, keyBytes.encodeHex().toString(), key2Bytes.encodeHex().toString(), key3Bytes.encodeHex().toString()]
String fpEverything = (app.posts.collect { it.params.body } + app.logged.collect { it.toString() } + fpResponses.collect { it.data } + app.scheduled.collect { it.data?.toString() }).join('\n')
check('fp: key never in responses, logs or posts', !keyForms.any { fpEverything.contains(it) })
check('fp: no code in any fingerprint-section response or log', !fpCodes.any { fpEverything.contains(it) })

// --- Re-register after an update that didn't run updated() (#539) ---
String VERSION = '1.10.0'
def evt = [id: 1, deviceId: 7, name: 'contact', displayName: 'Door', value: 'open', isStateChange: true, type: 'physical']
def event = { app.eventHandler(evt) }
app.posts.clear(); app.logged.clear(); app.scheduled.clear()
app.state.sbToken = 'ingest-fake'
app.state.ingestUrl = 'https://ingest.test/v1/webhooks/hubitat'
app.lockManagementEnabled = true
app.state.lockMgmtLastEnabled = true
app.state.remove('pendingCodeChanges')
app.state.registeredVersion = '1.3.0'
app.state.remove('reregisterAttemptAt')
app.fakeNow = 1_800_000_000_000L
event()
def evBody = new JsonSlurper().parseText(app.posts.find { it.cb == 'postCallback' }.params.body)
check('version: event carries the app and firmware versions', evBody.version == VERSION && evBody.hubFirmwareVersion == '2.4.1.177')
check('version: changed version re-registers on the next event', registers().size() == 1 && regBody().version == VERSION && regBody().lockManagement == true)
check('version: registration carries the hub firmware version', regBody().hubFirmwareVersion == '2.4.1.177')
check('version: app name shown with the version', app.appNameAndVersion() == "SignalBricks Telemetry ${VERSION}")
check('version: re-register log names the app and version', app.logged.any { it.toString() == "SignalBricks Telemetry: re-registering after update to SignalBricks Telemetry ${VERSION}" })
check('version: registration sends the bare version', regBody().version == VERSION && !regBody().containsKey('appName'))
event()
check('version: rate-limited, no second register before the callback', registers().size() == 1)
app.registerCallback(new FakeResp(status: 500, body: 'not json'), [enabled: true])
check('version: failed register leaves the version unregistered', app.state.registeredVersion == '1.3.0')
app.fakeNow += 29L * 60 * 1000
event()
check('version: no retry inside 30 minutes', registers().size() == 1)
app.fakeNow += 2L * 60 * 1000
app.verifyCodeChanges()
check('version: scheduled check retries after 30 minutes', registers().size() == 2)
app.registerCallback(new FakeResp(status: 200, body: '{"lock_management":true,"connected":true}'), [enabled: true])
check('version: success records the registered version', app.state.registeredVersion == VERSION)
check('version: registered log names the app and version', app.logged.any { it.toString() == "SignalBricks Telemetry: registered SignalBricks Telemetry ${VERSION} with SignalBricks (on)" })
app.fakeNow += 60L * 60 * 1000
event()
check('version: same version never re-registers', registers().size() == 2)

// Reconnect-required answer: recorded, so it isn't retried every 30 minutes
app.state.registeredVersion = '1.3.0'
app.fakeNow += 60L * 60 * 1000
event()
app.registerCallback(new FakeResp(status: 403, body: '{"error":"Forbidden","code":"TOKEN_NOT_BOUND_TO_APP"}'), [enabled: true])
app.fakeNow += 60L * 60 * 1000
event()
check('version: reconnect-required answer not retried', registers().size() == 3 && app.state.registeredVersion == VERSION)
app.state.remove('lockMgmtReconnectRequired')

// Off and never registered (telemetry only): never registers
app.posts.clear()
app.lockManagementEnabled = false
app.state.lockMgmtLastEnabled = false
app.state.lockMgmtRegistered = false
app.state.remove('lockMgmtRegisteredAt')
app.state.registeredVersion = '1.2.1'
app.fakeNow += 60L * 60 * 1000
event()
check('version: lock management off and unregistered: no register', registers().isEmpty())
// Off but registered: the disable goes out, as on Done
app.state.lockMgmtRegistered = true
event()
check('version: off but registered: disable sent', registers().size() == 1 && regBody().lockManagement == false && regBody().appAccessToken == null)

// Not connected: nothing
app.posts.clear()
app.lockManagementEnabled = true
app.state.remove('reregisterAttemptAt')
app.state.remove('sbToken')
app.verifyCodeChanges()
check('version: not connected: no register', registers().isEmpty())
app.state.sbToken = 'ingest-fake'

// A post that throws is logged by class name only (the body has the access token)
app.throwOnPost = true
app.logged.clear()
app.reregisterIfVersionChanged()
app.throwOnPost = false
check('version: failed post logged without the token', app.logged.any { it.toString().contains('IllegalArgumentException') } && !app.logged.any { it.toString().contains(app.state.accessToken) })

// No firmware reported: the field is null, registration still goes out
app.location = null
app.posts.clear()
app.registerWithPlatform()
check('version: no location -> hubFirmwareVersion null', registers().size() == 1 && regBody().hubFirmwareVersion == null)

app.appButtonHandler('btnDisconnect')
check('version: disconnect clears the registered version', app.state.registeredVersion == null && app.state.reregisterAttemptAt == null)
check('version: no tokens logged', !app.logged.any { it.toString().contains('ingest-fake') || it.toString().contains('tok-') })

// --- Daily check-in (#13) ---
def checkInJobs = { app.scheduled.findAll { it.handler == 'dailyCheckIn' } }
def cronSecond = { String cron -> def f = cron.split(' '); (f[2] as int) * 3600 + (f[1] as int) * 60 + (f[0] as int) }
app.location = [name: 'Test', hub: [firmwareVersionString: '2.4.1.177']]
app.scheduled.clear(); app.posts.clear(); app.logged.clear()
check('check-in: disconnected, nothing scheduled', checkInJobs().isEmpty() && app.state.checkInSecond == null)
app.initialize()
check('check-in: initialize while disconnected schedules nothing', checkInJobs().isEmpty())

app.state.sbToken = 'ingest-fake'
app.state.ingestUrl = 'https://ingest.test/v1/webhooks/hubitat'
app.lockManagementEnabled = true
app.state.lockMgmtLastEnabled = true
app.state.lockMgmtRegistered = true
app.initialize()
def job = checkInJobs()
check('check-in: initialize schedules one daily job', job.size() == 1 && job[0].cron ==~ /\d{1,2} \d{1,2} \d{1,2} \* \* \?/)
int sec = cronSecond(job[0].cron)
check('check-in: cron matches the stored time', sec == (app.state.checkInSecond as int))
check('check-in: time shown on the app page', app.checkInTime() == String.format('%02d:%02d', sec.intdiv(3600), (sec.intdiv(60)) % 60))
app.initialize()
app.updated()
check('check-in: Done keeps the same time and a single job', checkInJobs().size() == 1 && checkInJobs()[0].cron == job[0].cron)

// Random per hub, never 02:00-03:59
Set seen = []
boolean outsideWindow = true
500.times {
    app.state.remove('checkInSecond')
    app.scheduleDailyCheckIn()
    int t = cronSecond(checkInJobs()[0].cron)
    seen << t
    if (t >= 2 * 3600 && t < 4 * 3600) outsideWindow = false
    if (t < 0 || t >= 86400) outsideWindow = false
}
check('check-in: times are spread out', seen.size() > 400)
check('check-in: never between 02:00 and 03:59', outsideWindow)
check('check-in: still a single job', checkInJobs().size() == 1)

// The job runs the version check, with its guards and backoff
app.posts.clear()
app.state.registeredVersion = VERSION
app.state.remove('reregisterAttemptAt')
app.dailyCheckIn()
check('check-in: same version does not register (only the daily hub report goes out, #692)', registers().isEmpty() && app.posts.size() == 1 && app.posts[0].cb == 'reportCallback')
app.state.registeredVersion = '1.3.1'
app.fakeNow += 24L * 3600 * 1000
app.dailyCheckIn()
check('check-in: changed version re-registers', registers().size() == 1 && regBody().version == VERSION)
app.dailyCheckIn()
check('check-in: backoff respected', registers().size() == 1)
app.registerCallback(new FakeResp(status: 200, body: '{"lock_management":true,"connected":true}'), [enabled: true])
app.fakeNow += 24L * 3600 * 1000
app.dailyCheckIn()
check('check-in: registered version, nothing on the next day', registers().size() == 1)
app.lockManagementEnabled = false
app.state.lockMgmtLastEnabled = false
app.state.lockMgmtRegistered = false
app.state.registeredVersion = '1.3.1'
app.posts.clear()
app.dailyCheckIn()
check('check-in: telemetry-only hub never registers', registers().isEmpty())
app.lockManagementEnabled = true
app.state.lockMgmtLastEnabled = true
app.state.lockMgmtRegistered = true

// Hub updated by HPM from 1.3.1 (initialize never ran): the next event schedules it
app.scheduled.clear()
app.state.remove('checkInSecond')
app.posts.clear()
app.eventHandler(evt)
check('check-in: first event after an HPM update schedules the job', checkInJobs().size() == 1 && app.state.checkInSecond != null)
def cronBefore = checkInJobs()[0].cron
app.eventHandler(evt)
check('check-in: later events leave it alone', checkInJobs().size() == 1 && checkInJobs()[0].cron == cronBefore)

// Disconnect removes the job; reconnect schedules a new one
app.appButtonHandler('btnDisconnect')
check('check-in: disconnect unschedules', checkInJobs().isEmpty() && app.state.checkInSecond == null)
app.posts.clear()
app.state.registeredVersion = '1.3.1'
app.dailyCheckIn()
app.eventHandler(evt)
check('check-in: disconnected job run or event sends nothing', app.posts.isEmpty())
check('check-in: nothing rescheduled while disconnected', checkInJobs().isEmpty())
check('check-in: no tokens logged', !app.logged.any { it.toString().contains('ingest-fake') || it.toString().contains('tok-') })

// --- Local endpoint in the registration (#91) ---
// In a closure: the script's run() method is at the JVM size limit
def localEndpointTests = { ->
String LOCAL = 'http://192.168.1.10/apps/api/42'
app.state.sbToken = 'ingest-fake'
app.state.ingestUrl = 'https://ingest.test/v1/webhooks/hubitat'
app.lockManagementEnabled = true
app.state.lockMgmtLastEnabled = true
app.state.lockMgmtRegistered = true
app.posts.clear(); app.logged.clear()
app.registerWithPlatform()
check('local: none from the hub, field left out', !regBody().containsKey('localEndpointBase') && registers()[-1].data.local == null)
[new RuntimeException('no local url'), '', 'https://192.168.1.10/apps/api/42', 'http://' + ('x' * 300)].each { bad ->
    app.localUrl = bad
    app.registerWithPlatform()
    check("local: unusable value (${bad instanceof Exception ? 'throws' : bad.toString().take(24)}) left out", !regBody().containsKey('localEndpointBase'))
}
app.localUrl = LOCAL
app.registerWithPlatform()
check('local: sent as localEndpointBase', regBody().localEndpointBase == LOCAL && registers()[-1].data.local == LOCAL)
check('local: other fields unchanged', regBody().cloudEndpointBase == 'https://cloud.hubitat.com/api/00000000-0000-4000-8000-00000000abcd/apps/42' && regBody().lockManagement == true)
app.registerCallback(new FakeResp(status: 200, body: '{"lock_management":true,"connected":true,"local_endpoint":true}'), registers()[-1].data)
check('local: success records the sent endpoint and the answer', app.state.registeredLocalEndpoint == LOCAL && app.state.lockMgmtLocalEndpoint == true)
app.registerCallback(new FakeResp(status: 500, body: 'not json'), [enabled: true, local: 'http://10.0.0.9/apps/api/42'])
check('local: failed registration keeps the last registered endpoint', app.state.registeredLocalEndpoint == LOCAL)
app.registerCallback(new FakeResp(status: 200, body: '{"lock_management":true,"connected":true}'), [enabled: true, local: LOCAL])
check('local: an older platform without local_endpoint shows nothing', app.state.lockMgmtLocalEndpoint == null)
app.registerCallback(new FakeResp(status: 200, body: '{"lock_management":true,"connected":true,"local_endpoint":false}'), [enabled: true, local: LOCAL])
check('local: local_endpoint false recorded', app.state.lockMgmtLocalEndpoint == false)

// Daily check-in re-registers when the address changed; events don't check it
app.state.registeredVersion = VERSION
app.state.remove('reregisterAttemptAt')
app.posts.clear(); app.logged.clear()
app.dailyCheckIn()
check('local: same endpoint, check-in does not register', registers().isEmpty())
app.localUrl = 'http://192.168.1.77/apps/api/42'
app.eventHandler(evt)
check('local: an event never checks the endpoint', registers().isEmpty())
app.dailyCheckIn()
check('local: changed endpoint, check-in re-registers with it', registers().size() == 1 && regBody().localEndpointBase == 'http://192.168.1.77/apps/api/42')
check('local: re-register log says why', app.logged.any { it.toString() == 'SignalBricks Telemetry: re-registering, local endpoint changed' })
app.dailyCheckIn()
check('local: backoff respected', registers().size() == 1)
app.registerCallback(new FakeResp(status: 200, body: '{"lock_management":true,"connected":true,"local_endpoint":true}'), registers()[-1].data)
app.fakeNow += 24L * 3600 * 1000
app.dailyCheckIn()
check('local: registered, nothing on the next day', registers().size() == 1)
app.localUrl = null
app.fakeNow += 24L * 3600 * 1000
app.dailyCheckIn()
check('local: endpoint gone, re-registers without the field', registers().size() == 2 && !regBody().containsKey('localEndpointBase'))
app.registerCallback(new FakeResp(status: 200, body: '{"lock_management":true,"connected":true,"local_endpoint":false}'), registers()[-1].data)
check('local: none registered', app.state.registeredLocalEndpoint == null)

// Every feature off: a changed endpoint doesn't re-register
app.lockManagementEnabled = false
app.state.lockMgmtLastEnabled = false
app.localUrl = LOCAL
app.fakeNow += 24L * 3600 * 1000
app.posts.clear()
app.dailyCheckIn()
check('local: features off, no re-register for the endpoint', registers().isEmpty())
app.lockManagementEnabled = true
app.state.lockMgmtLastEnabled = true

// Hub restart: a check two minutes later
app.scheduled.clear()
app.systemStartHandler([name: 'systemStart'])
check('local: restart schedules a check in two minutes', app.scheduled.any { it.handler == 'localEndpointCheck' && it.secs == 120 })
app.subscriptions.clear()
app.subscribeToAppInfo()
check('local: subscribes to systemStart', app.subscriptions.contains('systemStart'))
app.localEndpointCheck()
check('local: restart check re-registers with the new endpoint', registers().size() == 1 && regBody().localEndpointBase == LOCAL)
app.registerCallback(new FakeResp(status: 200, body: '{"lock_management":true,"connected":true,"local_endpoint":true}'), registers()[-1].data)
def localChecks = { app.scheduled.findAll { it.handler == 'localEndpointCheck' } }
app.scheduled.clear()
3.times { app.systemStartHandler([name: 'systemStart']) }
check('local: several restarts collapse to one check', localChecks().size() == 1)

// Slow boot: no address yet while one is registered, retried, never cleared
app.localUrl = null
app.fakeNow += 24L * 3600 * 1000
app.posts.clear(); app.scheduled.clear()
app.localEndpointCheck()
check('local: no address after a restart, no register, retry in 10 minutes', registers().isEmpty() && localChecks().size() == 1 && localChecks()[0].secs == 600)
app.localUrl = LOCAL
app.localEndpointCheck()
check('local: address back unchanged, nothing sent, no retry left', registers().isEmpty() && app.state.localCheckRetries == null)
app.localUrl = null
app.scheduled.clear()
4.times { app.localEndpointCheck() }
check('local: retries stop after 3, still not cleared', registers().isEmpty() && app.state.registeredLocalEndpoint == LOCAL && app.state.localCheckRetries == null)
app.scheduled.clear()
app.localEndpointCheck()
check('local: the next restart check retries again', localChecks().size() == 1)
app.localUrl = LOCAL

// Held back by the 30-minute backoff: checked again when it ends
app.state.reregisterAttemptAt = app.fakeNow - 20L * 60 * 1000
app.localUrl = 'http://192.168.1.88/apps/api/42'
app.scheduled.clear(); app.posts.clear()
app.localEndpointCheck()
check('local: backoff, no register, check again when it ends', registers().isEmpty() && localChecks().size() == 1 && localChecks()[0].secs == 601)
app.fakeNow += 10L * 60 * 1000 + 1000
app.localEndpointCheck()
check('local: after the backoff, re-registers with the new endpoint', registers().size() == 1 && regBody().localEndpointBase == 'http://192.168.1.88/apps/api/42')
app.localUrl = LOCAL

app.appButtonHandler('btnDisconnect')
check('local: disconnect clears it', app.state.registeredLocalEndpoint == null && app.state.lockMgmtLocalEndpoint == null && localChecks().isEmpty())
app.localUrl = null
}
localEndpointTests()

// --- Door codes in telemetry: "Include door codes" (signalbricks/platform#388) ---
// Made-up PINs only.
String PIN = '61937'
def lockEvt = { Map extra -> [id: 900, deviceId: 7, name: 'lock', displayName: 'Front', value: 'unlocked', isStateChange: true, type: 'physical'] + extra }
def lastEventPost = { app.posts.findAll { it.params.uri == 'https://ingest.test/v1/webhooks/hubitat' }.last() }
def sentData = { new JsonSlurper().parseText(new JsonSlurper().parseText(lastEventPost().params.body).data ?: 'null') }
def allSent = { (app.posts.collect { it.params.body } + app.logged.collect { it.toString() }).join('\n') }
app.appButtonHandler('btnDisconnect')
app.state.sbToken = 'ingest-fake'
app.state.ingestUrl = 'https://ingest.test/v1/webhooks/hubitat'
app.debugLogging = true
app.posts.clear(); app.logged.clear()

// Off (the default): the code is stripped, slot and name kept
check('codes: setting defaults to off', app.includeDoorCodes == false)
app.eventHandler(lockEvt(data: '{"3":{"name":"Guest Smith","code":"' + PIN + '"}}'))
check('codes off: lock event code stripped, slot and name kept', sentData() == ['3': [name: 'Guest Smith']])
app.eventHandler(lockEvt(data: '{"usedCode":"' + PIN + '","codeName":"Cleaner","codeNumber":4}'))
check('codes off: usedCode variant stripped', sentData() == [codeName: 'Cleaner', codeNumber: 4])
check('codes off: no PIN in any post or log', !allSent().contains(PIN))

// On: only the `code` of lock events passes; everything else is still stripped
app.includeDoorCodes = true
app.posts.clear(); app.logged.clear()
app.eventHandler(lockEvt(data: '{"3":{"name":"Guest Smith","code":"' + PIN + '"}}'))
check('codes on: lock event code sent with slot and name', sentData() == ['3': [name: 'Guest Smith', code: PIN]])
app.eventHandler(lockEvt(data: '{"3":{"name":"Guest Smith","code":' + PIN + '}}'))
check('codes on: numeric code sent as is', sentData() == ['3': [name: 'Guest Smith', code: PIN as Integer]])
app.eventHandler(lockEvt(data: '{"3":{"name":"Guest","code":{"x":"' + PIN + '"}}}'))
check('codes on: non-scalar code still stripped', sentData() == ['3': [name: 'Guest']])
app.eventHandler(lockEvt(data: '{"usedCode":"' + PIN + '","pin":"' + PIN + '","passcode":"' + PIN + '","lockCodes":{"1":{"code":"' + PIN + '"}},"codeName":"Cleaner"}'))
check('codes on: usedCode, pin, passcode, lockCodes still stripped', sentData() == [codeName: 'Cleaner'])
app.eventHandler([id: 901, deviceId: 7, name: 'codeChanged', value: 'changed', data: '{"codeNumber":4,"code":"' + PIN + '"}'])
check('codes on: codeChanged code still stripped', sentData() == [codeNumber: 4])
app.eventHandler([id: 902, deviceId: 7, name: 'lastCodeName', value: 'Guest Smith', data: '{"code":"' + PIN + '"}'])
check('codes on: lastCodeName data code still stripped', sentData() == [:])
app.eventHandler([id: 903, deviceId: 9, name: 'contact', value: 'open', data: '{"pin":"' + PIN + '","code":"E101"}'])
check('codes on: non-lock event keeps error code, strips pin', sentData() == [code: 'E101'])
// The platform's whole list of secret keys, in any case and at any depth
int keysMark = app.posts.size()
int keysLogMark = app.logged.size()
List moreKeys = ['authentication_value', 'authenticationValue', 'pin_code', 'pinCode', 'PINCODE', 'door_code', 'doorCode', 'lock_code', 'lockCode', 'access_code', 'accessCode', 'entry_code', 'entryCode']
[true, false].each { on ->
    app.includeDoorCodes = on
    moreKeys.each { k ->
        app.eventHandler(lockEvt(data: '{"' + k + '":"' + PIN + '","codeName":"Cleaner","nested":[{"' + k + '":' + PIN + '}]}'))
        check("codes ${on ? 'on' : 'off'}: lock event ${k} stripped", sentData() == [codeName: 'Cleaner', nested: [[:]]])
        app.eventHandler([id: 904, deviceId: 9, name: 'contact', value: 'open', data: '{"' + k + '":"' + PIN + '","errorCode":"E7"}'])
        check("codes ${on ? 'on' : 'off'}: other event ${k} stripped", sentData() == [errorCode: 'E7'])
    }
}
app.includeDoorCodes = true
check('codes: the new keys never in a post or log', !(app.posts.drop(keysMark).collect { it.params.body } + app.logged.drop(keysLogMark).collect { it.toString() }).join('\n').contains(PIN))
check('codes: lookalike keys kept (whole key only)', app.isSecretKey('pincodes', false) == false && app.isSecretKey('accessCodeId', false) == false && app.isSecretKey('lockCodeCount', false) == false)
List lockPosts = app.posts.findAll { new JsonSlurper().parseText(it.params.body).name == 'lock' }
check('codes on: sent over the ingestion URL with the bearer token', lockPosts.every { it.params.uri == 'https://ingest.test/v1/webhooks/hubitat' && it.params.headers.Authorization == 'Bearer ingest-fake' })
check('codes on: never in the logs (debug logging on)', !app.logged.any { it.toString().contains(PIN) })
check('codes on: debug log line still written', app.logged.any { it.toString().contains('sending Front lock=unlocked') })

// A post that throws is logged by class name only, never the body (which carries the code)
app.throwOnPost = true
app.logged.clear()
app.eventHandler(lockEvt(data: '{"3":{"name":"Guest Smith","code":"' + PIN + '"}}'))
app.throwOnPost = false
check('codes on: failed post logged without the code', app.logged.any { it.toString().contains('IllegalArgumentException') } && !app.logged.any { it.toString().contains(PIN) })

// Never subscribes to lockCodes, with the setting on or off
app.locks = [new FakeLock(id: '7', displayName: 'Front', name: 'Front', label: 'Front')]
app.subscriptions.clear()
app.subscribeToEvents()
check('codes on: subscriptions unchanged, never lockCodes', app.subscriptions.unique().sort() == ['battery', 'lastCodeName', 'lock'] && !app.subscriptions.contains('lockCodes'))
app.includeDoorCodes = false
app.subscriptions.clear()
app.subscribeToEvents()
check('codes off: never lockCodes', !app.subscriptions.contains('lockCodes'))
app.locks = null
app.debugLogging = false

// --- Booking codes in any letter case (spinrag/hubitat-internal#2) ---
// Some drivers report code names lower-cased. Made-up codes only.
['gt:orb77-cy', 'g:orb88-di', 'Gt:Cy-orb99', 'guest-orb12345', 'GT:ORB123-x', 'Guest -ORB12345', 'GO: Gardener', 'go : x', 'Go:x'].each { nm ->
    check("any-case guard: '${nm}' booking", app.isAnyBookingName(nm))
}
['Corbin', 'Orbit', 'Forbes', 'SBA: Forbes', 'SBA: Corbin', 'Old Code', 'GTX: a', 'GOX: a', 'Gold', 'Go away', null].each { nm ->
    check("any-case guard: '${nm}' not booking", !app.isAnyBookingName(nm))
}
app.state.sbToken = 'ingest-fake'
app.state.ingestUrl = 'https://ingest.test/v1/webhooks/hubitat'
app.lockManagementEnabled = true
app.state.lockMgmtLastEnabled = true
app.maxManagedSlot = null
app.approvedAdoptedSlots = null
app.fullControlLocks = null
['revealTimes', 'writeTimes', 'retryTimes', 'fingerprintTimes', 'fingerprintBatchTimes', 'pendingCodeChanges', 'lockConfig', 'fingerprintKey', 'fingerprintKeyPending'].each { app.state.remove(it) }
app.logged.clear(); app.posts.clear()
Map ciCodes = [
    '3': [name: 'gt:orb77-cy', code: '70700003'],     // admin range
    '4': [name: 'SBA: Forbes', code: '70700004'],
    '12': [name: 'g:orb88-di', code: '70700012'],     // managed range
    '14': [name: 'Gt:Cy-orb99', code: '70700014'],
    '15': [name: 'guest-orb12345', code: '70700015'],
    '16': [name: 'Corbin', code: '70700016'],
    '17': [name: 'Orbit', code: '70700017'],
    '20': [name: 'gt:orb21-ad', code: '70700020'],    // adopted, under the ceiling
    '21': [name: 'Old Code', code: '70700021'],       // adopted, under the ceiling
    '30': [name: 'g:orb30-ab', code: '70700030'],     // adopted above the ceiling, approved below
]
def ciLock = new FakeLock(id: '20', displayName: 'Case', name: 'Case', label: 'Case')
ciLock.attrs.maxCodes = 250
ciLock.attrs.lockCodes = groovy.json.JsonOutput.toJson(ciCodes)
def ciSurvey = new FakeLock(id: '21', displayName: 'CaseSurvey', name: 'CaseSurvey', label: 'CaseSurvey')
ciSurvey.attrs.lockCodes = groovy.json.JsonOutput.toJson(ciCodes)
app.codeLocks = [ciLock, ciSurvey]
List ciResponses = []
def ci = { String handler, Map params, Map json = null -> app.params = params; app.request = [JSON: json]; def r = app."${handler}"(); ciResponses << r; r }
def ciCfg = ci('apiSetLockConfig', [:], [admin: [from: 1, to: 10], managed: [from: 11, to: 19], locks: ['20': [adopted: [20, 21, 22, 23, 30]], '21': [surveyOnly: true]], fingerprintKey: KEY])
check('any-case: setup accepted', ciCfg.status == 200 && body(ciCfg).pendingApproval == ['20:30'])
check('any-case: approval list flags the lower-cased booking code', app.pendingAdoptedOptions()['20:30'].contains('booking code, always refused'))
app.approvedAdoptedSlots = ['20:30']

Map ciSlots = body(ci('apiListSlots', [lockId: '20'])).slots.collectEntries { [(it.slot): it.allowedAs] }
check('any-case /slots: lower-cased booking codes not allowed (range, adopted, approved)', [3, 12, 14, 15, 20, 30].every { ciSlots[it] == null })
check('any-case /slots: other names keep their class', ciSlots[4] == 'admin' && ciSlots[16] == 'managed' && ciSlots[17] == 'managed' && ciSlots[21] == 'adopted')

check('any-case fingerprints: lower-cased booking codes left out', body(ci('apiListFingerprints', [lockId: '20'])).slots*.slot == [4, 16, 17, 21])
Map ciBatch = body(ci('apiListFingerprintsBatch', [:])).locks.collectEntries { [(it.id): it.slots*.slot] }
check('any-case batch fingerprints: left out, survey-only lock too', ciBatch == ['20': [4, 16, 17, 21], '21': [4, 16, 17, 21]])

// Adopted under the ceiling, and approved above it: refused, no lock command
[20, 30].each { slot ->
    app.state.revealTimes = []; app.state.writeTimes = []
    def rv = ci('apiRevealCode', [lockId: '20', slot: "${slot}"])
    def ciDel = ci('apiDeleteCode', [lockId: '20', slot: "${slot}"])
    def set = ci('apiSetCode', [lockId: '20'], [slot: slot, code: '12121212', name: 'Adopted New'])
    check("any-case adopted slot ${slot}: reveal, delete and set -> 403 booking_code", [rv, ciDel, set].every { it.status == 403 && body(it).error == 'booking_code' })
}
check('any-case: no lock command sent', ciLock.calls.isEmpty())
def rel = ci('apiRelocateCode', [lockId: '20', slot: '20'], [name: 'SBA: Moved', toSlot: 5])
check('any-case relocate: lower-cased booking source -> 403 booking_code', rel.status == 403 && body(rel).error == 'booking_code' && ciLock.calls.isEmpty())

// Retry: a failed set whose slot now shows a lower-cased booking code is refused
app.state.writeTimes = []
check('any-case retry setup: set on an empty adopted slot', ci('apiSetCode', [lockId: '20'], [slot: 22, code: '80802222', name: 'Adopted New']).status == 202)
app.state.pendingCodeChanges['20:22'].status = 'failed'
ciLock.attrs.lockCodes = groovy.json.JsonOutput.toJson(ciCodes + ['22': [name: 'g:orb22-zz', code: '80802299']])
int ciSends = ciLock.calls.size()
def ciRetry = ci('apiRetryCode', [lockId: '20', slot: '22'])
check('any-case retry: -> 403 booking_code, nothing re-sent', ciRetry.status == 403 && body(ciRetry).error == 'booking_code' && ciLock.calls.size() == ciSends)

// Names SignalBricks writes never look like a booking code, in any case
app.state.writeTimes = []
[[5, 'SBA: orb123'], [13, 'SBM: x-Orb5'], [23, 'orb5 guest'], [23, 'G: Gardener']].each { slot, nm ->
    def r = ci('apiSetCode', [lockId: '20'], [slot: slot, code: '12121212', name: nm])
    check("any-case written name '${nm}' -> 403 name_not_allowed", r.status == 403 && body(r).error == 'name_not_allowed')
}
check('any-case: an ordinary adopted name is still written', ci('apiSetCode', [lockId: '20'], [slot: 23, code: '12121212', name: 'Corbin Adopted']).status == 202)

String ciAll = (ciResponses.collect { it.data } + app.logged.collect { it.toString() } + app.posts.collect { it.params.body }).join('\n')
check('any-case: no code in any response, log or post', !(ciCodes.values()*.code + ['80802222', '80802299', '12121212']).any { ciAll.contains(it) })

// --- Every selected lock is managed; full control is one switch (#82) ---
def selA = new FakeLock(id: '31', displayName: 'SelA', name: 'SelA', label: 'SelA')
def selNoCodes = new FakeLock(id: '33', displayName: 'SelNoCodes', name: 'SelNoCodes', label: 'SelNoCodes', caps: ['Lock'])
app.codeLocks = []
app.locks = [selA, selNoCodes]
app.fullControlLocks = null
app.fullControlEnabled = null
app.lockManagementEnabled = true
app.state.lockMgmtLastEnabled = true
app.updated()
check('every selected lock with codes is managed', app.findCodeLock('31') != null && app.findCodeLock('33') == null && app.findControlLock('33') != null)
check('full control off by default', app.fullControlAllowedIds() == [])
app.fullControlEnabled = true
check('full control on: every managed lock with codes', app.fullControlAllowedIds() == ['31'])
app.locks = [selNoCodes]
check('a lock no longer selected is not managed', app.findCodeLock('31') == null && app.fullControlAllowedIds() == [])
app.locks = null
app.fullControlEnabled = null

println(fails == 0 ? 'ALL PASS' : "${fails} FAILED")
System.exit(fails == 0 ? 0 : 1)
