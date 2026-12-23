package org.sonora.android.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.sonora.android.R
import org.sonora.android.ui.recap.monthToShow
import org.sonora.android.widget.Widgets
import java.time.LocalDate

class MonthToShowTest {
    private val months = listOf("2027-01", "2026-12")

    @Test fun theMonthJustEndedStaysForAWeek() {
        assertEquals("2026-12", monthToShow(LocalDate.of(2027, 1, 3), months))
        assertEquals("2027-01", monthToShow(LocalDate.of(2027, 1, 8), months))
    }

    @Test fun withoutThisMonthTheLatestOne() {
        assertEquals("2027-01", monthToShow(LocalDate.of(2027, 3, 20), months))
        assertNull(monthToShow(LocalDate.of(2027, 3, 20), emptyList()))
    }

    @Test fun widgetLayoutFollowsItsSize() {
        assertEquals(R.layout.widget_player_small, Widgets.layoutFor(120, 120))
        assertEquals(R.layout.widget_player_wide, Widgets.layoutFor(300, 60))
        assertEquals(R.layout.widget_player_large, Widgets.layoutFor(300, 140))
        assertEquals(R.layout.widget_player_wide, Widgets.layoutFor(0, 0))
        // With big fonts the large layout needs more height than its default.
        assertEquals(120, Widgets.largeHeight(1f))
        assertEquals(R.layout.widget_player_wide, Widgets.layoutFor(300, 140, Widgets.largeHeight(2f)))
    }
}
