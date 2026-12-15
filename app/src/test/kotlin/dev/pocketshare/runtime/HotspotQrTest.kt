package dev.pocketshare.runtime

import org.junit.Assert.assertEquals
import org.junit.Test

class HotspotQrTest {
    @Test
    fun buildsWpaPayloadWithSsidAndPassword() {
        assertEquals(
            "WIFI:T:WPA;S:Pocket Share;P:secret123;;",
            wifiQrPayload("Pocket Share", "secret123"),
        )
    }

    @Test
    fun escapesReservedCharactersInSsidAndPassword() {
        assertEquals(
            "WIFI:T:WPA;S:My\\;Net\\:1\\\\;P:p\\,a\\\"ss;;",
            wifiQrPayload("My;Net:1\\", "p,a\"ss"),
        )
    }

    @Test
    fun buildsOpenPayloadWithoutPassword() {
        assertEquals("WIFI:T:nopass;S:Pocket Share;;", wifiQrPayload("Pocket Share", null))
    }
}
