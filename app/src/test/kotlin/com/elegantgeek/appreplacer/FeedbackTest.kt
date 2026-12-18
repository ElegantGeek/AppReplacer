package com.elegantgeek.appreplacer

import android.view.View
import android.view.ViewGroup
import android.webkit.WebView
import org.junit.Assert.assertNotNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w411dp-h891dp-xxhdpi")
class FeedbackTest {

    @Test
    fun feedbackPageUsesSystemWebView() {
        val activity = Robolectric.buildActivity(FeedbackActivity::class.java).setup().get()
        val web = findWebView(activity.window.decorView)
        assertNotNull("反馈页必须在应用内承载 WebView", web)
    }

    private fun findWebView(view: View): WebView? {
        if (view is WebView) return view
        if (view is ViewGroup) {
            for (i in 0 until view.childCount) {
                findWebView(view.getChildAt(i))?.let { return it }
            }
        }
        return null
    }
}
