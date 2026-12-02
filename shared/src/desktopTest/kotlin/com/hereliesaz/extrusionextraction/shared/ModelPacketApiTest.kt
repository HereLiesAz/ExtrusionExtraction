package com.hereliesaz.extrusionextraction.shared

import kotlin.test.*

/** The trust mode of a packet read must be chosen by the caller, never defaulted. */
class ModelPacketApiTest {
    @Test fun readModelPacketHasNoDefaultForExternal() {
        val file=Class.forName("com.hereliesaz.extrusionextraction.shared.ModelPacketKt")
        // Kotlin compiles a default argument into a synthetic readModelPacket$default method.
        assertTrue(file.declaredMethods.none { it.name=="readModelPacket\$default" },
            "readModelPacket has a default argument; the unvalidated mode must be an explicit choice")
        assertEquals(3,file.declaredMethods.single { it.name=="readModelPacket" }.parameterCount)
    }
}
