package au.tenon.booth.hw

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

/**
 * The printer through the print agent on the cabinet's print box (apps/print-agent, HTTP + token).
 *
 * A print is one agent job with our own id, so an upload retried after a network blip never prints
 * twice. We poll the job until it finishes and return the sheets that actually came out.
 */
class AgentPrinter(
    baseUrl: String,
    private val token: String,
    private val pollMillis: Long = 1_000,
    /** Give up waiting after this long per sheet (the QW410 takes ~25 s). */
    private val millisPerSheet: Long = 120_000,
    private val newJobId: () -> String = { "job-${System.currentTimeMillis()}" },
) : Printer {
    private val base = baseUrl.trimEnd('/')

    @Volatile override var lastProblem: String? = null
        private set

    override suspend fun print(sheet: File, printMode: String, copies: Int): Int {
        lastProblem = null
        val id = sheet.parentFile?.name?.let { "$it-${newJobId()}" } ?: newJobId()
        val bytes = withContext(Dispatchers.IO) { sheet.readBytes() }
        val path = "/v1/jobs/$id"

        // Upload, retrying the same id on network errors.
        var job: JSONObject? = null
        for (attempt in 1..3) {
            job = runCatching { call("PUT", "$path?mode=$printMode&copies=$copies", bytes, contentType(sheet)) }
                .onFailure { lastProblem = "print agent: ${it.message}" }.getOrNull()
            if (job != null) break
            delay(2_000L * attempt)
        }
        if (job == null) return 0

        val deadline = System.currentTimeMillis() + millisPerSheet * copies + 30_000
        while (true) {
            val state = job!!.optString("state")
            val printed = job.optInt("printed")
            when (state) {
                "done" -> return printed
                "stopped", "failed", "cancelled" -> {
                    lastProblem = job.optString("error").ifBlank { state }
                    return printed
                }
            }
            if (System.currentTimeMillis() > deadline) {
                lastProblem = "print agent: timed out (job $id, $printed of $copies printed)"
                return printed
            }
            delay(pollMillis)
            job = runCatching { call("GET", path) }.getOrNull() ?: job
        }
    }

    override suspend fun health(): PrinterHealth = report().health

    override suspend fun report(): PrinterReport {
        val s = runCatching { call("GET", "/v1/status") }
            .getOrElse { return PrinterReport(PrinterHealth.Offline, "print agent unreachable: ${it.message}") }
        val problem = s.optString("problem").takeIf { it.isNotBlank() && it != "null" }
        val health = when (s.optString("state")) {
            "ready", "busy" -> PrinterHealth.Ready
            "needs_staff" -> when (problem) {
                "out_of_paper", "out_of_ribbon", "wrong_media", "ribbon_error" -> PrinterHealth.OutOfMedia
                else -> PrinterHealth.Fault
            }
            "offline" -> PrinterHealth.Offline
            else -> PrinterHealth.Fault
        }
        fun int(k: String) = if (s.isNull(k) || !s.has(k)) null else s.optInt(k)
        return PrinterReport(health, problem, int("remaining"), int("capacity"), s.optBoolean("low"))
    }

    private fun contentType(f: File) = if (f.extension.equals("png", true)) "image/png" else "image/jpeg"

    private suspend fun call(method: String, path: String, body: ByteArray? = null, type: String? = null): JSONObject =
        withContext(Dispatchers.IO) {
            val c = URL(base + path).openConnection() as HttpURLConnection
            try {
                c.requestMethod = method
                c.connectTimeout = 5_000
                c.readTimeout = 30_000
                c.setRequestProperty("Authorization", "Bearer $token")
                if (body != null) {
                    c.doOutput = true
                    c.setRequestProperty("Content-Type", type ?: "application/octet-stream")
                    c.setFixedLengthStreamingMode(body.size)
                    c.outputStream.use { it.write(body) }
                }
                val code = c.responseCode
                val text = (if (code < 400) c.inputStream else c.errorStream)?.bufferedReader()?.use { it.readText() }.orEmpty()
                if (code >= 400) throw IOException("HTTP $code ${runCatching { JSONObject(text).optString("error") }.getOrDefault(text)}")
                JSONObject(text)
            } finally {
                c.disconnect()
            }
        }
}
