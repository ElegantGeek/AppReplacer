package com.appreplacer.app

import android.content.Context
import android.graphics.Color
import android.graphics.Rect
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.animation.PathInterpolator
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import kotlin.math.min

/**
 * 抓取浮层的共享卡片外观。
 *
 * 尺寸、居中位置、玻璃、卡头和入场动画都照 App 规则页的智能卡片；
 * 这里只做 View 构造与动画，不持有抓取会话状态。
 */
internal object CaptureCardUi {

    const val START_SCALE = 0.14f
    private const val CARD_RADIUS_DP = 28f
    private const val CARD_ELEVATION_DP = 6f
    private const val ANIM_MS = 420L
    private const val SUBTITLE_TAG = "capture_card_subtitle"

    fun theme(ctx: Context): Skin = Skin(nightOf(ctx, "auto"))

    /**
     * 规则页 smartCardSize()：
     * width = min(89vw, 420dp, (可用高度 - 190dp) * 1285/1660)
     * height = width / (1285/1660)
     */
    fun size(ctx: Context, stageW: Int, stageH: Int): Pair<Int, Int> {
        val aspect = 1285f / 1660f
        val byWidth = stageW.toFloat() * 0.89f
        val byLimit = dp(ctx, 420f).toFloat()
        val byHeight = (stageH.toFloat() - dp(ctx, 190f).toFloat()) * aspect
        val width = min(byWidth, min(byLimit, byHeight)).toInt().coerceAtLeast(1)
        val height = (width / aspect).toInt().coerceAtLeast(1)
        return width to height
    }

    fun panel(ctx: Context, skin: Skin): GlassPanel =
        GlassPanel(ctx, CARD_RADIUS_DP, CARD_ELEVATION_DP).apply {
            this.skin = skin
            isClickable = true
            isFocusable = false
            // 卡片必须自己吃掉点击，不能穿透到 scrim / pick 层。
            setOnClickListener { }
        }

    fun content(ctx: Context): LinearLayout = LinearLayout(ctx).apply {
        orientation = LinearLayout.VERTICAL
        // 与规则页卡片正文一致。
        setPadding(dp(ctx, 22f), dp(ctx, 18f), dp(ctx, 22f), dp(ctx, 22f))
        isClickable = true
        isFocusable = false
    }

