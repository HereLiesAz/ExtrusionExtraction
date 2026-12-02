// Stages the licence files that must travel with every redistributed artifact into build/generated/notices:
//   LICENSE, THIRD_PARTY_NOTICES.md, licenses/*  (the Azrienoch OFL text, the Apache-2.0 text, ...)
// and, when the applying project sets `extra["noticesIncludeOrt"] = true`, ONNX Runtime's own ThirdPartyNotices.txt
// extracted from the resolved onnxruntime jar (the Android AAR ships none) as licenses/onnxruntime-ThirdPartyNotices.txt.
// Applied from desktopApp, androidApp and webApp (webApp is a separate build, hence the upward search for the repo root).
val repoRoot = generateSequence(layout.projectDirectory.asFile) { it.parentFile }
    .first { File(it, "THIRD_PARTY_NOTICES.md").isFile }
val includeOrt = extra.has("noticesIncludeOrt")
val ortJar: Provider<File>? = if (includeOrt) {
    val catalog = the<VersionCatalogsExtension>().named("libs")
    val coordinates = catalog.findLibrary("onnxruntime").get().get()
    val resolver = configurations.detachedConfiguration(dependencies.create(coordinates)).apply { isTransitive = false }
    provider { resolver.singleFile }
} else null
val stageNotices = tasks.register<Sync>("stageNotices") {
    description = "Collects LICENSE, THIRD_PARTY_NOTICES.md and licenses/ for packaging."
    into(layout.buildDirectory.dir("generated/notices"))
    from(File(repoRoot, "LICENSE"))
    from(File(repoRoot, "THIRD_PARTY_NOTICES.md"))
    from(File(repoRoot, "licenses")) { into("licenses") }
    if (ortJar != null) {
        from(ortJar.map { zipTree(it) }) {
            include("ThirdPartyNotices.txt")
            rename { "onnxruntime-ThirdPartyNotices.txt" }
            into("licenses")
        }
    }
}
extra["stageNotices"] = stageNotices
