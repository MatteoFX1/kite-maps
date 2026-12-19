package app.kite.core

import kotlinx.coroutines.runBlocking
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class DemoOfflineTests {
    @AfterTest fun reset() { Http.demoOffline = false }

    @Test fun offByDefault() {
        // Only a "-demo …+offline" screenshot run turns it on; the app itself never does.
        assertFalse(Http.demoOffline)
    }

    @Test fun requestsFailAtOnceWhenOn() = runBlocking {
        Http.demoOffline = true
        val started = System.currentTimeMillis()
        assertFailsWith<OfflineForDemo> { Http.get("https://example.invalid/") }
        assertNull(Http.getOrNull("https://example.invalid/"))
        assertTrue(System.currentTimeMillis() - started < 1000, "no waiting for a timeout")
        // The message is one Kite's own offline check recognises.
        assertTrue(OfflineForDemo().message!!.lowercase().let { "offline" in it && "not connected" in it })
    }
}
