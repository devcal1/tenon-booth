package au.tenon.booth.cloud

import java.io.File
import java.io.PrintWriter
import java.io.StringWriter

/**
 * Writes an uncaught crash to `files/crashes/<id>.json` before the app dies; [CloudSync] sends it
 * on the next pass after the restart. The previous handler still runs (so Android restarts us).
 */
object CrashReporter {
    @Volatile private var installed = false

    fun install(dir: File, appVersion: String, now: () -> Long = System::currentTimeMillis) {
        if (installed) return
        installed = true
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, error ->
            runCatching {
                dir.mkdirs()
                val sw = StringWriter().also { error.printStackTrace(PrintWriter(it)) }
                val at = now()
                val id = "crash-$at"
                File(dir, "$id.json").writeText(cloudJson.encodeToString(CrashReport.serializer(),
                    CrashReport(id, CloudSync.iso(at), appVersion, thread.name.take(100), sw.toString().take(60_000))))
            }
            previous?.uncaughtException(thread, error)
        }
    }
}
