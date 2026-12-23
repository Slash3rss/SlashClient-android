package pl.slashclient.launcher

import org.junit.Assert.assertEquals
import org.junit.Test

class HeatTest {
    @Test fun `the same power from microamperes and from Samsung's milliamperes`() {
        assertEquals(6f, Heat.watts(-1_500_000, 4000), .01f)
        assertEquals(6f, Heat.watts(1500, 4000), .01f)
        assertEquals(0f, Heat.watts(Long.MIN_VALUE, 4000), 0f)
    }

    @Test fun `the processor and the graphics from Android's report`() {
        val report = """Cached temperatures:
            Temperature{mValue=99.0, mType=0, mName=CPU, mStatus=0}
            Current temperatures from HAL:
            Temperature{mValue=66.627, mType=0, mName=CPU, mStatus=0}
            Temperature{mValue=61.5, mType=1, mName=GPU, mStatus=0}
            Temperature{mValue=33.0, mType=2, mName=BATTERY, mStatus=0}
            Current cooling devices from HAL:"""
        assertEquals(66.627f to 61.5f, Heat.chips(report))
        assertEquals(40f to null, Heat.chips("Current temperatures from HAL:\nTemperature{mValue=40.0, mType=0, mName=AP, mStatus=0}"))
        assertEquals(null to null, Heat.chips("Permission Denial"))
    }

    @Test fun `warns when Android slows the game down`() {
        assertEquals(0, Heat(32f, 0, .5f, 3f, 2000).level)
        assertEquals(1, Heat(41f, 0, .5f, 3f, 2000).level)
        assertEquals(2, Heat(38f, 2, Float.NaN, 3f, 2000).level)
    }
}
