package au.tenon.owner

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException
import java.util.concurrent.TimeUnit

/* The admin API as the phone sees it: apps/api/src/routes/admin.ts, under /app/admin. */

@Serializable data class DeviceInfo(val model: String = "", val androidVersion: String = "")

@Serializable data class Booth(
    val id: String, val name: String, val seq: Int = 1,
    @SerialName("venue_id") val venueId: String? = null, @SerialName("venue_name") val venueName: String? = null,
    val online: Boolean = false, @SerialName("live_keys") val liveKeys: Int = 0,
    @SerialName("last_seen_at") val lastSeenAt: String? = null, @SerialName("app_version") val appVersion: String? = null,
    @SerialName("printer_state") val printerState: String? = null, @SerialName("printer_problem") val printerProblem: String? = null,
    @SerialName("media_left") val mediaLeft: Int? = null, @SerialName("media_total") val mediaTotal: Int? = null,
    val mode: String? = null, val kiosk: Boolean? = null, @SerialName("free_disk_mb") val freeDiskMb: Int? = null,
    @SerialName("battery_pct") val batteryPct: Int? = null, @SerialName("pending_uploads") val pendingUploads: Int? = null,
    val device: DeviceInfo? = null,
)

@Serializable data class Prices(
    @SerialName("twin_cards") val twinCards: Int, val postcard: Int, @SerialName("digital_only") val digitalOnly: Int,
    @SerialName("extra_copy") val extraCopy: Int, @SerialName("max_extra_copies") val maxExtraCopies: Int = 3,
)
@Serializable data class Venue(val id: String, val name: String, val timezone: String, val prices: Prices? = null, val booths: Int = 0)
@Serializable data class BoothEvent(
    val id: String, val name: String, @SerialName("starts_at") val startsAt: String, @SerialName("ends_at") val endsAt: String,
    @SerialName("free_event") val free: Boolean = false,
)
@Serializable data class Promo(
    val id: String, val code: String, val kind: String, val value: Int = 0, @SerialName("venue_id") val venueId: String? = null,
    val uses: Int = 0, @SerialName("max_uses") val maxUses: Int? = null, @SerialName("expires_at") val expiresAt: String? = null,
)

@Serializable data class BackupStatus(
    val state: String = "off", val lastSuccess: String? = null, val error: String? = null, val refused: Boolean? = null,
)
@Serializable data class ServerStatus(
    val version: String = "", val time: String, val boothServerUrl: String? = null, val backup: BackupStatus = BackupStatus(),
)
@Serializable data class Code(val code: String, val expiresAt: String)

@Serializable data class Photo(val id: String, val kind: String, val pose: Int? = null, @SerialName("delete_after") val deleteAfter: String? = null)
@Serializable data class Shoot(
    val id: String, @SerialName("booth_id") val boothId: String = "", val at: String, val product: String? = null,
    @SerialName("venue_name") val venueName: String? = null, @SerialName("event_name") val eventName: String? = null,
    val expected: Int? = null, val arrived: Int? = null, val photos: List<Photo> = emptyList(),
    /** Only the server's sample shoots carry their own (invented) booth. */
    val booth: Booth? = null,
) {
    val missing get() = maxOf(0, (expected ?: 0) - (arrived ?: 0))
}
@Serializable data class PhotoRoll(val sessions: List<Shoot> = emptyList(), val more: Boolean = false, val samples: List<Shoot> = emptyList())

@Serializable data class SignedIn(val phoneId: String, val key: String, val name: String)
@Serializable private data class Hello(val scooch: Boolean = false)
@Serializable private data class WebSession(val cookie: String)
@Serializable private data class ErrorBody(val error: String = "", val message: String = "")

/** The server answered no. 401 means this phone's key has been cut off. */
class ServerSaid(val status: Int, message: String) : Exception(message)

val json = Json { ignoreUnknownKeys = true; explicitNulls = false; coerceInputValues = true }

private val PRIVATE = Regex("""(127|10)(\.\d+){3}|192\.168(\.\d+){2}|172\.(1[6-9]|2\d|3[01])(\.\d+){2}|100\.(6[4-9]|[7-9]\d|1[01]\d|12[0-7])(\.\d+){2}""")

/**
 * The address as typed, tidied. On the home network or Tailscale it is plain http on the Scooch port
 * unless typed otherwise. Anywhere else must be https, or the phone's key could be read on the way.
 */
fun serverUrl(typed: String): String {
    val t = typed.trim().trimEnd('/')
    val bare = t.substringAfter("://")
    val host = bare.substringBefore('/').substringBefore(':').lowercase()
    val local = PRIVATE.matches(host) || host == "localhost" || host.endsWith(".local") || host.endsWith(".ts.net")
    val scheme = if ("://" in t) t.substringBefore("://").lowercase() else if (local) "http" else "https"
    val port = bare.substringBefore('/').substringAfter(':', "")
    require(Regex("[a-z0-9.-]+").matches(host) && '.' in host + (if (host == "localhost") "." else "") && scheme in setOf("http", "https") &&
        (port.isEmpty() || (port.toIntOrNull() ?: 0) in 1..65535)) { "That address doesn’t look right." }
    require(scheme == "https" || local) { "Use your home network or Tailscale address. Anything else must start with https://." }
    return "$scheme://$host" + when {
        port.isNotEmpty() -> ":$port"
        scheme == "http" -> ":8640"
        else -> ""
    }
}

/** [auth] is "<phoneId>.<key>", null before sign-in. Calls throw [ServerSaid], or IOException when the server can't be reached. */
class Api(val base: String, private val auth: String? = null) {
    suspend fun isScooch(): Boolean = try {
        json.decodeFromString(Hello.serializer(), call("GET", "/app/hello")).scooch
    } catch (e: ServerSaid) { false } catch (e: IllegalArgumentException) { false }

