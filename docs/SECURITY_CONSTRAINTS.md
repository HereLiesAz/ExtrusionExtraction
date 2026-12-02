# Build-classpath security constraints

The root `build.gradle.kts` pins a set of build-script dependencies (`buildscript { configurations.classpath { constraints { ... } } }`)
to versions that carry fixes for published advisories. Those artifacts are not application dependencies. They are what the Android
Gradle Plugin and the other Gradle plugins load into the build JVM, so they matter to whoever runs the build, not to a shipped app.

A constraint that a plugin upgrade makes dead gives false comfort, so the pins are re-measured instead of assumed. This page records
the last measurement and how to repeat it.

## Last measurement

Measured 2026-12-02 on Gradle 9.9.3, AGP 9.5.3, Kotlin 2.4.21, JDK 21.

Probe: `scripts/plugin-classpath-probe.init.gradle.kts` asks the loaded Android Gradle Plugin's own class loader which jar serves
each class.

~~~sh
export ANDROID_HOME=/path/to/android-sdk
./gradlew --no-daemon help -q -I scripts/plugin-classpath-probe.init.gradle.kts | grep AGP-CLASSLOADER
~~~

| Class asked for | Served by | Constraint in `build.gradle.kts` | Status |
| --- | --- | --- | --- |
| `io.netty.handler.codec.http2.Http2FrameCodec` | not loadable (`ClassNotFoundException`) | netty 4.1.137.Final (six modules) | dead: AGP 9.5.3 no longer puts netty on the plugin class path |
| `org.bouncycastle.jce.provider.BouncyCastleProvider` | `bcprov-jdk18on-1.85.jar` | bcprov and bcpkix 1.85 | in effect |
| `com.google.common.collect.ImmutableList` | `guava-33.7.2-jre.jar` | guava 33.7.2-jre | in effect |
| `com.google.protobuf.Message` | `protobuf-java-3.25.5.jar` | protobuf-java 3.25.5 | in effect |
| `org.apache.commons.compress.archivers.zip.ZipFile` | `commons-compress-1.27.1.jar` | commons-compress 1.26.0 | inert: a constraint is a floor, and the resolved 1.27.1 is above it |
| `org.jdom2.Document` | `jdom2-2.0.6.1.jar` | jdom2 2.0.6.1 | in effect |
| `org.apache.commons.lang3.StringUtils` | `commons-lang3-3.18.0.jar` | commons-lang3 3.18.0 | in effect |

`jose4j` (0.9.6 in the constraints) has no probe class; `buildEnvironment` shows it resolving there instead (below).

What the plugin graph asks for, and what Gradle resolves, from `./gradlew buildEnvironment` on the root build (the "requested" column is
what a plugin in the graph declares; the "resolved" column is what the constraints force):

| Artifact | Requested by the plugin graph | Resolved |
| --- | --- | --- |
| `com.google.guava:guava` | 18.0, 32.0.1-jre, 33.3.1-jre, 33.4.0-jre | 33.7.2-jre |
| `com.google.protobuf:protobuf-java` | 3.19.3, 3.22.3 | 3.25.5 |
| `com.google.protobuf:protobuf-java-util` | 3.22.3 | 3.25.5 |
| `org.apache.commons:commons-lang3` | 3.16.0 | 3.18.0 |
| `org.bouncycastle:bcprov-jdk18on`, `bcpkix-jdk18on` | 1.80.2 | 1.85 |
| `org.jdom:jdom2` | 2.0.6 | 2.0.6.1 |
| `org.bitbucket.b_c:jose4j` | 0.9.5 | 0.9.6 |
| `org.apache.commons:commons-compress` | 1.26.0 | 1.27.1 (the constraint is only a floor) |

Reading the tables:

- Every row except netty and commons-compress is a constraint doing real work: the plugin graph requests a version with a published
  advisory and the constraint replaces it. Removing those entries would put the older version back on the build JVM's class path.
- The netty and commons-compress rows are kept on purpose. They cost nothing, and they would set the floor again if a later plugin
  version brought netty back or asked for a lower commons-compress. Delete them only together with a re-run of the probe and
  `buildEnvironment` that shows nothing regressed without them.
- An OSV batch query over the *requested* versions above returned advisories for every one of them (for example guava
  GHSA-xxph-c9ww-hj94, protobuf-java GHSA-735f-pc8j-v9w8, commons-lang3 GHSA-j288-q9x7-2f5v, jose4j GHSA-3677-xxcr-wjqv, jdom2
  GHSA-2363-cqg2-863c, bcprov GHSA-9pwp-9qqc-pr26). The *resolved* versions returned none.

## Advisory scan of the resolved build class paths

The resolved coordinates of `buildEnvironment` for the root build were scanned against the OSV database (`api.osv.dev`
`/v1/querybatch`, Maven ecosystem). The same was done for `headless` and `webApp`, below. Result for all three: 0 advisories.
The scan method was checked against the known-vulnerable versions listed above; it reports them.

This is a point-in-time result. A new advisory published tomorrow will not show up here. `.github/dependabot.yml` is the
standing mechanism; this page is not.

To repeat:

~~~sh
./gradlew --no-daemon buildEnvironment                      # root build (androidApp, shared, desktopApp)
./gradlew --no-daemon -p headless buildEnvironment
./gradlew --no-daemon -p webApp buildEnvironment
~~~

and submit each resolved `group:artifact:version` under `classpath` to OSV.

## `headless` and `webApp`

`headless/` and `webApp/` are separate Gradle builds (their own `settings.gradle.kts`). They share the version catalog and the
Maven mirror setting with the root build, but they do not apply the root `build.gradle.kts`, so the constraints above do not reach
them. They apply only the Kotlin Gradle Plugin, not AGP, so they do not pull in AGP's dependency tree (bcprov, guava, protobuf,
commons-compress, jdom2, netty and the rest). Their build-script class paths were resolved and scanned as described above and
returned 0 advisories on 2026-12-02. If a constraint ever becomes necessary there, it has to be added in that build's own
`build.gradle.kts`.

## When to re-run

- After any change to the `agp` or `kotlin` entries in `gradle/libs.versions.toml`.
- After any Dependabot update of a Gradle plugin.
- Before a release.

Update the table above with the new jar names and the date.
