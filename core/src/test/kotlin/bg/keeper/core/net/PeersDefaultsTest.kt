package bg.keeper.core.net

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PeersDefaultsTest {
    @Test fun defaultsAreValidAndUnique() {
        assertEquals(11, Peers.DEFAULTS.size)
        Peers.DEFAULTS.forEach { assertTrue(it, Peers.isValid(it)) }
        assertEquals(Peers.DEFAULTS, Peers.parseList(Peers.DEFAULTS.joinToString("\n")))
    }
}
