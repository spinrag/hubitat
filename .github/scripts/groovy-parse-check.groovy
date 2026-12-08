// Compile-checks Hubitat app/driver sources:
//   groovy .github/scripts/groovy-parse-check.groovy <file>...
//
// Each file is compiled as a plain Groovy script up to class generation (no
// class files written). Hubitat's DSL (definition, metadata, preferences,
// mappings, input, ...) is just method calls on the script, which resolve at
// run time. Hub-only classes a file names (hubitat.*, com.hubitat.*, such as a
// driver's zwaveEvent(hubitat.zwave.commands...) parameter types) get an empty
// stub class, compiled with the file.
import org.codehaus.groovy.control.CompilationFailedException
import org.codehaus.groovy.control.CompilationUnit
import org.codehaus.groovy.control.Phases

if (!args) { println 'FAIL no files given'; System.exit(1) }
int failures = 0
args.each { path ->
    def unit = new CompilationUnit()
    File file = new File(path)
    unit.addSource(file)
    // hubitat.device.Protocol.ZWAVE -> class hubitat.device.Protocol
    Set classes = (file.text =~ /\b((?:com\.)?hubitat(?:\.[a-z]\w*)*\.[A-Z]\w*)/).collect { it[1] } as Set
    classes.each { String fqn ->
        int dot = fqn.lastIndexOf('.')
        unit.addSource("${fqn}.groovy", "package ${fqn.substring(0, dot)}\nclass ${fqn.substring(dot + 1)} { ${fqn.substring(dot + 1)}(Object... a) {} }\n")
    }
    try {
        unit.compile(Phases.CLASS_GENERATION)
        println "OK   ${path}"
    } catch (CompilationFailedException e) {
        failures++
        println "FAIL ${path}\n${e.message}"
    }
}
System.exit(failures ? 1 : 0)
