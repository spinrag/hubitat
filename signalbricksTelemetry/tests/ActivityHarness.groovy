// Device activity (1.10.0) for SignalBricks Telemetry with a stubbed Hubitat
// sandbox: the hourly post to <ingest>/activity (device ids, last activity and
// `polled` only, by device id, at most 200, only while connected), its schedule,
// and the quiet-lock check (ping, else refresh, at most once per 4 h per lock).
// Fake values only; nothing is sent to a hub or to SignalBricks.
import groovy.json.JsonOutput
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
    Boolean lockManagementEnabled = false
    Boolean includeDoorCodes = false
    Boolean debugLogging = false
    def maxManagedSlot = null
    def approvedAdoptedSlots = null
    def fullControlLocks = null
    Boolean fullControlEnabled = null
    List removedSettings = []
    List logged = []
    List posts = []
    List subscriptions = []
    def log = [info: { logged << it.toString() }, warn: { logged << it.toString() }, debug: { logged << it.toString() }, error: { logged << it.toString() }]
    def app = new FakeApp(this)
    def location = [name: 'Test', hub: [firmwareVersionString: '2.4.3.152', uptime: 864000L], timeZone: TimeZone.getTimeZone('America/New_York')]
    void definition(Map m) {}
    void preferences(Closure c) {}
    void mappings(Closure c) {}
    List paragraphs = []
    def dynamicPage(Map m, Closure c) { c(); m }
    void section(Object... args) { args.find { it instanceof Closure }?.call() }
    void paragraph(String s) { paragraphs << s }
    void input(Map m) {}
    void href(Map m) {}
    Map render(Map m) { m }
    long clock = 1_793_318_400_000L
    long now() { clock }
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
    Boolean throwOnLocationSubscribe = false
    Boolean throwOnDeviceSubscribe = false
    void subscribe(Object... args) {
        if (throwOnLocationSubscribe && args[0].is(location)) throw new IllegalStateException('subscribe failed 24681357')
        if (throwOnDeviceSubscribe && !args[0].is(location)) throw new IllegalStateException('subscribe failed 24681357')
        subscriptions << [target: args[0], attribute: args[1], handler: args[2]]
    }
    void unsubscribe() { subscriptions.clear() }
    String getHubUID() { '00000000-0000-4000-8000-00000000abcd' }
    String getFullApiServerUrl() { "https://cloud.hubitat.com/api/${getHubUID()}/apps/42" }
    def parseJson(String s) { new JsonSlurper().parseText(s) }
    String createAccessToken() { state.accessToken = 'fake-app-token-0001'; state.accessToken }
    Boolean throwOnPost = false
    void asynchttpPost(String cb, Map p, Map d) {
        if (throwOnPost) throw new IllegalArgumentException("post failed: ${p.headers} ${p.body}")
        posts << [cb: cb, params: p, data: d]
    }
    // Like the hub: decrypts what it encrypted (here "ENC:" + base64), null for anything else
    List decrypted = []
    String decrypt(String s) { decrypted << s; s?.startsWith('ENC:') ? new String(s.substring(4).decodeBase64(), 'UTF-8') : null }
    def tokenReply = null
    void httpPost(Map p, Closure c) { c([status: 200, data: tokenReply]) }
}

class FakeResp {
    int status; String body
    Boolean hasError() { status >= 400 }
    int getStatus() { status }
    String getData() { body }
    String getErrorData() { body }
    String getErrorMessage() { 'error' }
}

class FakeApp {
    def owner
    def id = 42
    FakeApp(o) { owner = o }
    void removeSetting(String n) { owner.setProperty(n, null) }
    void updateSetting(String n, Map v) { owner.setProperty(n, v.value) }
}

