package dev.codexremote.app.ssh

import org.junit.Assert.*
import org.junit.Test
import kotlinx.serialization.json.*

class ServerOutputTest {
    @Test fun shellBannerDoesNotPreventNextResponse() {
        val lines = listOf("non-network local connections being added to access control list", "", "[]", "{broken", "{\"id\":1,\"result\":{\"codexHome\":\"/home/kl/.codex\"}}")
        val responses = lines.mapNotNull(::parseServerLine)
        assertEquals(1, responses.size)
        assertEquals("/home/kl/.codex", responses.single().getValue("result").jsonObject.getValue("codexHome").jsonPrimitive.content)
    }
}
