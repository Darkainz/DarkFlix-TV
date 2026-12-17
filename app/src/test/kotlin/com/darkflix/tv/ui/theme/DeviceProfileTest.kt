package com.darkflix.tv.ui.theme

import android.content.res.Configuration
import org.junit.Assert.assertEquals
import org.junit.Test

class DeviceProfileTest {
    private val normal = Configuration.UI_MODE_TYPE_NORMAL
    private val tv = Configuration.UI_MODE_TYPE_TELEVISION

    @Test
    fun televisionIsDecidedByUiModeWhateverTheWidth() {
        assertEquals(FormFactor.TV, formFactorOf(tv, 960))
        assertEquals(FormFactor.TV, formFactorOf(tv, 320))
    }

    @Test
    fun narrowScreensArePhones() {
        assertEquals(FormFactor.PHONE, formFactorOf(normal, 360))
        assertEquals(FormFactor.PHONE, formFactorOf(normal, 599))
    }

    @Test
    fun wideScreensAreTablets() {
        assertEquals(FormFactor.TABLET, formFactorOf(normal, 600))
        assertEquals(FormFactor.TABLET, formFactorOf(normal, 800))
        assertEquals(FormFactor.TABLET, formFactorOf(normal, 700)) // unfolded foldable
    }

    @Test
    fun otherUiModesFollowTheWidth() {
        assertEquals(FormFactor.PHONE, formFactorOf(Configuration.UI_MODE_TYPE_DESK, 400))
    }

    @Test
    fun onlyTheTvIsTv() {
        assertEquals(true, FormFactor.TV.isTv)
        assertEquals(false, FormFactor.PHONE.isTv)
        assertEquals(false, FormFactor.TABLET.isTv)
    }
}
