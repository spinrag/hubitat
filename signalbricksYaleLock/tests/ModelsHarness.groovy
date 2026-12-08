// SignalBricks Yale Lock in a stubbed Hubitat sandbox: fingerprints, configuration parameters
// gated per model (first-generation Assure locks never get the door sensor, eco mode or other
// parameters they don't list, and get Yale's ranges), codeLength, and no code written or
// cleared by install, Save, Configure or Refresh. Fake values only.
//   groovy tests/ModelsHarness.groovy driver.groovy
import groovy.json.JsonOutput
import groovy.json.JsonSlurper
import org.codehaus.groovy.control.CompilerConfiguration

// Hub classes the driver names, compiled first into the shell's class loader
def loader = new GroovyClassLoader(this.class.classLoader)
[
    'package hubitat.zwave; class Command {}',
    'package hubitat.zwave.commands.configurationv1; class ConfigurationReport extends hubitat.zwave.Command { def parameterNumber; List configurationValue; def scaledConfigurationValue }',
    'package hubitat.zwave.commands.usercodev1; class UserCodeReport extends hubitat.zwave.Command { def userIdentifier; def userIdStatus; def userCode }',
    'package hubitat.zwave.commands.usercodev1; class UsersNumberReport extends hubitat.zwave.Command { def supportedUsers }',
    'package hubitat.zwave.commands.doorlockv1; class DoorLockOperationReport extends hubitat.zwave.Command { def doorLockMode; def doorCondition }',
    'package hubitat.zwave.commands.batteryv1; class BatteryReport extends hubitat.zwave.Command { def batteryLevel }',
    'package hubitat.zwave.commands.alarmv2; class AlarmReport extends hubitat.zwave.Command { def alarmType; def alarmLevel; def zwaveAlarmType; def zwaveAlarmEvent; List eventParameter }',
    'package hubitat.zwave.commands.notificationv3; class NotificationReport extends hubitat.zwave.Command { def notificationType; def event; def v1AlarmType; def v1AlarmLevel; List eventParameter }',
    'package hubitat.zwave.commands.supervisionv1; class SupervisionGet extends hubitat.zwave.Command { def sessionID; def encapsulatedCommand(Map m) { null } }',
    'package hubitat.device; class HubMultiAction { List cmds; HubMultiAction(List c, Object p) { cmds = c } }',
    'package hubitat.device; class Protocol { static final String ZWAVE = "zwave" }',
].each { loader.parseClass(it) }
// A stub report, by class name (the classes exist only in the loader, not at this script's compile time)
def zw = { String cls, Map props ->
    def o = loader.loadClass("hubitat.zwave.commands.${cls}").getDeclaredConstructor().newInstance()
    props.each { k, v -> o[k] = v }
    o
}

class FakeDevice {
    String id = '17'
    String displayName = 'Test Lock'
    Map data = [:]
    Map attrs = [:]
    Map settings
    String getDataValue(String k) { data[k] }
    void updateDataValue(String k, v) { data[k] = v?.toString() }
    void removeDataValue(String k) { data.remove(k) }
    def currentValue(String a, Boolean skipCache = false) { attrs[a] }
    void updateSetting(String k, Map m) { settings[k] = m.value }
    void removeSetting(String k) { settings.remove(k) }
}

// zwave.configurationV1.configurationSet(parameterNumber: 4, ...) -> [cc: 'configurationV1', cmd: 'configurationSet', parameterNumber: 4, ...]
class CcStub {
    String cc
    def methodMissing(String cmd, args) { [cc: cc, cmd: cmd] + (args ? (args[0] as Map) : [:]) }
}
class ZwaveStub {
    def propertyMissing(String cc) { new CcStub(cc: cc) }
}