class FakeLock {
    String id; String displayName; String typeName
    List caps = ['Lock', 'LockCodes']
    Boolean hasCapability(String c) { caps.contains(c) }
    Map attrs = [:]
    def currentValue(String a, Boolean skipCache = false) { attrs[a] }
    Boolean hasAttribute(String a) { attrs.containsKey(a) }
    def lastActivity = null
    def getLastActivity() { lastActivity }
    List commands = []
    List calls = []
    Boolean hasCommand(String c) { commands.contains(c) }
    void ping() { calls << 'ping' }
    void refresh() { calls << 'refresh' }
}

// A selection that can't be read: iterating it throws
class UnreadableList extends ArrayList {
    UnreadableList() { super([new FakeLock(id: '1')]) }
    Iterator iterator() { throw new IllegalStateException('unreadable 24681357') }
}

// A device the app can't read: reportLock throws
class UnreadableLock extends FakeLock {
    def currentValue(String a, Boolean skipCache = false) { throw new IllegalStateException('unreadable') }
}

// A device whose capabilities can't be read
class NoCapsLock extends FakeLock {
    Boolean hasCapability(String c) { throw new IllegalStateException('no capabilities') }
}

class BrokenLock extends FakeLock {
    void ping() { throw new IllegalStateException('zwave 24681357') }
}

class NoActivityLock extends FakeLock {
    def getLastActivity() { throw new IllegalStateException('unreadable') }
}

def cfg = new CompilerConfiguration()
cfg.scriptBaseClass = HubitatStub.name
def shell = new GroovyShell(this.class.classLoader, new Binding(), cfg)
def app = shell.parse(new File(args[0]).text)
app.run()

int fails = 0
def check = { String label, boolean ok -> println((ok ? 'PASS ' : 'FAIL ') + label); if (!ok) fails++ }
long H = 3_600_000L
long T0 = app.clock
String INGEST = 'sbit_fakeingesttokenfakeingesttoken00'

check('version is 1.10.0', app.appNameAndVersion() == 'SignalBricks Telemetry 1.10.0')

def front = new FakeLock(id: '57', displayName: 'Front door', typeName: 'Generic Z-Wave Lock', commands: ['ping', 'refresh'], lastActivity: new Date(T0 - 5 * H),
    attrs: [battery: 85, lock: 'locked', lockCodes: '{"1":{"name":"Guest","code":"24681357"}}'])
def back = new FakeLock(id: '58', displayName: 'Back door', typeName: 'Generic Z-Wave Lock', commands: ['refresh'], lastActivity: T0 - 6 * H, attrs: [battery: 90])
def recent = new FakeLock(id: '101', displayName: 'Side door', typeName: 'X', commands: ['ping'], lastActivity: new Date(T0 - H))
def plain = new FakeLock(id: '9', displayName: 'Shed lock', typeName: 'X', commands: [], lastActivity: new Date(T0 - 10 * H))
def never = new FakeLock(id: '60', displayName: 'New lock', typeName: 'X', commands: ['ping'])
def door = new FakeLock(id: '63', displayName: 'Patio door', typeName: 'Zigbee Contact', caps: ['ContactSensor'], commands: ['refresh'], lastActivity: new Date(T0 - 30 * H), attrs: [contact: 'closed'])
app.locks = [front, back, recent, plain, never]
app.contactSensors = [door]

def activityPosts = { app.posts.findAll { it.cb == 'activityCallback' } }
def bodyOf = { p -> new JsonSlurper().parseText(p.params.body) }

// --- Not connected: nothing sent, nothing scheduled ---
app.initialize()
check('disconnected: no hourly activity scheduled', !app.scheduled.any { it.handler == 'activityCheck' })
app.activityCheck()
check('disconnected: nothing posted, no lock checked', app.posts.isEmpty() && app.locks.every { it.calls.isEmpty() })

