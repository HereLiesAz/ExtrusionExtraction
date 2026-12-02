package com.hereliesaz.extrusionextraction.desktop

import kotlin.test.Test
import kotlin.test.assertEquals

class WorkerJvmArgsTest {
    @Test fun `a dev run forwards the Compose resources directory to the worker`() {
        val parent = listOf(
            "-Dcompose.application.resources.dir=/build/compose/app-resources/linux-x64",
            "-Dcompose.application.configure.swing.globals=true",
            "-agentlib:jdwp=transport=dt_socket,server=y,suspend=n,address=*:5005",
            "-Xmx3g", "-Dfile.encoding=UTF-8")
        assertEquals(listOf("-Dcompose.application.resources.dir=/build/compose/app-resources/linux-x64", "-Xmx3g"),
            workerJvmArgs(parent) { null })
    }

    @Test fun `a programmatic property is forwarded when it is not on the command line`() {
        assertEquals(listOf("-Djava.library.path=/natives"),
            workerJvmArgs(emptyList()) { if (it == "java.library.path") "/natives" else null })
    }

    @Test fun `the command line wins over the property and values keep their equals signs`() {
        assertEquals(listOf("-Dcompose.application.resources.dir=/a=b"),
            workerJvmArgs(listOf("-Dcompose.application.resources.dir=/a=b")) { if (it == "compose.application.resources.dir") "/other" else null })
    }

    @Test fun `nothing to forward yields nothing`() {
        assertEquals(emptyList(), workerJvmArgs(listOf("-Dsun.java2d.opengl=true", "-XX:+UseG1GC")) { null })
    }
}