abstract class DriverStub extends Script {
    Map settings = [txtEnable: true]
    Map state = [:]
    FakeDevice device = new FakeDevice(settings: settings)
    def zwave = new ZwaveStub()
    int zwaveHubNodeId = 1
    long clock = 1_800_000_000_000L
    long now() { clock }
    List logged = []
    def log = [info: { logged << it.toString() }, warn: { logged << it.toString() }, debug: { logged << it.toString() }, trace: { logged << it.toString() }, error: { logged << it.toString() }]
    List events = []
    void sendEvent(Map m) { events << m; device.attrs[m.name] = m.value }
    List sent = []
    void sendHubCommand(a) { sent.addAll(a.cmds) }
    def zwaveSecureEncap(c) { c }
    List delayBetween(List c, d) { c }
    List jobs = []
    void runIn(n, String h, Map o = [:]) { jobs << [at: clock + (n as long) * 1000, handler: h, data: o?.data] }
    void runInMillis(n, String h, Map o = [:]) { jobs << [at: clock + (n as long), handler: h, data: o?.data] }
    void unschedule(String h = null) { if (h) jobs.removeAll { it.handler == h } else jobs.clear() }
    String encrypt(String s) { 'enc:' + s }
    String decrypt(String s) { s.startsWith('enc:') ? s.substring(4) : null }
    def parseJson(String s) { new JsonSlurper().parseText(s) }
    // Hubitat DSL, recorded
    Map definitionArgs
    List fingerprints = []
    void metadata(Closure c) { c() }
    void definition(Map m, Closure c) { definitionArgs = m; c() }
    void capability(String s) {}
    void attribute(Object... a) {}
    void command(Object... a) {}
    void fingerprint(Map m) { fingerprints << m }
    void preferences(Closure c) { c() }
    void input(Map m) {}
    // Moves the clock and runs the jobs that are due (and any they schedule), in order
    void advance(long secs) {
        long until = clock + secs * 1000
        while (true) {
            def due = jobs.findAll { it.at <= until }.min { it.at }
            if (!due) break
            jobs.remove(due)
            clock = Math.max(clock, due.at as long)
            due.data != null ? this."${due.handler}"(due.data) : this."${due.handler}"()
        }
        clock = until
    }
}

int fails = 0
def check = { String label, boolean ok -> println((ok ? 'PASS ' : 'FAIL ') + label); if (!ok) fails++ }

def cfg = new CompilerConfiguration()
cfg.scriptBaseClass = DriverStub.name
String source = new File(args[0]).text
def load = { String prod, String devId, Map attrs = [:] ->
    def shell = new GroovyShell(loader, new Binding(), cfg)
    def d = shell.parse(source)
    d.device.data.putAll([manufacturer: '297', deviceType: prod, deviceId: devId])
    d.device.attrs.putAll(attrs)
    d.run()
    d
}
def CODES = JsonOutput.toJson(['1': [name: 'Fake One', code: '12345678'], '2': [name: 'Fake Two', code: '1111']])
def report = { d, int param, int value ->
    d.zwaveEvent(zw('configurationv1.ConfigurationReport', [parameterNumber: param, configurationValue: [value], scaledConfigurationValue: value]))
}
def configCmds = { d -> d.sent.findAll { it.cc == 'configurationV1' } }
def params = { d, String cmd -> configCmds(d).findAll { it.cmd == cmd }.collect { it.parameterNumber as int } as Set }
def sets = { d -> configCmds(d).findAll { it.cmd == 'configurationSet' }.collectEntries { [(it.parameterNumber as int): it.configurationValue[0]] } }
def codeWrites = { d -> d.sent.findAll { it.cc == 'userCodeV1' && it.cmd == 'userCodeSet' } }

// --- Fingerprints ---
def d0 = load('32779', '3840')
check('definition: SignalBricks Yale Lock, namespace signalbricks', d0.definitionArgs.name == 'SignalBricks Yale Lock' && d0.definitionArgs.namespace == 'signalbricks')
check('version 0.3.0', d0.getDriverVersion() == '0.3.0')
def fps = d0.fingerprints
def matching = { String mfr, String prod, String devId -> fps.findAll { it.mfr == mfr && it.prod == prod && it.deviceId == devId } }
check('YRL216-ZW2 0129-800B-0F00 matches one fingerprint', matching('0129', '800B', '0F00').size() == 1)
check('Assure SL older module 0129-0004-0800 matches one fingerprint', matching('0129', '0004', '0800').size() == 1)
check('nexTouch and Assure Lock 2 fingerprints kept (18)', fps.count { it.prod in ['8001', '8008', '8104'] } == 18)
check('no duplicate fingerprints', fps.collect { "${it.mfr}-${it.prod}-${it.deviceId}" }.unique().size() == fps.size())
check('every fingerprint has a join name, ids as 4 hex digits', fps.every { it.deviceJoinName && [it.mfr, it.prod, it.deviceId].every { v -> v ==~ /[0-9A-F]{4}/ } })

