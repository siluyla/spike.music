package dev.lsm.spike.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class ServerStoreParsingTest {
    @Test
    fun retainsValidEntriesWhenAnotherEntryIsInvalid() {
        val result = ServerStore.parseServerList(
            """[{"id":"ok","name":"Local","host":"music.local","port":3000,"secure":false,"timeout":10,"secret":""},{"id":"bad","name":"Bad","host":"bad host","port":3000,"secure":false,"timeout":10,"secret":""}]"""
        )

        assertEquals(1, result.servers.size)
        assertEquals("ok", result.servers.single().id)
        assertNotNull(result.error)
    }

    @Test
    fun malformedJsonProducesErrorWithoutDiscardingTheInput() {
        val raw = """[{"id":"unfinished"}"""

        val result = ServerStore.parseServerList(raw)

        assertEquals(emptyList<Server>(), result.servers)
        assertNotNull(result.error)
        assertEquals("Server ID cannot be empty.", ServerStore.validationError(
            Server("", "", "", 0, false, 0, "")
        ))
    }

    @Test
    fun acceptsValidIpv6AndRejectsInvalidTimeouts() {
        assertNull(ServerStore.validationError(Server("id", "Local", "2001:db8::1", 443, true, 10, "")))
        assertNull(ServerStore.validationError(Server("id", "Local", "music.example.local", 443, true, 10, "")))
        assertNotNull(ServerStore.validationError(Server("id", "Local", "::::", 443, true, 10, "")))
        assertNotNull(ServerStore.validationError(Server("id", "Local", "host", 443, true, 61, "")))
    }
}
