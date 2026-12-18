package com.elegantgeek.appreplacer

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.content.Context
import android.view.View
import android.view.ViewGroup
import android.view.animation.PathInterpolator
import android.widget.LinearLayout

/**
 * 一条大组条的分裂容器：
 * 收起态只显示 70dp 的组头玻璃条；点击后组头淡出、高度收为 0，
 * 子卡各自作为独立玻璃卡向下铺开。展开后不再保留组头和大组状态点。
 *
 * 子卡的点击 / 长按由调用方自行绑定；长条不再提供滑动编辑。
 */
class SplitGroupView(
    context: Context,
    skin: Skin,
    headerContent: LinearLayout,
    val childrenBox: LinearLayout,
    initialOpen: Boolean,
    private val onOpenChanged: (Boolean) -> Unit
) : LinearLayout(context) {

    val headerCard: GlassPanel = GlassPanel(context, 24f, 2f).apply {
        this.skin = skin
        addView(headerContent, LayoutParams(-1, -1))
    }

    var isOpen: Boolean = initialOpen
        private set

    val isAnimating: Boolean
        get() = animating

    private var animating = false
    private var animator: ValueAnimator? = null

    init {
        orientation = VERTICAL
        addView(headerCard, LinearLayout.LayoutParams(-1, context.dpi(70f)))
        addView(childrenBox, LinearLayout.LayoutParams(-1, 0))
        applyInstant(initialOpen)
    }

    fun expand() {
        if (isOpen || animating) return
        isOpen = true
        animating = true
        onOpenChanged(true)

        headerCard.visibility = View.VISIBLE
        headerCard.alpha = 1f
        headerCard.layoutParams = headerCard.layoutParams.apply {
            height = context.dpi(70f)
        }
        childrenBox.visibility = View.VISIBLE
        childrenBox.alpha = 0.62f
        childrenBox.layoutParams = childrenBox.layoutParams.apply { height = 0 }
        requestLayout()

        post {
            val w = width.takeIf { it > 0 } ?: parentWidth()
            childrenBox.measure(
                MeasureSpec.makeMeasureSpec(w, MeasureSpec.EXACTLY),
                MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED)
            )
            val full = childrenBox.measuredHeight
            if (!isOpen) return@post
            animator?.cancel()
            animator = ValueAnimator.ofFloat(0f, 1f).apply {
                duration = 260
                interpolator = PathInterpolator(0.2f, 0.9f, 0.1f, 1f)
                addUpdateListener {
                    val t = it.animatedValue as Float
                    headerCard.alpha = 1f - t
                    headerCard.layoutParams = headerCard.layoutParams.apply {
                        height = (context.dpi(70f) * (1f - t)).toInt()
                    }
                    childrenBox.alpha = 0.62f + 0.38f * t
                    childrenBox.layoutParams = childrenBox.layoutParams.apply {
                        height = (full * t).toInt()
                    }
                    requestLayout()
                }
                addListener(object : AnimatorListenerAdapter() {
                    override fun onAnimationEnd(animation: Animator) {
                        if (animator === animation) {
                            headerCard.visibility = View.GONE
                            headerCard.layoutParams = headerCard.layoutParams.apply { height = 0 }
                            childrenBox.alpha = 1f
                            childrenBox.layoutParams = childrenBox.layoutParams.apply {
                                height = ViewGroup.LayoutParams.WRAP_CONTENT
                            }
                            requestLayout()
                            animating = false
                            animator = null
                        }
                    }
                })
                start()
            }
        }
    }

    fun collapse() {
        if (!isOpen || animating) return
        animating = true
        onOpenChanged(false)

        val w = width.takeIf { it > 0 } ?: parentWidth()
        childrenBox.measure(
            MeasureSpec.makeMeasureSpec(w, MeasureSpec.EXACTLY),
            MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED)
        )
        val full = childrenBox.height.takeIf { it > 0 } ?: childrenBox.measuredHeight
        headerCard.visibility = View.VISIBLE
        headerCard.alpha = 0f
        headerCard.layoutParams = headerCard.layoutParams.apply { height = 0 }
        childrenBox.visibility = View.VISIBLE
        childrenBox.alpha = 1f
        childrenBox.layoutParams = childrenBox.layoutParams.apply { height = full }
        requestLayout()

        animator?.cancel()
        animator = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 240
            interpolator = PathInterpolator(0.2f, 0.9f, 0.1f, 1f)
            addUpdateListener {
                val t = it.animatedValue as Float
                headerCard.alpha = t
                headerCard.layoutParams = headerCard.layoutParams.apply {
                    height = (context.dpi(70f) * t).toInt()
                }
                childrenBox.alpha = 1f - 0.38f * t
                childrenBox.layoutParams = childrenBox.layoutParams.apply {
                    height = (full * (1f - t)).toInt()
                }
                requestLayout()
            }
            addListener(object : AnimatorListenerAdapter() {
                override fun onAnimationEnd(animation: Animator) {
                    if (animator === animation) {
                        isOpen = false
                        headerCard.alpha = 1f
                        headerCard.layoutParams = headerCard.layoutParams.apply {
                            height = context.dpi(70f)
                        }
                        childrenBox.visibility = View.GONE
                        childrenBox.alpha = 1f
                        childrenBox.layoutParams = childrenBox.layoutParams.apply { height = 0 }
                        requestLayout()
                        animating = false
                        animator = null
                    }
                }
            })
            start()
        }
    }

    fun cancelAnimation() {
        animator?.cancel()
        animator = null
        animating = false
    }

    private fun applyInstant(open: Boolean) {
        if (open) {
            headerCard.visibility = View.GONE
            headerCard.alpha = 0f
            headerCard.layoutParams = headerCard.layoutParams.apply { height = 0 }
            childrenBox.visibility = View.VISIBLE
            childrenBox.alpha = 1f
            childrenBox.layoutParams = childrenBox.layoutParams.apply {
                height = ViewGroup.LayoutParams.WRAP_CONTENT
            }
        } else {
            headerCard.visibility = View.VISIBLE
            headerCard.alpha = 1f
            headerCard.layoutParams = headerCard.layoutParams.apply {
                height = context.dpi(70f)
            }
            childrenBox.visibility = View.GONE
            childrenBox.alpha = 1f
            childrenBox.layoutParams = childrenBox.layoutParams.apply { height = 0 }
        }
        requestLayout()
    }

    private fun parentWidth(): Int {
        val p = parent as? View
        if (p != null && p.width > 0) return p.width
        return resources.displayMetrics.widthPixels - context.dpi(44f)
    }
}
