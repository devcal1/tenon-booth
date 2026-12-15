package au.tenon.booth.cloud

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.KSerializer
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

/*
 * Booth ↔ server API v1. These types mirror packages/shared/src/device.ts (JSON Schemas in
 * packages/shared/schema/). Times are ISO-8601 UTC strings, money is cents.
 */

@Serializable data class DeviceInfo(val model: String, val androidVersion: String, val appVersion: String)
@Serializable data class EnrolRequest(val code: String, val device: DeviceInfo)
@Serializable data class EnrolResponse(val boothId: String, val key: String, val name: String)

@Serializable data class BoothRef(val id: String, val name: String)
@Serializable data class VenueTheme(
    val name: String, val tagline: String? = null, val colours: Map<String, String> = emptyMap(),
    val art: Map<String, String> = emptyMap(), val whiteLabel: Boolean = false,
)
@Serializable data class VenueCfg(val id: String, val theme: VenueTheme, val timezone: String)
@Serializable data class EventCfg(val id: String, val name: String, val freeEvent: Boolean)
@Serializable data class PricesCfg(val twinCards: Int, val postcard: Int, val digitalOnly: Int, val extraCopy: Int)
@Serializable data class TemplateCfg(val id: String, val family: String, val version: Int)

/** Everything the server says this booth should run with. Kept on the tablet; used offline. */
@Serializable data class CloudConfig(
    val version: String,
    val booth: BoothRef,
    val venue: VenueCfg? = null,
    val event: EventCfg? = null,
    val prices: PricesCfg,
    val maxExtraCopies: Int = 3,
    val templates: List<TemplateCfg> = emptyList(),
    val defaultTemplate: String? = null,
    /** "pbkdf2$<iter>$<salt>$<hash>", or null to keep the PIN set on the booth. */
    val operatorPin: String? = null,
    val galleryBaseUrl: String? = null,
    val heartbeatSeconds: Int = 60,
) {
    /** Family ("door", "gallery") of the template the server picked, if the booth knows it. */
    val templateFamily: String? get() = templates.firstOrNull { it.id == defaultTemplate }?.family ?: defaultTemplate?.takeIf { it == "door" || it == "gallery" }

    /** What to record on a session: the server's template, or [local] when the booth prints with its own. */
    fun templateFor(local: String): String = defaultTemplate?.takeIf { templateFamily != null } ?: local
}

@Serializable data class PrinterBeat(val state: String, val problem: String?, val mediaLeft: Int?, val mediaTotal: Int?)
@Serializable data class Heartbeat(
    val at: String, val appVersion: String, val configVersion: String?, val printer: PrinterBeat, val mode: String,
    val kiosk: Boolean, val freeDiskMb: Int?, val batteryPct: Int?, val pendingUploads: Int,
)
@Serializable data class HeartbeatReply(val configVersion: String, val serverTime: String)

@Serializable data class CrashReport(val id: String, val at: String, val appVersion: String, val thread: String, val stack: String)

@Serializable data class SessionDto(
    val id: String, val venueId: String?, val eventId: String?, val product: String, val templateId: String?,
    val look: Int, val poses: Int, val retakes: Int, val paidCents: Int, val extraCopies: Int, val extrasPaidCents: Int,
    val refundedCents: Int, val sheetsPrinted: Int, val freeEvent: Boolean, val startedAt: String, val closedAt: String?, val outcome: String?,
)
@Serializable data class EventDto(val id: String, val sessionId: String?, val type: String, val at: String, val data: JsonObject)
@Serializable data class EventBatch(val events: List<EventDto>)
@Serializable data class EventBatchReply(val accepted: Int, val duplicates: Int)

@Serializable data class UploadStart(
    val sessionId: String, val kind: String, val pose: Int?, val contentType: String, val bytes: Long, val sha256: String,
)
@Serializable data class UploadState(val uploadId: String, val offset: Long, val bytes: Long, val complete: Boolean)

@Serializable private data class ErrorBody(val error: String = "", val message: String = "")

/** The server said no. [code] is the HTTP status, [error] its short code (e.g. "unknown_code", "offset_mismatch"). */
class CloudException(val code: Int, val error: String, message: String) : IOException(message) {
    /** The booth's key was revoked (or the booth was re-enrolled on another tablet). */
    val unauthorised get() = code == 401
}

val cloudJson = Json { ignoreUnknownKeys = true; encodeDefaults = true; explicitNulls = true }

/**
 * The server address as staff typed it, tidied: https unless they say otherwise. Plain http only on a
 * private network (the booth's key and guests' photos would be readable on a venue's Wi-Fi).
 */
