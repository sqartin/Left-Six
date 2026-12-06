package com.pacenote.core

import com.pacenote.core.net.Address
import com.pacenote.core.net.LinkHost
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class AddressTest {

    @Test
    fun `a bare host uses the game's usual port`() {
        assertEquals(Address("192.168.1.20", LinkHost.DEFAULT_PORT), Address.parse("192.168.1.20"))
    }

    @Test
    fun `a port can follow the host after a colon`() {
        assertEquals(Address("192.168.1.20", 5000), Address.parse("192.168.1.20:5000"))
    }

    @Test
    fun `stray spaces from a phone keyboard are ignored`() {
        assertEquals(Address("10.0.0.7", 47801), Address.parse("  10.0.0.7 : 47801 "))
    }

    @Test
    fun `nothing typed is not an address`() {
        assertNull(Address.parse(""))
        assertNull(Address.parse("   "))
        assertNull(Address.parse(":5000"))
    }

    @Test
    fun `a port that is not a usable number is rejected`() {
        assertNull(Address.parse("10.0.0.7:abc"))
        assertNull(Address.parse("10.0.0.7:0"))
        assertNull(Address.parse("10.0.0.7:70000"))
        assertNull(Address.parse("10.0.0.7:"))
    }

    @Test
    fun `an address reads back without the usual port, and with an unusual one`() {
        assertEquals("192.168.1.20", Address("192.168.1.20", LinkHost.DEFAULT_PORT).toString())
        assertEquals("192.168.1.20:5000", Address("192.168.1.20", 5000).toString())
    }
}