    /** 卡头：绿色状态点 + 17sp 粗标题 + 11.5sp 副标题 + 30dp 玻璃关闭球。 */
    fun header(
        ctx: Context,
        skin: Skin,
        title: String,
        subtitle: String?,
        onClose: () -> Unit
    ): View {
        val wrap = FrameLayout(ctx)
        val row = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, 0, dp(ctx, 40f), 0)
        }
        row.addView(dot(ctx, skin.accent), LinearLayout.LayoutParams(dp(ctx, 9f), dp(ctx, 9f)).apply {
            rightMargin = dp(ctx, 10f)
        })
        val titles = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
        titles.addView(TextView(ctx).apply {
            text = title
            setTextSize(17f)
            setTextColor(skin.ink)
            typeface = Typeface.DEFAULT_BOLD
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        })
        if (!subtitle.isNullOrEmpty()) {
            titles.addView(TextView(ctx).apply {
                text = subtitle
                setTextSize(11.5f)
                setTextColor(skin.soft)
                setPadding(0, dp(ctx, 3f), 0, 0)
                maxLines = 2
                ellipsize = TextUtils.TruncateAt.END
                tag = SUBTITLE_TAG
            })
        }
        row.addView(titles, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        wrap.addView(row, FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT
        ))
        wrap.addView(
            GlassCloseButton(ctx, skin, onClose),
            FrameLayout.LayoutParams(dp(ctx, 30f), dp(ctx, 30f), Gravity.TOP or Gravity.END)
        )
        return wrap
    }

    fun subtitleOf(header: View): TextView? = header.findViewWithTag(SUBTITLE_TAG)

    /** 规则页同款压暗舞台；点空白关闭卡片。 */
    fun stage(ctx: Context, skin: Skin, onDismiss: () -> Unit): FrameLayout =
        FrameLayout(ctx).apply {
            setBackgroundColor(if (skin.night) 0xE6000000.toInt() else 0x99000000.toInt())
            isClickable = true
            isFocusable = false
            setOnClickListener { onDismiss() }
        }

    fun paragraph(ctx: Context, skin: Skin, text: String): TextView = TextView(ctx).apply {
        this.text = text
        setTextSize(12.5f)
        setTextColor(skin.soft)
        setLineSpacing(0f, 1.12f)
        setPadding(0, dp(ctx, 2f), 0, dp(ctx, 4f))
    }

    fun sectionLabel(ctx: Context, skin: Skin, text: String): TextView = TextView(ctx).apply {
        this.text = text
        setTextSize(11.5f)
        setTextColor(skin.soft)
        letterSpacing = 0.12f
        setPadding(0, dp(ctx, 13f), 0, dp(ctx, 5f))
    }

    fun emptyRow(ctx: Context, skin: Skin, text: String): TextView = TextView(ctx).apply {
        this.text = text
        setTextSize(12f)
        setTextColor(skin.faint)
        setPadding(dp(ctx, 6f), dp(ctx, 8f), dp(ctx, 6f), dp(ctx, 8f))
    }

    /** 成果行：左侧状态点、标题、右侧/摘要。 */
    fun resultRow(
        ctx: Context,
        skin: Skin,
        title: String,
        detail: String,
        active: Boolean = true
    ): View {
        val row = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(ctx, 4f), dp(ctx, 7f), dp(ctx, 4f), dp(ctx, 7f))
            minimumHeight = dp(ctx, 34f)
            isClickable = false
        }
        row.addView(dot(ctx, if (active) skin.accent else skin.faint), LinearLayout.LayoutParams(
            dp(ctx, 7f), dp(ctx, 7f)
        ).apply { rightMargin = dp(ctx, 9f) })
        row.addView(TextView(ctx).apply {
            text = title
            setTextSize(12.5f)
            setTextColor(if (active) skin.ink else skin.soft)
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        if (detail.isNotBlank()) {
            row.addView(TextView(ctx).apply {
                text = detail
                setTextSize(10.5f)
                setTextColor(skin.faint)
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
                setPadding(dp(ctx, 8f), 0, 0, 0)
            }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        }
        return row
    }

    /** 控件信息行：小标签 + 可换行的值，供节点详情卡使用。 */
    fun infoRow(ctx: Context, skin: Skin, label: String, value: String): View {
        val row = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(ctx, 4f), dp(ctx, 7f), dp(ctx, 4f), dp(ctx, 7f))
            isClickable = false
        }
        row.addView(TextView(ctx).apply {
            text = label
            setTextSize(10.5f)
            setTextColor(skin.faint)
            letterSpacing = 0.06f
        })
        row.addView(TextView(ctx).apply {
            text = value.ifBlank { "—" }
            setTextSize(12.5f)
            setTextColor(skin.ink)
            maxLines = 4
            ellipsize = TextUtils.TruncateAt.END
            setPadding(0, dp(ctx, 3f), 0, 0)
        })
        return row
    }

    fun primaryButton(ctx: Context, skin: Skin, text: String, onClick: () -> Unit): TextView =
        AccentButton(ctx).apply {
            this.skin = skin
            this.text = text
            setTextSize(14f)
            isClickable = true
            setOnClickListener { onClick() }
        }

    fun secondaryButton(ctx: Context, skin: Skin, text: String, onClick: () -> Unit): TextView =
        TextView(ctx).apply {
            this.text = text
            gravity = Gravity.CENTER
            setTextSize(13f)
            setTextColor(skin.soft)
            typeface = Typeface.DEFAULT_BOLD
            setPadding(dp(ctx, 10f), 0, dp(ctx, 10f), 0)
            background = GradientDrawable().apply {
                cornerRadius = dp(ctx, 23f).toFloat()
                setColor(if (skin.night) 0x1CFFFFFF else 0x0E000000)
            }
            isClickable = true
            setOnClickListener { onClick() }
        }

    fun rowBackground(ctx: Context, skin: Skin, selected: Boolean): GradientDrawable =
        GradientDrawable().apply {
            cornerRadius = dp(ctx, 13f).toFloat()
            setColor(
                if (selected) withAlpha(skin.accent, if (skin.night) 0.22f else 0.14f)
                else Color.TRANSPARENT
            )
        }

    fun markLabel(mark: Mark): String =
        mark.text.trim().ifEmpty {
            mark.note.trim().ifEmpty {
                mark.selector?.viewId?.trim().orEmpty().ifEmpty { "节点标记" }
            }
        }

    fun markKindLabel(mark: Mark): String = when (mark.normalizedMarkKind()) {
        Mark.KIND_NODE -> "节点"
        Mark.KIND_BOTH -> "文字+节点"
        else -> "文字"
    }

    fun dp(ctx: Context, value: Float): Int = (value * ctx.resources.displayMetrics.density).toInt()

    /**
     * 球→卡入场：卡片按最终居中位置 add 后，pivot 取卡片中心，
     * translation 把卡片中心对到球心；420ms，规则页同一条曲线。
     */
    fun animateIn(
        card: View,
        cardWidth: Int,
        cardHeight: Int,
        ballCx: Float,
        ballCy: Float
    ) {
        if (cardWidth <= 0 || cardHeight <= 0) return
        card.alpha = 0f
        card.scaleX = START_SCALE
        card.scaleY = START_SCALE
        card.post {
            if (!card.isAttachedToWindow) {
                // 窗口被系统拒绝或已移除时至少留下可用的静态卡片，不能停在 alpha=0。
                card.alpha = 1f
                card.scaleX = 1f
                card.scaleY = 1f
                card.translationX = 0f
                card.translationY = 0f
                return@post
            }
            val w = card.width.takeIf { it > 0 } ?: cardWidth
            val h = card.height.takeIf { it > 0 } ?: cardHeight
            card.pivotX = w / 2f
            card.pivotY = h / 2f
            val loc = IntArray(2)
            runCatching { card.getLocationOnScreen(loc) }
            val targetCx = loc[0] + w / 2f
            val targetCy = loc[1] + h / 2f
            if (ballCx.isFinite() && ballCy.isFinite()) {
                card.translationX = ballCx - targetCx
                card.translationY = ballCy - targetCy
            } else {
                card.translationX = 0f
                card.translationY = 0f
            }
            card.setLayerType(View.LAYER_TYPE_HARDWARE, null)
            card.animate()
                .translationX(0f)
                .translationY(0f)
                .scaleX(1f)
                .scaleY(1f)
                .alpha(1f)
                .setDuration(ANIM_MS)
                .setInterpolator(PathInterpolator(0.18f, 0.9f, 0.1f, 1f))
                .withEndAction {
                    card.translationX = 0f
                    card.translationY = 0f
                    card.scaleX = 1f
                    card.scaleY = 1f
                    card.alpha = 1f
                    card.setLayerType(View.LAYER_TYPE_NONE, null)
                }
                .start()
        }
    }

    private fun dot(ctx: Context, color: Int): View = View(ctx).apply {
        background = GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(color)
        }
    }

    private fun withAlpha(color: Int, alpha: Float): Int {
        val a = (Color.alpha(color) * alpha).toInt().coerceIn(0, 255)
        return Color.argb(a, Color.red(color), Color.green(color), Color.blue(color))
    }
}

internal fun capDp(ctx: Context, value: Int): Int =
    (value * ctx.resources.displayMetrics.density).toInt()

internal fun capBoundsRect(bounds: List<Int>): Rect =
    if (bounds.size == 4) Rect(bounds[0], bounds[1], bounds[2], bounds[3]) else Rect()

internal fun capStatusBarHeight(ctx: Context): Int {
    val id = ctx.resources.getIdentifier("status_bar_height", "dimen", "android")
    val px = if (id > 0) runCatching { ctx.resources.getDimensionPixelSize(id) }.getOrDefault(0) else 0
    return if (px > 0) px else capDp(ctx, 26)
}

internal fun capNavBarHeight(ctx: Context): Int {
    val id = ctx.resources.getIdentifier("navigation_bar_height", "dimen", "android")
    val px = if (id > 0) runCatching { ctx.resources.getDimensionPixelSize(id) }.getOrDefault(0) else 0
    return if (px > 0) px else capDp(ctx, 48)
}