fun serverUrl(typed: String): String {
    val t = typed.trim()
    val uri = runCatching { java.net.URI(if ("://" in t) t else "https://$t") }.getOrNull()
    val host = uri?.host?.lowercase()
    require(uri != null && host != null && uri.scheme.lowercase() in setOf("http", "https")) { "That address doesn't look right." }
    val local = host == "localhost" || host.endsWith(".local") ||
        Regex("""(127|10)(\.\d+){3}|192\.168(\.\d+){2}|172\.(1[6-9]|2\d|3[01])(\.\d+){2}|100\.(6[4-9]|[7-9]\d|1[01]\d|12[0-7])(\.\d+){2}""").matches(host)
    require(uri.scheme.lowercase() == "https" || local) { "Use https:// for an address on the internet." }
    return uri.toString().trimEnd('/')
}

/** Small HTTP client for the server. [auth] is "<boothId>.<key>", null before enrolment. */
class CloudApi(baseUrl: String, private val auth: String?) {
    private val base = baseUrl.trim().trimEnd('/')

    suspend fun enrol(r: EnrolRequest): EnrolResponse = call("POST", "/v1/enrol", EnrolRequest.serializer(), r, EnrolResponse.serializer())!!

    /** Null when unchanged since [etag]. */
    suspend fun config(etag: String?): CloudConfig? =
        call("GET", "/v1/booth/config", null, null, CloudConfig.serializer(), headers = etag?.let { mapOf("If-None-Match" to "\"$it\"") } ?: emptyMap())

    suspend fun heartbeat(h: Heartbeat): HeartbeatReply = call("POST", "/v1/booth/heartbeat", Heartbeat.serializer(), h, HeartbeatReply.serializer())!!
    suspend fun crash(c: CrashReport) { call<CrashReport, Unit>("POST", "/v1/booth/crashes", CrashReport.serializer(), c, null) }
    suspend fun putSession(s: SessionDto) { call<SessionDto, Unit>("PUT", "/v1/booth/sessions/${s.id}", SessionDto.serializer(), s, null) }
    suspend fun events(b: EventBatch): EventBatchReply = call("POST", "/v1/booth/events", EventBatch.serializer(), b, EventBatchReply.serializer())!!
    suspend fun startUpload(u: UploadStart): UploadState = call("POST", "/v1/booth/uploads", UploadStart.serializer(), u, UploadState.serializer())!!
    suspend fun uploadState(id: String): UploadState = call("GET", "/v1/booth/uploads/$id", null, null, UploadState.serializer())!!

    suspend fun uploadChunk(id: String, offset: Long, chunk: ByteArray): UploadState = withContext(Dispatchers.IO) {
        // Same as PATCH on the server; HttpURLConnection can't send PATCH.
        request("POST", "/v1/booth/uploads/$id", chunk, "application/offset+octet-stream", mapOf("Upload-Offset" to offset.toString()))
            .let { cloudJson.decodeFromString(UploadState.serializer(), it!!) }
    }

    private suspend fun <I, O> call(
        method: String, path: String, inSer: KSerializer<I>?, body: I?, outSer: KSerializer<O>?, headers: Map<String, String> = emptyMap(),
    ): O? = withContext(Dispatchers.IO) {
        val bytes = if (inSer != null && body != null) cloudJson.encodeToString(inSer, body).toByteArray() else null
        val text = request(method, path, bytes, "application/json", headers) ?: return@withContext null
        if (outSer == null || text.isEmpty()) null else cloudJson.decodeFromString(outSer, text)
    }

    /** Returns the body, or null for 304 Not Modified. */
    private fun request(method: String, path: String, body: ByteArray?, type: String, headers: Map<String, String>): String? {
        val c = URL(base + path).openConnection() as HttpURLConnection
        try {
            c.requestMethod = method
            c.connectTimeout = 8_000
            c.readTimeout = 30_000
            c.useCaches = false
            auth?.let { c.setRequestProperty("Authorization", "Bearer $it") }
            headers.forEach { (k, v) -> c.setRequestProperty(k, v) }
            if (body != null) {
                c.doOutput = true
                c.setRequestProperty("Content-Type", type)
                c.setFixedLengthStreamingMode(body.size)
                c.outputStream.use { it.write(body) }
            }
            val code = c.responseCode
            if (code == 304) return null
            val text = (if (code < 400) c.inputStream else c.errorStream)?.bufferedReader()?.use { it.readText() }.orEmpty()
            if (code >= 400) {
                val e = runCatching { cloudJson.decodeFromString(ErrorBody.serializer(), text) }.getOrDefault(ErrorBody(text))
                throw CloudException(code, e.error, "HTTP $code ${e.error}${if (e.message.isNotBlank() && e.message != e.error) ": ${e.message}" else ""}")
            }
            return text
        } finally {
            c.disconnect()
        }
    }
}
