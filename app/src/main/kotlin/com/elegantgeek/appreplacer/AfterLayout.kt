package com.elegantgeek.appreplacer

import android.os.Looper
import android.view.View
import android.view.ViewTreeObserver

/**
 * 一次性“下一帧布局后执行”队列。
 *
 * 0.1.2 的崩溃根因：注册时缓存 ViewTreeObserver，回调里再用旧实例 remove；
 * 一旦 panel/scroll 被 remove/re-add，旧 observer 已 !isAlive，remove 抛
 * IllegalStateException，主线程未捕获，进程和无障碍服务一起被杀。
 *
 * 这里每次 add/remove 都重新取 `view.viewTreeObserver`，先判 isAlive，
 * remove 包 try/catch；用 OnAttachStateChangeListener + done 标志保证一次性，
 * detach 时放弃 action，observer 已死但 view 仍 attached 时退回 view.post。
 * 所有抓取浮层在移除窗口前必须先调用 [cancelAll]。
 */
internal object AfterLayout {

    private val pending = HashMap<View, Task>()
    private val fallbacks = HashMap<View, Runnable>()

    /** 主线程调用；同一 View 只保留最新一个任务，旧的先取消。 */
    fun run(view: View, action: () -> Unit) {
        if (Looper.myLooper() != Looper.getMainLooper()) {
            log("off-main post view=${name(view)}")
            view.post { run(view, action) }
            return
        }
        fallbacks.remove(view)?.let { old ->
            try { view.removeCallbacks(old) } catch (t: Throwable) { logError("remove fallback", t) }
        }
        pending.remove(view)?.cancel("replace")
        if (!view.isAttachedToWindow) {
            log("observer skip detached view=${name(view)} attached=false")
            return
        }
        val task = Task(view, action)
        pending[view] = task
        task.register()
    }

    /** hide()/show() 重入时取消所有待执行任务。 */
    fun cancelAll() {
        if (pending.isEmpty() && fallbacks.isEmpty()) return
        val tasks = pending.values.toList()
        val posted = fallbacks.entries.map { it.key to it.value }
        pending.clear()
        fallbacks.clear()
        log("cancel all tasks=${tasks.size} posted=${posted.size}")
        tasks.forEach { it.cancel("cancelAll") }
        posted.forEach { (view, runnable) ->
            try { view.removeCallbacks(runnable) } catch (t: Throwable) { logError("cancel fallback", t) }
        }
    }

    internal fun pendingCount(): Int = pending.size

    internal fun fallbackCount(): Int = fallbacks.size

    private fun name(view: View): String =
        "${view.javaClass.simpleName}@${Integer.toHexString(System.identityHashCode(view))}"

    private fun log(message: String) {
        try { Log.add("D/Layout $message") } catch (_: Throwable) {}
    }

    private fun logError(tag: String, t: Throwable) {
        try {
            Log.add("D/Layout $tag error=${t.javaClass.simpleName}: ${t.message?.take(120) ?: ""}")
        } catch (_: Throwable) {}
    }

    private class Task(
        private val view: View,
        private val action: () -> Unit
    ) : ViewTreeObserver.OnGlobalLayoutListener, View.OnAttachStateChangeListener {

        private var done = false
        private var attachRegistered = false

        fun register() {
            if (!view.isAttachedToWindow) {
                finish(runAction = false, reason = "detached-before-add")
                return
            }
            try {
                view.addOnAttachStateChangeListener(this)
                attachRegistered = true
            } catch (t: Throwable) {
                logError("attach add", t)
            }

            val observer = observerNow()
            val alive = observer?.isAlive == true
            log(
                "observer add view=${name(view)} alive=$alive attached=${view.isAttachedToWindow}"
            )
            if (observer == null || !alive) {
                finish(runAction = false, reason = "observer-dead-before-add")
                postFallback("observer-dead")
                return
            }
            try {
                observer.addOnGlobalLayoutListener(this)
            } catch (t: Throwable) {
                logError("observer add", t)
                finish(runAction = false, reason = "add-failed")
                postFallback("add-failed")
                return
            }
            try {
                view.requestLayout()
            } catch (t: Throwable) {
                logError("requestLayout", t)
            }
        }

        override fun onGlobalLayout() {
            finish(runAction = true, reason = "global")
        }

        override fun onViewDetachedFromWindow(v: View) {
            finish(runAction = false, reason = "detached")
        }

        override fun onViewAttachedToWindow(v: View) {
            // 任务只在注册时启动，重新 attach 不复活旧 action。
        }

        fun cancel(reason: String) {
            finish(runAction = false, reason = reason)
        }

        private fun finish(runAction: Boolean, reason: String) {
            if (done) return
            done = true
            if (pending[view] === this) pending.remove(view)

            if (attachRegistered) {
                attachRegistered = false
                try {
                    view.removeOnAttachStateChangeListener(this)
                } catch (t: Throwable) {
                    logError("attach remove", t)
                }
            }

            val observer = observerNow()
            val alive = observer?.isAlive == true
            val attached = view.isAttachedToWindow
            if (alive) {
                try {
                    observer?.removeOnGlobalLayoutListener(this)
                } catch (t: Throwable) {
                    // 这里就是 0.1.2 的崩溃点；observer 可能在 dispatch 期间死亡。
                    logError("observer remove", t)
                }
            }
            log(
                "observer remove reason=$reason view=${name(view)} " +
                    "alive=$alive attached=$attached run=$runAction"
            )

            if (!runAction) return
            if (!view.isAttachedToWindow) {
                log("action skip detached view=${name(view)}")
                return
            }
            log("action run reason=$reason view=${name(view)}")
            try {
                action()
            } catch (t: Throwable) {
                logError("action", t)
            }
        }

        /** 极少数 observer 已死但 view 仍 attached 的情况，退回 view.post 再等一帧。 */
        private fun postFallback(reason: String) {
            if (!view.isAttachedToWindow) {
                log("post fallback skip detached reason=$reason")
                return
            }
            log("post fallback reason=$reason view=${name(view)}")
            var posted: Runnable? = null
            val runnable = Runnable {
                if (fallbacks[view] === posted) fallbacks.remove(view)
                if (!view.isAttachedToWindow) {
                    log("post fallback skipped after detach reason=$reason")
                    return@Runnable
                }
                log("post fallback run reason=$reason view=${name(view)}")
                try {
                    action()
                } catch (t: Throwable) {
                    logError("post fallback action", t)
                }
            }
            posted = runnable
            fallbacks[view] = runnable
            view.post(runnable)
        }

        private fun observerNow(): ViewTreeObserver? = try {
            view.viewTreeObserver
        } catch (t: Throwable) {
            logError("get observer", t)
            null
        }

        private fun name(view: View): String =
            "${view.javaClass.simpleName}@${Integer.toHexString(System.identityHashCode(view))}"
    }
}
