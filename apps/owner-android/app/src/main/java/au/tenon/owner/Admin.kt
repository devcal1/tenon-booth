package au.tenon.owner

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.LruCache
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import java.time.Duration
import java.time.Instant

enum class Trouble { Unreachable, SignedOut, Other }

data class UiState(
    val link: Link? = null,
    val seen: Snapshot? = null,
    /** Server clock minus phone clock, so "20 s ago" is right even if the phone's clock isn't. */
    val skew: Duration = Duration.ZERO,
    val trouble: Trouble? = null,
    val troubleText: String = "",
    /** True once this run of the app has heard from the server; until then [seen] is from last time. */
    val fresh: Boolean = false,
    val checking: Boolean = false,
    val toast: String? = null,
) {
    val booths get() = seen?.booths.orEmpty()
    val venues get() = seen?.venues.orEmpty()

    /** Whether what's on screen is current, and so whether controls may be used. */
    val live get() = trouble == null && fresh && seen != null
    fun now(): Instant = Instant.now().plus(skew)
}

/** Everything the screens do. Screens only show [state] and call these. */
class Admin(private val store: Store, initial: UiState? = null) {
    private val _state = MutableStateFlow(initial ?: UiState(link = store.link(), seen = store.snapshot()))
    val state: StateFlow<UiState> = _state
    val lastUrl get() = store.lastUrl
    var lock by store::lock

    private val api get() = _state.value.link?.let { Api(it.url, it.auth) } ?: throw ServerSaid(401, "This phone is not signed in.")

    // ---- sign-in

    /** Step one: returns the tidied address, or throws with a message to show. */
    suspend fun findServer(typed: String): String {
        val url = serverUrl(typed)
        val found = try { Api(url).isScooch() } catch (e: Exception) {
            if (e is CancellationException) throw e
            throw IllegalArgumentException("Nothing answered at $url. Check the address, and that this phone has internet. A 100.… address needs Tailscale on.")
        }
        require(found) { "Something answered at $url, but this app can’t use it. Scooch needs version 0.6.1 or later there." }
        return url
    }

    suspend fun signIn(url: String, code: String, model: String, android: String) {
        val link = store.signedIn(url, Api(url).signIn(code, model, android, BuildConfig.VERSION_NAME))
        _state.value = UiState(link = link)
        refresh()
    }

    /** Cuts this phone's key off at the server, then forgets it. Returns the message when that failed. */
    suspend fun signOut(): String? {
        try { api.signOut() } catch (e: Exception) {
            if (e is CancellationException) throw e
            if (!(e is ServerSaid && e.status == 401)) return "Can’t reach the server, so this phone’s key would stay live. Try again when you’re connected."
        }
        forget()
        return null
    }

    fun forget() {
        store.signedOut()
        thumbs.evictAll()
        _state.value = UiState()
    }

    // ---- what's on screen

    suspend fun refresh() {
        val link = _state.value.link ?: return
        _state.update { it.copy(checking = true) }
        try {
            val a = Api(link.url, link.auth)
            val s = coroutineScope {
                val status = async { a.status() }
                val booths = async { a.booths() }
                val venues = async { a.venues() }
                Snapshot(status.await(), booths.await(), venues.await())
            }
            if (_state.value.link != link) return // signed out meanwhile
            _state.update { it.copy(seen = s, skew = Duration.between(Instant.now(), instant(s.status.time)), trouble = null, troubleText = "", fresh = true) }
            withContext(Dispatchers.IO) { store.save(s) }
        } catch (e: Exception) {
            if (e is CancellationException) throw e
            if (_state.value.link == link) trouble(e)
        } finally {
            _state.update { it.copy(checking = false) }
        }
    }

    private fun trouble(e: Exception) {
        val (t, text) = when {
            e is ServerSaid && e.status == 401 -> Trouble.SignedOut to "Make a new code in the admin page, under Phones."
            e.unreachable() -> Trouble.Unreachable to "Check this phone’s internet. If you signed in with a 100.… address, turn on Tailscale."
            else -> Trouble.Other to (e.message ?: "Something went wrong.")
        }
        _state.update { it.copy(trouble = t, troubleText = text) }
    }

    /** Runs a change. Returns null when it worked, or the message to show beside the button. */
    suspend fun change(done: String?, block: suspend Api.() -> Unit): String? = try {
        api.block()
        _state.update { it.copy(toast = done) }
        refresh()
        null
    } catch (e: Exception) {
        if (e is CancellationException) throw e
        if ((e is ServerSaid && e.status == 401) || e.unreachable()) trouble(e)
        if (e.unreachable()) "Can’t reach the server. Check whether it saved before you try again." else e.message ?: "Something went wrong."
    }

    /** Loads something for one screen; failures show in the banner and return null. */
    suspend fun <T> load(block: suspend Api.() -> T): T? = try { api.block() } catch (e: Exception) {
        if (e is CancellationException) throw e
        trouble(e)
        null
    }

    fun toastShown() = _state.update { it.copy(toast = null) }

    // ---- photos: in memory only, never written to the phone

    private val thumbs = object : LruCache<String, Bitmap>(24 * 1024 * 1024) {
        override fun sizeOf(key: String, value: Bitmap) = value.byteCount
    }
    private val atOnce = Semaphore(4)

    fun cachedPhoto(id: String, size: String): Bitmap? = thumbs["$id/$size"]

    /** Null when it can't be shown: usually it has just reached its delete date. */
    suspend fun photo(sample: Boolean, id: String, size: String): Bitmap? = cachedPhoto(id, size) ?: atOnce.withPermit {
        try {
            val bytes = api.image(sample, id, size)
            withContext(Dispatchers.Default) { BitmapFactory.decodeByteArray(bytes, 0, bytes.size) }
                ?.also { if (size == "thumb") thumbs.put("$id/$size", it) }
        } catch (e: Exception) {
            if (e is CancellationException) throw e
            null
        }
    }
}