// --- Lifecycle per model: which parameters are asked, codes untouched, codeLength ---
Map models = [
    'YRL216-ZW2': ['32779', '3840', [1, 2, 3, 4, 7, 8, 11]],
    'Assure SL older module': ['4', '2048', [1, 2, 3, 4, 7, 8]],
    'nexTouch NTB610': ['32769', '2816', [1, 2, 3, 4, 7, 8, 11, 19, 21]],
    'Assure Lock 2 YRD450': ['33028', '1493', [1, 2, 3, 4, 7, 8, 11, 19, 21]],
]
models.each { name, m ->
    def (prod, devId, List expected) = m
    def d = load(prod, devId, [lockCodes: CODES])
    d.installed(); d.advance(120)
    d.updated(); d.advance(120)
    d.configure(); d.advance(120)
    d.refresh(); d.advance(120)
    def asked = params(d, 'configurationGet')
    check("${name}: Configure asks exactly ${expected} (${asked.sort()})", asked == (expected as Set))
    check("${name}: no configuration Set before a read-back", params(d, 'configurationSet').isEmpty())
    check("${name}: no code written or deleted", codeWrites(d).isEmpty())
    check("${name}: lockCodes unchanged", new JsonSlurper().parseText(d.device.attrs.lockCodes) == new JsonSlurper().parseText(CODES))
    check("${name}: no PIN in any log line", !d.logged.any { it.contains('12345678') || it.contains('1111') })
    check("${name}: missing codeLength set to 8", d.device.attrs.codeLength == 8)
    boolean gated = !(19 in expected)
    check("${name}: dpsEnabled ${gated ? 'false' : 'not forced'}", gated ? d.device.attrs.dpsEnabled == 'false' : d.device.attrs.dpsEnabled == null)
    check("${name}: ecoMode ${gated ? 'unsupported' : 'not forced'}", gated ? d.device.attrs.ecoMode == 'unsupported' : d.device.attrs.ecoMode == null)
}

// A valid codeLength left by another driver is kept; one set on the first report if never set
def dk = load('32779', '3840', [lockCodes: CODES, codeLength: 6])
dk.configure()
check('codeLength 6 from another driver kept', dk.device.attrs.codeLength == 6)
def dp = load('4', '2048', [lockCodes: CODES])
dp.zwave.metaClass.parse = { String s, Map v -> zw('batteryv1.BatteryReport', [batteryLevel: 90]) }
dp.parse('zw device: 05, command: 8003, payload: 5A')
check('driver switch: the first report from the lock sets codeLength 8', dp.device.attrs.codeLength == 8)

// --- Writes: only changes from the read-back, only parameters the model can write, Yale's ranges ---
def readBack = { d, Map values -> values.each { p, v -> report(d, p as int, v as int) } }
def save = { d, Map prefs -> d.sent.clear(); d.settings.putAll(prefs); d.updated(); d.advance(120) }