// --- Connected ---
app.state.sbToken = INGEST
app.state.ingestUrl = 'https://ingest.example.invalid/v1/webhooks/hubitat'
app.atomicState.checkInSecond = 5 * 3600 + 50 * 60 + 17
app.initialize()
def hourly = app.scheduled.find { it.handler == 'activityCheck' }
check("schedule: hourly at the check-in's second, 30 min off its minute (${hourly?.cron})", hourly?.cron == '17 20 * * * ?')
check('schedule: daily check-in still at its time', app.scheduled.find { it.handler == 'dailyCheckIn' }?.cron == '17 50 5 * * ?')

app.activityCheck()
check('post: one activity post', activityPosts().size() == 1)
def p = activityPosts()[0]
check('post: to <ingest>/activity with the ingestion token', p.params.uri == 'https://ingest.example.invalid/v1/webhooks/hubitat/activity' && p.params.headers.Authorization == "Bearer ${INGEST}".toString())
Map b = bodyOf(p)
check('post: schemaVersion 1, sentAt now, only those keys', b.keySet() == ['schemaVersion', 'sentAt', 'devices'] as Set && b.schemaVersion == 1 && b.sentAt == T0)
check("post: devices by id, never-active left out (${b.devices*.deviceId})", b.devices*.deviceId == ['9', '57', '58', '63', '101'])
check('post: entries carry deviceId, lastActivity and polled only', b.devices.every { it.keySet() - ['deviceId', 'lastActivity', 'polled'] == [] as Set })
check('post: lastActivity from a Date or a number', b.devices.find { it.deviceId == '57' }.lastActivity == T0 - 5 * H && b.devices.find { it.deviceId == '58' }.lastActivity == T0 - 6 * H)
check('post: polled only on locks with ping or refresh', b.devices.findAll { it.polled }*.deviceId == ['57', '58', '101'] && b.devices.every { !it.containsKey('polled') || it.polled == true })
check('post: no names, attributes or codes', !p.params.body.contains('Front door') && !p.params.body.contains('24681357') && !p.params.body.contains('Guest') && !p.params.body.contains('locked'))

// --- Quiet-lock check ---
List queued = app.atomicState.quietLockQueue as List
check("quiet: quiet checkable locks queued (${queued})", queued == ['57', '58', '60'])
check('quiet: one log line with a count', app.logged.count { it.contains('quiet lock') } == 1 && app.logged.any { it == 'SignalBricks Telemetry: checking 3 quiet lock(s)' })
check('quiet: queue worked shortly', app.scheduled.find { it.handler == 'quietLockCheckNext' }?.secs == 1)
app.quietLockCheckNext()
check('quiet: first lock pinged (ping preferred over refresh)', front.calls == ['ping'])
check('quiet: next one in 20 s', app.scheduled.find { it.handler == 'quietLockCheckNext' }?.secs == 20)
app.quietLockCheckNext()
check('quiet: lock without ping refreshed', back.calls == ['refresh'])
app.quietLockCheckNext()
check('quiet: never-active lock pinged', never.calls == ['ping'])
check('quiet: queue empty, no further timer after the last', (app.atomicState.quietLockQueue as List).isEmpty())
check('quiet: recent lock, lock without commands and the sensor not checked', recent.calls.isEmpty() && plain.calls.isEmpty() && door.calls.isEmpty())

// An hour later the locks are still quiet (no answer): not checked again within 4 h
app.clock = T0 + H
app.posts.clear()
app.activityCheck()
check('quiet: not re-checked within 4 h', (app.atomicState.quietLockQueue as List).isEmpty() && activityPosts().size() == 1)
// 4 h after the check, still quiet: checked again (the side door is quiet too by now)
app.clock = T0 + 4 * H
app.activityCheck()
check("quiet: checked again after 4 h (${app.atomicState.quietLockQueue})", (app.atomicState.quietLockQueue as List) == ['57', '58', '101', '60'])
// A lock unselected meanwhile is dropped from the queue and the times
app.locks = [front, recent]
4.times { app.quietLockCheckNext() }
check('quiet: unselected locks are skipped', front.calls == ['ping', 'ping'] && recent.calls == ['ping'] && back.calls == ['refresh'] && never.calls == ['ping'] &&
    (app.atomicState.quietLockQueue as List).isEmpty())
