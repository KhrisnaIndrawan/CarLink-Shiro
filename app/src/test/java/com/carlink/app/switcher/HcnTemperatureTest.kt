package com.carlink.app.switcher

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class HcnTemperatureTest {
    @Test fun keepTheUnitSentByTheCar() {
        assertEquals("41 °F", hcnTemperature("41℉"))
        assertEquals("31 °C", hcnTemperature(" 31℃ "))
        assertEquals("-5,5 °C", hcnTemperature("−5,5 °C"))
        assertEquals("90.5 °F", hcnTemperature("90.5 ° F"))
    }

    @Test fun missingValuesMalformedExtrasAndInvalidReadingsRemainHidden() {
        listOf(null, "", "  ", "25", "--℃", "outside 25°C", "255℃", "999℉", "4\n5 °C", " ".repeat(50) + "30℃")
            .forEach { assertNull(it, hcnTemperature(it)) }
    }
}