def lever = load('32779', '3840', [lockCodes: CODES])
lever.configure(); lever.advance(120)
readBack(lever, [1: 1, 2: 0, 3: 30, 4: 5, 7: 60, 8: 0, 11: 255])
report(lever, 4, 10)
check('YRL216: wrong-code limit 10 read back is shown (Yale range 3 to 10)', lever.device.attrs.wrongCodeLimit == 10)
report(lever, 4, 5)
check('YRL216: sound 1 read back is high', lever.device.attrs.audio == 'high')
report(lever, 1, 2)
check('YRL216: sound 2 read back is low', lever.device.attrs.audio == 'low')
report(lever, 1, 1)
save(lever, [cfgWrongCodeLimit: 10, cfgSound: 'silent', dpsMode: 'on', cfgEcoMode: 'on', cfgAutoRelock: 'on', cfgAutoRelockTime: 30])
check("YRL216: wrong-code limit 10, sound silent (3) and auto-relock on written (${sets(lever)})", sets(lever) == [4: 10, 1: 3, 2: 255])
check('YRL216: door sensor and eco mode never read or written', params(lever, 'configurationGet').intersect([19, 21]).isEmpty())
readBack(lever, [4: 10, 1: 3, 2: 255])
save(lever, [cfgAutoRelockTime: 200, cfgWrongCodeLockout: 150])
check('YRL216: auto-relock 200 s and lockout 150 s (over 127) not written', sets(lever).isEmpty())
save(lever, [cfgAutoRelockTime: 127, cfgWrongCodeLockout: 127])
check('YRL216: auto-relock 127 s and lockout 127 s written', sets(lever) == [3: 127, 7: 127])
lever.sent.clear(); lever.setSound('low'); lever.advance(120)
check('YRL216: setSound low (no such level) not sent', sets(lever).isEmpty())
lever.sent.clear(); lever.setOperatingMode('vacation'); lever.advance(120)
check('YRL216: setOperatingMode vacation sent', sets(lever) == [8: 1])
check('YRL216: no code written by any of this', codeWrites(lever).isEmpty())

def sl = load('4', '2048', [lockCodes: CODES])
sl.configure(); sl.advance(120)
readBack(sl, [1: 3, 2: 0, 3: 30, 4: 5, 7: 60, 8: 0])
check('Assure SL: sound 3 read back is silent', sl.device.attrs.audio == 'silent')
save(sl, [cfgWrongCodeLockout: 90, cfgOneTouch: 'on', dpsMode: 'on', cfgEcoMode: 'on', cfgWrongCodeLimit: 3])
check("Assure SL: only the wrong-code limit written (${sets(sl)})", sets(sl) == [4: 3])
check('Assure SL: one-touch locking, door sensor and eco mode never read or written', configCmds(sl).every { !((it.parameterNumber as int) in [11, 19, 21]) })
sl.sent.clear(); sl.setAutoRelock('enabled', 5); sl.advance(120)
check('Assure SL: setAutoRelock 5 s (under 10) not sent', sets(sl).isEmpty())
sl.sent.clear(); sl.setAutoRelock('enabled', 10); sl.advance(120)
check('Assure SL: setAutoRelock on, 10 s sent', sets(sl) == [2: 255, 3: 10])

def nt = load('32769', '2816', [lockCodes: CODES])
nt.configure(); nt.advance(120)
readBack(nt, [1: 1, 2: 0, 3: 30, 4: 5, 7: 60, 8: 0, 11: 0, 19: 0, 21: 0])
save(nt, [cfgWrongCodeLimit: 10])
check('nexTouch: wrong-code limit 10 (over 7) still not written', sets(nt).isEmpty())
save(nt, [cfgWrongCodeLimit: 7, dpsMode: 'on', cfgAutoRelockTime: 200])
check("nexTouch: limit 7, door sensor on and auto-relock 200 s written as before (${sets(nt)})", sets(nt) == [4: 7, 19: 255, 3: 200])

