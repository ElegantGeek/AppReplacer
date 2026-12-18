package com.appreplacer.app

import android.os.Parcel
import com.tencent.mm.plugin.appbrand.launching.params.LaunchParcel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class WeChatParcelTest {
    @Test
    fun launchParcelRoundTripsThroughParcel() {
        val parcel = Parcel.obtain()
        try {
            val original = LaunchParcel("gh_698d67496302@app", "wxdb3c0e388702f785", "pages/index/index")
            original.writeToParcel(parcel, 0)
            parcel.setDataPosition(0)
            val restored = LaunchParcel.CREATOR.createFromParcel(parcel)
            assertNotNull(restored)
        } finally {
            parcel.recycle()
        }
    }

    @Test
    fun rawIdAndPlainSchemeParsing() {
        assertEquals("gh_698d67496302", MiniPrograms.rawWechatTarget("gh_698d67496302")?.userName)
        assertEquals("pages/index/index", MiniPrograms.rawWechatTarget("gh_698d67496302@pages/index/index")?.path)
        assertEquals(
            "weixin://dl/business/?appid=wxdb3c0e388702f785&path=pages%2Findex%2Findex&env_version=release",
            MiniPrograms.wechatPlainScheme("gh_698d67496302@pages/index/index", "wxdb3c0e388702f785")
        )
    }
}
