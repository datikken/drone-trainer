package com.dronetrainer

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class DetectionParserTest {
    @Test
    fun parsesDetectionWithBoxAndConfidence() {
        val result = parseDetectionLine(
            "detection: class=0 conf=0.892 box=[120.5, 45.0, 310.2, 220.1]"
        )

        assertEquals("drone", result?.className)
        assertEquals(0.892f, result?.confidence)
        assertEquals(listOf(120.5f, 45.0f, 310.2f, 220.1f), result?.box)
    }

    @Test
    fun ignoresOutputWithoutDetectionMarker() {
        assertNull(parseDetectionLine(">> no detections"))
    }

    @Test
    fun ignoresMalformedDetectionLine() {
        assertNull(parseDetectionLine("detection: class=drone conf=unknown"))
    }
}
