// Resolves every resolvable configuration of every project and of its buildscript, so that
// `--write-verification-metadata` records all of them in one pass (see docs/ARCHITECTURE.md, "Build, versions and supply chain"; with `-p dir` the path to this file is `../scripts/...`).
// Resolution is lenient: a configuration that cannot resolve is reported as SKIP rather than failing the run.
// Configurations that Gradle or a plugin creates and resolves only while a task executes (AGP's aapt2, the Compose
// Desktop JDK probe, the Node and Yarn archives) are NOT covered here; run the tasks that use them in the same invocation.
// Resolve every resolvable configuration of every project (and its buildscript) so --write-verification-metadata sees them.
gradle.projectsEvaluated {
    gradle.rootProject.allprojects.forEach { p ->
        p.tasks.register("resolveAllForVerification") {
            doLast {
                (p.configurations + p.buildscript.configurations).filter { it.isCanBeResolved }.forEach { c ->
                    try { c.incoming.artifactView { isLenient = true }.files.files; println("resolved ${p.path}:${c.name}") }
                    catch (e: Throwable) { println("SKIP ${p.path}:${c.name}: ${e.javaClass.simpleName}: ${e.message?.lineSequence()?.firstOrNull()}") }
                }
            }
        }
    }
}
