package com.nuvio.tv.livetv.parental

import com.nuvio.tv.livetv.model.LiveTvSettings
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ParentalControlsHideTest {
    @Test
    fun `hiding matches the same adult names as the lock and only when it is on`() {
        val hide = LiveTvSettings(hideAdultContent = true)

        assertTrue(ParentalControls.isAdultHidden("Adult", hide))
        assertTrue(ParentalControls.isAdultHidden("18+ Movies", hide))
        assertFalse(ParentalControls.isAdultHidden("Sports", hide))
        assertFalse(ParentalControls.isAdultHidden("Adult", LiveTvSettings(hideAdultContent = false)))
    }

    @Test
    fun `hide wins over the lock when both are on`() {
        val both = LiveTvSettings(parentalPin = "1234", lockAdultContent = true, hideAdultContent = true)

        assertTrue(ParentalControls.isAdultHidden("Adult", both))
        assertFalse(ParentalControls.isLocked("adult", "Adult", both, emptySet()))
        // An explicitly locked group that is not adult-named is still gated.
        assertTrue(ParentalControls.isLocked("sports", "Sports", both, setOf("sports")))
    }
}
