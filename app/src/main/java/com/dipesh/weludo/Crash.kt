package com.dipesh.weludo

import java.io.File

/** Keeps a short report of anything that went wrong so it can be shown on the next start. */
object Crash {
    @Volatile var file: File? = null
    var build = 0
    private var saved = 0
    private var installed = false

    fun install(f: File, buildNo: Int) {
        file = f; build = buildNo
        if (installed) return
        installed = true
        val prev = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { th, e -> save("crash", e); prev?.uncaughtException(th, e) }
    }

    @Synchronized fun save(tag: String, e: Throwable) {
        if (saved++ >= 4) return
        try { file?.appendText("[$tag] build $build\n" + android.util.Log.getStackTraceString(e).take(2500) + "\n") } catch (_: Throwable) {}
    }
}
