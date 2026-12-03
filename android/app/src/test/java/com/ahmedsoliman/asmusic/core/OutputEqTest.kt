package com.ahmedsoliman.asmusic.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import com.ahmedsoliman.asmusic.core.OutputEq.Output

class OutputEqTest {
    @Test fun carBeatsBluetoothBeatsWired() {
        assertEquals(Output.CAR, OutputEq.output(car = true, bluetooth = true, wired = true))
        assertEquals(Output.BLUETOOTH, OutputEq.output(car = false, bluetooth = true, wired = true))
        assertEquals(Output.WIRED, OutputEq.output(car = false, bluetooth = false, wired = true))
        assertEquals(Output.SPEAKER, OutputEq.output(car = false, bluetooth = false, wired = false))
    }

    @Test fun picks() {
        assertEquals("BASS", OutputEq.pick(Output.CAR, "BASS", "BT_BUDS", ""))
        assertEquals("BT_BUDS", OutputEq.pick(Output.CAR, "", "BT_BUDS", ""))
        assertNull(OutputEq.pick(Output.CAR, "", "", "VOCAL"))
        assertEquals("VOCAL", OutputEq.pick(Output.WIRED, "", "", "VOCAL"))
        assertNull(OutputEq.pick(Output.SPEAKER, "BASS", "BT_BUDS", "VOCAL"))
    }
}