    suspend fun signIn(code: String, model: String, android: String, app: String): SignedIn = json.decodeFromString(SignedIn.serializer(),
        call("POST", "/app/sign-in", buildJsonObject {
            put("code", code)
            put("device", buildJsonObject { put("model", model); put("androidVersion", android); put("appVersion", app) })
        }))
    suspend fun signOut() { call("POST", "/app/sign-out") }
    suspend fun webCookie(): String = json.decodeFromString(WebSession.serializer(), call("POST", "/app/web-session")).cookie

    suspend fun status() = json.decodeFromString(ServerStatus.serializer(), admin("GET", "/status"))
    suspend fun booths() = json.decodeFromString(ListSerializer(Booth.serializer()), admin("GET", "/booths"))
    suspend fun venues() = json.decodeFromString(ListSerializer(Venue.serializer()), admin("GET", "/venues"))
    suspend fun standardPrices() = json.decodeFromString(Prices.serializer(), admin("GET", "/prices/default"))
    suspend fun events(venueId: String) = json.decodeFromString(ListSerializer(BoothEvent.serializer()), admin("GET", "/events?venueId=$venueId"))
    suspend fun promos() = json.decodeFromString(ListSerializer(Promo.serializer()), admin("GET", "/promo-codes"))
    suspend fun photos(since: String?) = json.decodeFromString(PhotoRoll.serializer(), admin("GET", "/photos" + (since?.let { "?since=$it" } ?: "")))

    suspend fun connectionCode(boothId: String) = json.decodeFromString(Code.serializer(), admin("POST", "/booths/$boothId/enrolment-code"))
    suspend fun cutOff(boothId: String) { admin("POST", "/booths/$boothId/revoke") }
    suspend fun rename(boothId: String, name: String, venueId: String?) {
        admin("PATCH", "/booths/$boothId", JsonObject(mapOf("name" to kotlinx.serialization.json.JsonPrimitive(name),
            "venueId" to (venueId?.let { kotlinx.serialization.json.JsonPrimitive(it) } ?: JsonNull))))
    }
    suspend fun setPin(boothId: String, pin: String) { admin("PATCH", "/booths/$boothId", buildJsonObject { put("operatorPin", pin) }) }
    suspend fun setPrices(venueId: String, p: Prices) {
        admin("PUT", "/venues/$venueId/prices", buildJsonObject {
            put("twinCards", p.twinCards); put("postcard", p.postcard); put("digitalOnly", p.digitalOnly)
            put("extraCopy", p.extraCopy); put("maxExtraCopies", p.maxExtraCopies)
        })
    }
    suspend fun addEvent(venueId: String, name: String, startsAt: String, endsAt: String, free: Boolean) {
        admin("POST", "/events", buildJsonObject { put("venueId", venueId); put("name", name); put("startsAt", startsAt); put("endsAt", endsAt); put("freeEvent", free) })
    }
    suspend fun endEvent(id: String) { admin("DELETE", "/events/$id") }
    suspend fun addPromo(venueId: String?, code: String, kind: String, value: Int, maxUses: Int?, expiresAt: String?) {
        admin("POST", "/promo-codes", buildJsonObject {
            put("venueId", venueId); put("code", code); put("kind", kind); put("value", value); put("maxUses", maxUses); put("expiresAt", expiresAt)
        })
    }
    suspend fun removePromo(id: String) { admin("DELETE", "/promo-codes/$id") }
    suspend fun backUpNow() { admin("POST", "/backup/run") }

    /** Guest photos are only ever held in memory: nothing here writes them to the phone. */
    suspend fun image(sample: Boolean, id: String, size: String): ByteArray = withContext(Dispatchers.IO) {
        http.newCall(request("GET", "/app/admin/${if (sample) "samples" else "photos"}/$id/$size", null)).execute().use {
            if (!it.isSuccessful) throw ServerSaid(it.code, "That photo can’t be shown.")
            it.body!!.bytes()
        }
    }

    private suspend fun admin(method: String, path: String, body: JsonElement? = null) = call(method, "/app/admin$path", body)

    private fun request(method: String, path: String, body: JsonElement?) = Request.Builder().url(base + path)
        .apply { auth?.let { header("Authorization", "Bearer $it") } }
        .method(method, when {
            body != null -> body.toString().toRequestBody("application/json".toMediaType())
            method == "POST" -> ByteArray(0).toRequestBody()
            else -> null
        }).build()

    private suspend fun call(method: String, path: String, body: JsonElement? = null): String = withContext(Dispatchers.IO) {
        http.newCall(request(method, path, body)).execute().use { r ->
            val text = r.body?.string().orEmpty()
            if (r.isSuccessful) return@use text
            // A redirect is Umbrel's login: this server doesn't let the app in (older than 0.6.0).
            if (r.isRedirect) throw ServerSaid(r.code, "The server needs an update before it can work with this app.")
            val e = runCatching { json.decodeFromString(ErrorBody.serializer(), text) }.getOrNull()
            throw ServerSaid(r.code, e?.message?.ifBlank { null } ?: "The server answered ${r.code}.")
        }
    }

    private companion object {
        val http: OkHttpClient = OkHttpClient.Builder().connectTimeout(6, TimeUnit.SECONDS).readTimeout(20, TimeUnit.SECONDS)
            .followRedirects(false).cache(null).build()
    }
}

/** Whether this failure means "can't get to the server" rather than "the server said no". */
fun Throwable.unreachable() = this is IOException
