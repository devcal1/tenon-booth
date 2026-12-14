package au.tenon.booth.print

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ColorMatrixColorFilter
import au.tenon.booth.core.flow.Product
import au.tenon.booth.core.flow.Session
import au.tenon.booth.core.template.Fill
import au.tenon.booth.core.template.Palette
import au.tenon.booth.core.template.Qr
import au.tenon.booth.core.template.Template
import au.tenon.booth.data.SessionStore
import au.tenon.booth.engine.Composer
import au.tenon.booth.engine.Settings
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale

/** Template file for a product's print format. */
fun formatOf(p: Product) = if (p == Product.TwinCards) "twin" else "postcard"

fun loadTemplate(context: Context, key: String): Template =
    Template.parse(context.classLoader.getResource("templates/$key.json")!!.readText())

/** Renders a session's print sheet from its saved photos, off the main thread. */
class AndroidComposer(
    private val context: Context,
    private val store: SessionStore,
    private val settings: () -> Settings,
) : Composer {
    private val type = PrintType.fredoka(context.assets)

    override suspend fun compose(session: Session): File? {
        if (!session.product.prints) return null
        val s = settings()
        return withContext(Dispatchers.Default) {
            val photos = (1..session.product.poses).map { pose ->
                store.photo(session.id, pose).takeIf { it.exists() }?.inputStream()?.use(BitmapFactory::decodeStream) ?: error("missing photo $pose")
            }
            val look = Looks[session.filter].matrix
            val job = PrintJob(
                template = loadTemplate(context, s.template),
                format = formatOf(session.product),
                fill = Fill(
                    name = s.venueName,
                    event = s.eventLine.ifBlank { today() },
                    tagline = s.tagline.ifBlank { null },
                    message = s.message.ifBlank { null },
                    whiteLabel = s.whiteLabel,
                ),
                palette = Palette.HOUSE,
                photos = photos,
                qrText = Qr.galleryUrl(s.galleryBase, session.id),
                logo = ScoochMark.bitmap(600),
                photoFilter = look?.let { ColorMatrixColorFilter(it) },
                type = type,
            )
            val out = store.sheet(session.id)
            val sheet = PrintRenderer.render(job)
            out.outputStream().use { sheet.compress(Bitmap.CompressFormat.PNG, 100, it) }
            out
        }
    }

    companion object {
        fun today(): String = LocalDate.now().format(DateTimeFormatter.ofPattern("EEE d MMM yyyy", Locale.ENGLISH))
    }
}