app.clock = T0 + 9 * H
app.activityCheck()
check('quiet: times pruned to selected locks', (app.atomicState.quietLockChecks as Map).keySet() == ['57', '101'] as Set)
// The queue's timer survives initialize()
app.atomicState.quietLockQueue = ['57']
app.initialize()
check('quiet: initialize rearms the queue', app.scheduled.find { it.handler == 'quietLockCheckNext' }?.secs == 20)
app.atomicState.quietLockQueue = []
// A check that throws is logged with the class name only
def broken = new BrokenLock(id: '70', displayName: 'Broken', typeName: 'X', commands: ['ping'], lastActivity: new Date(0L))
app.locks = [broken]
app.clock = T0 + 20 * H
app.activityCheck()
app.quietLockCheckNext()
check('quiet: a failing check logs the class name only', app.logged.any { it == 'SignalBricks Telemetry: quiet lock check failed for device 70 (IllegalStateException)' } && !app.logged.any { it.contains('24681357') })

// --- Limits and failures ---
app.locks = (1..250).collect { new FakeLock(id: "${1000 + it}", displayName: "L${it}", typeName: 'X', lastActivity: new Date(T0)) }
app.contactSensors = null
app.posts.clear()
app.sendActivity()
Map big = bodyOf(activityPosts()[0])
check('limit: at most 200 devices, the lowest ids', big.devices.size() == 200 && big.devices[0].deviceId == '1001' && big.devices[-1].deviceId == '1200')
def unreadable = new NoActivityLock(id: '5', displayName: 'U', typeName: 'X', lastActivity: new Date(T0))
app.locks = [unreadable, recent]
app.posts.clear()
app.sendActivity()
check('unreadable device skipped, the rest sent', bodyOf(activityPosts()[0]).devices*.deviceId == ['101'])
app.throwOnPost = true
check('a failed post returns false and logs the class name only', !app.sendActivity() && app.logged[-1] == 'SignalBricks Telemetry: failed to send the device activity (IllegalArgumentException)')
app.throwOnPost = false

// --- Callback and page line ---
app.clock = T0
app.activityCallback(new FakeResp(status: 503, body: 'x'), [:])
check('callback: error keeps the status only', app.state.lastActivityError.toString().endsWith('HTTP 503') && app.logged[-1] == 'SignalBricks Telemetry: device activity not accepted (HTTP 503)')
app.activityCallback(new FakeResp(status: 202, body: '{}'), [:])
check('callback: success records the time and clears the error', app.state.lastActivityAt == T0 && app.state.lastActivityError == null)
check('page line: last sent', app.activityStatus()?.contains('<b>Device activity:</b> last sent '))

// --- After install/Done, and HPM updates from before 1.10.0 ---
app.scheduled.clear()
app.updated()
check('updated: activity sent in 90 s', app.scheduled.find { it.handler == 'activityCheck' && it.secs != null }?.secs == 90 || app.scheduled.any { it.handler == 'activityCheck' && it.secs == 90 })
app.state.remove('activityScheduled')
app.scheduled.clear()
app.dailyCheckIn()
check('daily check-in: schedules the hourly activity on a hub updated by HPM', app.scheduled.any { it.handler == 'activityCheck' && it.cron == '17 20 * * * ?' })

// --- Disconnect ---
app.appButtonHandler('btnDisconnect')
check('disconnect: hourly activity and the queue unscheduled, state cleared', !app.scheduled.any { it.handler in ['activityCheck', 'quietLockCheckNext'] } &&
    app.state.lastActivityAt == null && app.atomicState.quietLockChecks == null && app.state.activityScheduled == null)

println(fails ? "${fails} FAILED" : 'ALL PASS')
if (fails) System.exit(1)
