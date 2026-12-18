package com.elegantgeek.appreplacer

/**
 * 把未捕获异常写进运行日志，下一次导出就能看到真正的崩溃栈。
 * 仍然交给系统原来的处理器，不改变系统的崩溃行为。
 */
object CrashGuard {
    private var installed = false

    fun install() {
        if (installed) return
        installed = true
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, error ->
            runCatching {
                Log.fatal(
                    "FATAL ${thread.name}: ${error.javaClass.name}: ${error.message}\n" +
                        error.stackTraceToString()
                )
            }
            previous?.uncaughtException(thread, error)
        }
    }
}
