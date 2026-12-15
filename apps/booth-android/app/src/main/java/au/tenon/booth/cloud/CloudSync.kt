package au.tenon.booth.cloud

import au.tenon.booth.data.BoothDb
import au.tenon.booth.data.OutboxEvent
import au.tenon.booth.data.SessionRecord
import au.tenon.booth.data.SessionStore
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import java.io.File
import java.io.RandomAccessFile
import java.security.MessageDigest
import java.time.Instant

/** What the heartbeat reports, gathered by the app each time. */
data class BeatInfo(
    val printer: PrinterBeat,
    val mode: String,
    val kiosk: Boolean,
    val freeDiskMb: Int?,
    val batteryPct: Int?,
)

/** For the operator menu. */
data class CloudStatus(
    val link: CloudLink? = null,
    val lastSync: Long = 0,
    val lastError: String? = null,
    val revoked: Boolean = false,
    val waitingEvents: Int = 0,
    val waitingSessions: Int = 0,
    val waitingUploads: Int = 0,
    val busy: Boolean = false,
)

/**
 * Keeps the booth and the server in step, offline-first: everything is written on the tablet first
 * and sent when the server can be reached. One pass ([syncOnce]):
 *   heartbeat → new config if its version changed → crash reports → usage events → session records
 *   → photos of closed sessions (only while the booth is idle, so guests never wait on Wi-Fi).
 * Runs every config.heartbeatSeconds (60 s by default) while the app runs; the app is always in
 * front in kiosk mode, so a coroutine loop does the job WorkManager would.
 */
