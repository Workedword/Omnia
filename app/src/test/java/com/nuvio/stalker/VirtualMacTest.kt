package com.nuvio.stalker

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class VirtualMacTest {
    @Test
    fun `generates an uppercase colon mac with the stalker prefix`() {
        val mac = VirtualMac.generate()

        assertEquals(VirtualMac.PREFIX, mac.substring(0, VirtualMac.PREFIX.length))
        assertTrue(mac, Regex("^00:1A:79(:[0-9A-F]{2}){3}$").matches(mac))
    }

    @Test
    fun `two generations differ`() {
        assertNotEquals(VirtualMac.generate(), VirtualMac.generate())
    }
}
