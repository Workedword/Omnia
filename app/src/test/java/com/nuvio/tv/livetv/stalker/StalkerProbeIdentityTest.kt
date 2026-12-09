package com.nuvio.tv.livetv.stalker

import com.nuvio.stalker.StalkerConfig
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * The probe may reuse a cached authenticated session only for the exact same identity. The
 * model is excluded because that is what the probe reports; every other input is authentication
 * material and must match.
 */
class StalkerProbeIdentityTest {

    @Test
    fun `an edited serial does not reuse the cached probe session`() {
        assertFalse(
            StalkerGateway.sameProbeIdentity(
                config(),
                config().copy(serialNumber = "SN-EDITED"),
            )
        )
    }

    @Test
    fun `every non-model authentication input must match`() {
        val base = config()
        val edits = listOf(
            "portal" to base.copy(portalUrl = "https://other.example/c/"),
            "mac" to base.copy(mac = "00:1A:79:AA:BB:CD"),
            "username" to base.copy(username = "other-user"),
            "password" to base.copy(password = "other-password"),
            "serial" to base.copy(serialNumber = "other-serial"),
            "device id" to base.copy(deviceId = "other-device"),
            "device id 2" to base.copy(deviceId2 = "other-device-2"),
            "signature" to base.copy(signature = "other-signature"),
            "timezone" to base.copy(timezone = "UTC"),
            "language" to base.copy(language = "de"),
        )

        edits.forEach { (field, edited) ->
            assertFalse(
                StalkerGateway.sameProbeIdentity(base, edited),
                "$field must invalidate the cached probe session",
            )
        }
    }

    @Test
    fun `the model alone does not invalidate the cached session`() {
        assertTrue(
            StalkerGateway.sameProbeIdentity(
                config(),
                config().copy(magModel = "MAG322"),
            )
        )
    }

    @Test
    fun `portal trailing slash and mac punctuation are normalised`() {
        assertTrue(
            StalkerGateway.sameProbeIdentity(
                config(),
                config().copy(
                    portalUrl = "https://portal.example/c",
                    mac = "00-1a-79-aa-bb-cc",
                ),
            )
        )
    }

    private fun config() = StalkerConfig(
        portalUrl = "https://portal.example/c/",
        mac = "00:1A:79:AA:BB:CC",
        username = "user",
        password = "password",
        serialNumber = "SN-123",
        deviceId = "DEVICE-1",
        deviceId2 = "DEVICE-2",
        signature = "SIGNATURE",
        timezone = "Europe/London",
        language = "en",
        magModel = "MAG254",
    )
}