// --- Codes on a first-generation lock: set and delete still work, with codeLength missing ---
def lc = load('32779', '3840', [lockCodes: CODES])
lc.setCode(3, '12345678', 'Fake Three'); lc.advance(10)
def setCmd = codeWrites(lc).find { it.userIdentifier == 3 }
check('YRL216: setCode sends a User Code Set for slot 3', setCmd != null && setCmd.userIdStatus == 1)
check('YRL216: codeLength set before setCode', lc.device.attrs.codeLength == 8)
lc.zwaveEvent(zw('usercodev1.UserCodeReport', [userIdentifier: 3, userIdStatus: 1, userCode: '12345678']))
def lcCodes = new JsonSlurper().parseText(lc.device.attrs.lockCodes)
check('YRL216: confirmed code added, existing codes kept', lcCodes.keySet() == ['1', '2', '3'] as Set && lcCodes['3'].name == 'Fake Three')
lc.sent.clear(); lc.advance(60)
lc.deleteCode(3); lc.advance(10)
check('YRL216: deleteCode sends a clear for slot 3 only', codeWrites(lc).collect { [it.userIdentifier, it.userIdStatus] } == [[3, 0]])
check('YRL216: no PIN in any log line', !lc.logged.any { it.contains('12345678') })

// --- Debug and trace logging on: no PIN in any log line or descriptionText ---
def dbg = load('32779', '3840', [lockCodes: CODES])
dbg.settings.debugEnable = true; dbg.settings.traceEnable = true
dbg.zwave.metaClass.parse = { String s, Map v -> zw('usercodev1.UserCodeReport', [userIdentifier: 2, userIdStatus: 1, userCode: '1111']) }
dbg.parse('zw device: 05, command: 6303, payload: 02 01 31 31 31 31')
dbg.setCode(4, '98765432', 'Fake Four'); dbg.advance(100)
dbg.zwaveEvent(zw('usercodev1.UserCodeReport', [userIdentifier: 4, userIdStatus: 1, userCode: '98765432']))
dbg.zwaveEvent(zw('notificationv3.NotificationReport', [notificationType: 6, event: 6, v1AlarmType: 19, v1AlarmLevel: 4, eventParameter: [0x63, 0x03, 4, 1, 0x39]]))
check('debug and trace on: no PIN in any log line', !dbg.logged.any { it.contains('1111') || it.contains('98765432') })
check('debug and trace on: no PIN in any descriptionText', !dbg.events.any { "${it.descriptionText}".contains('1111') || "${it.descriptionText}".contains('98765432') })

// --- Switched from another driver: lockCodes unset, or encrypted ---
def un = load('4', '2048', [:])
un.configure(); un.advance(30)
un.zwaveEvent(zw('usercodev1.UsersNumberReport', [supportedUsers: 3]))
[1, 2, 3].each { s -> un.advance(3); un.zwaveEvent(zw('usercodev1.UserCodeReport', [userIdentifier: s, userIdStatus: s == 2 ? 0 : 1, userCode: s == 2 ? '' : '**********'])) }
un.advance(200)
check('lockCodes unset: no code written or deleted', codeWrites(un).isEmpty())
check('lockCodes unset: rebuilt from the lock (occupied slots 1 and 3)', new JsonSlurper().parseText(un.device.attrs.lockCodes ?: '{}').keySet() == ['1', '3'] as Set)
def en = load('32779', '3840', [lockCodes: 'enc:' + CODES])
en.updated(); en.advance(120)
check('encrypted lockCodes: no code written or deleted', codeWrites(en).isEmpty())
check('encrypted lockCodes: same codes', new JsonSlurper().parseText(en.device.attrs.lockCodes) == new JsonSlurper().parseText(CODES))

// --- Product type as Hubitat might store it: empty is the generic behaviour ---
[['', [1, 2, 3, 4, 7, 8, 11, 19, 21]], ['0x800B', [1, 2, 3, 4, 7, 8, 11]], ['800B', [1, 2, 3, 4, 7, 8, 11]], ['0004', [1, 2, 3, 4, 7, 8]]].each { prod, expected ->
    def d = load(prod, '3840', [lockCodes: CODES]); d.configure(); d.advance(120)
    check("deviceType '${prod}': asks ${expected}", params(d, 'configurationGet') == (expected as Set))
}

// --- codeLength 0 from another driver ---
def z = load('32779', '3840', [lockCodes: CODES, codeLength: '0'])
z.configure()
check('codeLength "0" from another driver becomes 8', z.device.attrs.codeLength == 8)

println(fails == 0 ? 'ALL PASS' : "${fails} FAILED")
System.exit(fails == 0 ? 0 : 1)
