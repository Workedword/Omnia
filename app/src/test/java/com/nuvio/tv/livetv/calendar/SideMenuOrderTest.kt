package com.nuvio.tv.livetv.calendar

import kotlin.test.Test
import kotlin.test.assertEquals

class SideMenuOrderTest {
    @Test fun freshInstallPutsOnDemandDirectlyBelowLiveTv() {
        val liveFamily = SideMenuPages.order("")
            .filter { it in SideMenuPages.LIVE_FAMILY && it != SideMenuPages.RECORDINGS }
        assertEquals(
            listOf(SideMenuPages.LIVE_TV, SideMenuPages.ON_DEMAND, SideMenuPages.SPORTS),
            liveFamily
        )
    }

    @Test fun savedSideMenuOrderStillWinsForExistingInstalls() {
        val saved = listOf(
            SideMenuPages.LIVE_TV,
            SideMenuPages.SPORTS,
            SideMenuPages.ON_DEMAND
        ).joinToString(",")
        val liveFamily = SideMenuPages.order(saved)
            .filter { it in SideMenuPages.LIVE_FAMILY && it != SideMenuPages.RECORDINGS }
        assertEquals(
            listOf(SideMenuPages.LIVE_TV, SideMenuPages.SPORTS, SideMenuPages.ON_DEMAND),
            liveFamily
        )
    }
}
