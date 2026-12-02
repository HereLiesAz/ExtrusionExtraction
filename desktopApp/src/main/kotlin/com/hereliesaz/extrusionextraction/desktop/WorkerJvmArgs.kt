package com.hereliesaz.extrusionextraction.desktop

/**
 * System properties a development ("run") JVM carries on its own command line and that a child worker JVM needs too.
 * The Compose Gradle `run` task launches the app with `-Dcompose.application.resources.dir=...` (where the packaged
 * SkinTokens natives live) and `-Dcompose.application.configure.swing.globals=true`; a worker started with only
 * `-cp` loses them, so `SkinTokensEngine` falls back to `System.loadLibrary` and reports the native runtime missing.
 * An installed (jpackage) build is launched through its launcher and needs none of this.
 */
private val FORWARDED_PROPERTIES = setOf(
    "compose.application.resources.dir",
    "java.library.path",
    "jna.library.path",
)

/**
 * The `-D` and `-Xmx` style arguments to put before `-cp` when launching a worker JVM.
 * [inputArguments] is `ManagementFactory.getRuntimeMXBean().inputArguments` of the parent. Only whitelisted
 * `-Dname=value` properties are forwarded, plus an explicit `-Xmx`; everything else (agent flags, debugger ports,
 * remote debug `-agentlib`) is deliberately not copied into the child.
 */
internal fun workerJvmArgs(
    inputArguments: List<String> = java.lang.management.ManagementFactory.getRuntimeMXBean().inputArguments,
    properties: (String) -> String? = System::getProperty,
): List<String> {
    val forwarded = linkedMapOf<String, String>()
    for (arg in inputArguments) {
        if (!arg.startsWith("-D")) continue
        val name = arg.substring(2).substringBefore('=')
        if (name in FORWARDED_PROPERTIES) forwarded[name] = arg.substringAfter('=', "")
    }
    // A property set programmatically (not on the command line) is still the parent's truth.
    for (name in FORWARDED_PROPERTIES) if (name !in forwarded) properties(name)?.let { forwarded[name] = it }
    val args = forwarded.map { (name, value) -> "-D$name=$value" }.toMutableList()
    inputArguments.lastOrNull { it.startsWith("-Xmx") }?.let(args::add)
    return args
}