class CloudSync(
    private val store: CloudStore,
    private val db: BoothDb,
    private val sessions: SessionStore,
    private val crashDir: File,
    private val appVersion: String,
    private val device: DeviceInfo,
    private val beat: suspend () -> BeatInfo,
    private val isIdle: () -> Boolean,
    /** New config from the server; the app applies it when the booth is next idle. */
    private val onConfig: (CloudConfig) -> Unit,
    private val api: (url: String, auth: String?) -> CloudApi = ::CloudApi,
    private val now: () -> Long = System::currentTimeMillis,
    private val chunkBytes: Int = 512 * 1024,
) {
    private val mutex = Mutex()
    private val _status = MutableStateFlow(CloudStatus())
    val status: StateFlow<CloudStatus> = _status.asStateFlow()

    /** Connect this booth with the one-time code from the server. Returns the booth's name. */
    suspend fun enrol(typedUrl: String, code: String): String = mutex.withLock {
        val url = serverUrl(typedUrl)
        val r = api(url, null).enrol(EnrolRequest(code.trim().uppercase(), device))
        store.saveLink(url, r)
        store.lastError = null
        refresh()
        r.name
    }

    /** Stop syncing and drop the key (e.g. moving the tablet to another server). Local data stays. */
    suspend fun disconnect() = mutex.withLock { store.forget(); refresh() }

    fun start(scope: CoroutineScope): Job = scope.launch {
        refresh()
        while (true) {
            syncOnce()
            tidyPhotos()
            delay((store.config()?.heartbeatSeconds ?: 60) * 1000L)
        }
    }

    private var lastTidy: Long? = null

    /** Once an hour, while no guest is using the booth: delete photos the server has had for a week. */
    internal suspend fun tidyPhotos() {
        val last = lastTidy
        if (!isIdle() || (last != null && now() - last in 0 until TIDY_EVERY_MS)) return
        lastTidy = now()
        try { sessions.tidyPhotos() } catch (c: CancellationException) { throw c } catch (_: Exception) { /* next hour */ }
    }

    /** One full pass. Never throws: problems go to [CloudStatus.lastError] and are retried next time. */
    suspend fun syncOnce() = mutex.withLock {
        val link = store.link()
        if (link == null || store.revoked) { refresh(); return@withLock }
        _status.value = _status.value.copy(busy = true)
        val client = api(link.serverUrl, link.auth)
        try {
            heartbeatAndConfig(client)
            sendCrashes(client)
            sendEvents(client)
            sendSessions(client)
            if (isIdle()) uploadPhotos(client)
            store.lastSync = now()
            store.lastError = null
        } catch (c: CancellationException) {
            throw c
        } catch (e: CloudException) {
            if (e.unauthorised) store.revoked = true
            store.lastError = if (e.unauthorised) "The server no longer accepts this booth's key (revoked or re-enrolled)." else e.message
        } catch (t: Throwable) {
            store.lastError = "Can't reach the server: ${t.message ?: t.javaClass.simpleName}"
        } finally {
            refresh()
        }
    }

    private suspend fun heartbeatAndConfig(client: CloudApi) {
        val cached = store.config()
        val b = beat()
        val reply = client.heartbeat(Heartbeat(
            at = iso(now()), appVersion = appVersion, configVersion = cached?.version, printer = b.printer, mode = b.mode,
            kiosk = b.kiosk, freeDiskMb = b.freeDiskMb, batteryPct = b.batteryPct, pendingUploads = db.sessions().pendingUploads(),
        ))
        if (cached == null || reply.configVersion != cached.version) {
            val fresh = client.config(cached?.version) ?: return
            store.saveConfig(fresh)
            onConfig(fresh)
        }
    }

    private suspend fun sendCrashes(client: CloudApi) {
        for (f in crashDir.listFiles { f -> f.extension == "json" }.orEmpty().sortedBy { it.name }) {
            val c = runCatching { cloudJson.decodeFromString(CrashReport.serializer(), f.readText()) }.getOrNull()
            if (c != null) client.crash(c)
            f.delete()
        }
    }

    private suspend fun sendEvents(client: CloudApi) {
        val outbox = db.outbox()
        while (true) {
            val batch = outbox.next(200)
            if (batch.isEmpty()) return
            client.events(EventBatch(batch.map {
                EventDto(it.id, it.sessionId, it.type, iso(it.at), runCatching { Json.parseToJsonElement(it.data) as JsonObject }.getOrDefault(JsonObject(emptyMap())))
            }))
            outbox.remove(batch.map { it.id })
        }
    }

    private suspend fun sendSessions(client: CloudApi) {
        val dao = db.sessions()
        while (true) {
            val batch = dao.unsynced(50)
            if (batch.isEmpty()) return
            for (r in batch) {
                if (r.id.startsWith("test-")) { dao.synced(r.id, r.updatedAt); continue }
                client.putSession(r.toDto())
                dao.synced(r.id, r.updatedAt)
            }
        }
    }

    private suspend fun uploadPhotos(client: CloudApi) {
        val dao = db.sessions()
        for (r in dao.notUploaded(20)) {
            if (!isIdle()) return
            val dir = File(sessions.dir(r.id).path)
            val files = dir.listFiles().orEmpty().filter { it.name.matches(Regex("pose\\d+\\.jpg|sheet\\.png")) }.sortedBy { it.name }
            for (f in files) upload(client, r.id, f)
            dao.uploaded(r.id, now())
        }
    }

    /** One file, resumable: asks the server how much it has, then sends the rest in chunks. */
    internal suspend fun upload(client: CloudApi, sessionId: String, f: File) {
        val pose = Regex("pose(\\d+)\\.jpg").matchEntire(f.name)?.groupValues?.get(1)?.toInt()
        val start = UploadStart(
            sessionId = sessionId, kind = if (pose != null) "pose" else "sheet", pose = pose,
            contentType = if (f.extension == "png") "image/png" else "image/jpeg", bytes = f.length(), sha256 = sha256(f),
        )
        var state = client.startUpload(start)
        var restarts = 0
        RandomAccessFile(f, "r").use { raf ->
            val buf = ByteArray(chunkBytes)
            while (!state.complete) {
                raf.seek(state.offset)
                val n = raf.read(buf, 0, minOf(chunkBytes.toLong(), state.bytes - state.offset).toInt())
                state = try {
                    client.uploadChunk(state.uploadId, state.offset, if (n == buf.size) buf else buf.copyOf(n))
                } catch (e: CloudException) {
                    when {
                        e.code == 409 && e.error == "offset_mismatch" -> client.uploadState(state.uploadId)
                        e.code == 422 && restarts++ < 2 -> client.startUpload(start) // checksum: server restarts at 0
                        else -> throw e
                    }
                }
            }
        }
    }

    /** Queue a usage event (session step, staff alert). Sent on the next pass. */
    suspend fun record(type: String, sessionId: String?, data: Map<String, Any?> = emptyMap()) {
        db.outbox().add(OutboxEvent(newEventId(), sessionId, type, now(), toJson(data).toString()))
    }

    suspend fun refresh() {
        val dao = db.sessions()
        _status.value = CloudStatus(
            link = store.link(), lastSync = store.lastSync, lastError = store.lastError, revoked = store.revoked,
            waitingEvents = db.outbox().count(), waitingSessions = dao.unsynced(1000).size, waitingUploads = dao.pendingUploads(),
        )
    }

    private fun newEventId() = "ev-" + now().toString(36) + "-" + au.tenon.booth.core.flow.SessionIds.new(8)

    companion object {
        private const val TIDY_EVERY_MS = 3600_000L

        fun iso(ms: Long): String = Instant.ofEpochMilli(ms).toString()

        fun sha256(f: File): String {
            val md = MessageDigest.getInstance("SHA-256")
            f.inputStream().use { s -> val b = ByteArray(64 * 1024); while (true) { val n = s.read(b); if (n < 0) break; md.update(b, 0, n) } }
            return md.digest().joinToString("") { "%02x".format(it) }
        }

        fun toJson(v: Any?): kotlinx.serialization.json.JsonElement = when (v) {
            null -> kotlinx.serialization.json.JsonNull
            is Number -> kotlinx.serialization.json.JsonPrimitive(v)
            is Boolean -> kotlinx.serialization.json.JsonPrimitive(v)
            is Map<*, *> -> JsonObject(v.entries.associate { (k, x) -> k.toString() to toJson(x) })
            is Iterable<*> -> kotlinx.serialization.json.JsonArray(v.map(::toJson))
            else -> kotlinx.serialization.json.JsonPrimitive(v.toString())
        }
    }
}

fun SessionRecord.toDto() = SessionDto(
    id = id, venueId = venueId, eventId = eventId, product = product, templateId = templateId, look = filter,
    poses = captured.split(',').count { it.isNotBlank() }.coerceAtLeast(1), retakes = retaken.split(',').count { it.isNotBlank() },
    paidCents = paidCents, extraCopies = extraCopies, extrasPaidCents = extrasPaidCents, refundedCents = refundedCents,
    sheetsPrinted = sheetsPrinted, freeEvent = freeEvent, startedAt = CloudSync.iso(createdAt),
    closedAt = closedAt?.let(CloudSync::iso), outcome = outcome,
)
