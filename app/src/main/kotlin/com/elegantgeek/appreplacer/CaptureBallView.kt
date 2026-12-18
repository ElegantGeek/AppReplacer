package com.elegantgeek.appreplacer

import android.content.Context

/** 抓取会话的悬浮星芒玻璃球（与底部导航球共用同一套绘制与按压反馈）。 */
internal class MarkBallView(context: Context) : StarGlassView(context) {
    var skin: Skin = Skin(true)
        set(value) {
            field = value
            night = value.night
            invalidate()
        }

    override fun preferredSizeDp(): Float = 56f
}
