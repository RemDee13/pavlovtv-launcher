package io.github.remdee13.pavlovtv.data

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.withContext
import java.io.File
import java.io.InputStream
import java.util.Base64

/**
 * Pictures the user chose for app tiles in place of the app's own banner: from the phone or from
 * the favorite pictures. Cropped to the tile's 16:9 and shrunk when saved, then kept on the TV
 * as one JPEG per app, named after the app so nothing else needs to remember which is which.
 */
class AppCovers(context: Context) {
    val dir = File(context.filesDir, "covers").apply { mkdirs() }
    private val _versions = MutableStateFlow(scan())

    /** App key to when its cover was saved: tiles draw again when it changes. */
    val versions: StateFlow<Map<String, Long>> = _versions

    fun file(key: String): File? = File(dir, fileName(key)).takeIf { it.isFile }

    fun version(key: String): Long = _versions.value[key] ?: 0L

    /** Crops [open]'s picture to 16:9 around its middle and saves it as [key]'s cover. */
    suspend fun save(key: String, open: () -> InputStream?): File? = withContext(Dispatchers.IO) {
        runCatching {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            (open() ?: return@runCatching null).use { BitmapFactory.decodeStream(it, null, bounds) }
            if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return@runCatching null
            val options = BitmapFactory.Options().apply {
                inSampleSize = sampleSize(bounds.outWidth, bounds.outHeight)
                inPreferredConfig = Bitmap.Config.ARGB_8888
            }
            val decoded = open()?.use { BitmapFactory.decodeStream(it, null, options) } ?: return@runCatching null
            val (x, y, w, h) = crop(decoded.width, decoded.height)
            val cut = Bitmap.createBitmap(decoded, x, y, w, h)
            val out = Bitmap.createScaledBitmap(cut, WIDTH, HEIGHT, true)
            // Write aside and rename: a TV unplugged mid-write keeps the old cover.
            val target = File(dir, fileName(key))
            val temp = File(dir, target.name + ".tmp")
            temp.outputStream().use { out.compress(Bitmap.CompressFormat.JPEG, 90, it) }
            if (out !== cut) out.recycle()
            if (cut !== decoded) cut.recycle()
            decoded.recycle()
            if (!temp.renameTo(target)) {
                temp.delete()
                return@runCatching null
            }
            _versions.value = scan()
            target
        }.getOrNull()
    }

    suspend fun save(key: String, bytes: ByteArray): File? = save(key) { bytes.inputStream() }

    suspend fun save(key: String, picture: File): File? = save(key) { picture.inputStream() }

    /** Back to the app's own banner. */
    fun remove(key: String) {
        File(dir, fileName(key)).delete()
        _versions.value = scan()
    }

    /** The cover at the size a tile draws it, or null if there is none or it can't be read. */
    fun load(key: String, width: Int, height: Int): Bitmap? {
        val file = file(key) ?: return null
        return runCatching {
            val decoded = BitmapFactory.decodeFile(file.path) ?: return null
            if (decoded.width == width && decoded.height == height) return decoded
            Bitmap.createScaledBitmap(decoded, width, height, true).also { if (it !== decoded) decoded.recycle() }
        }.getOrNull()
    }

    private fun scan(): Map<String, Long> =
        dir.listFiles { f -> f.isFile && f.name.endsWith(EXTENSION) }.orEmpty()
            .mapNotNull { f -> keyOf(f.name)?.let { it to f.lastModified() } }
            .toMap()

    companion object {
        /** Twice the tile at 1080p: sharp when the tile grows on focus, small on a 1 GB TV. */
        const val WIDTH = 640
        const val HEIGHT = 360
        private const val EXTENSION = ".jpg"
        private val encoder = Base64.getUrlEncoder().withoutPadding()
        private val decoder = Base64.getUrlDecoder()

        /** The app's key in a form any file system takes, and back. */
        fun fileName(key: String): String = encoder.encodeToString(key.toByteArray(Charsets.UTF_8)) + EXTENSION

        fun keyOf(name: String): String? =
            if (!name.endsWith(EXTENSION)) null else runCatching { String(decoder.decode(name.removeSuffix(EXTENSION)), Charsets.UTF_8) }.getOrNull()

        /** The widest 16:9 part around the middle: x, y, width, height. */
        fun crop(width: Int, height: Int): List<Int> {
            val w = minOf(width, height * WIDTH / HEIGHT).coerceAtLeast(1)
            val h = minOf(height, width * HEIGHT / WIDTH).coerceAtLeast(1)
            return listOf((width - w) / 2, (height - h) / 2, w, h)
        }

        /** Halves the picture while it stays at least twice the cover, so the decode stays small. */
        fun sampleSize(width: Int, height: Int): Int {
            var sample = 1
            while (width / (sample * 2) >= WIDTH * 2 && height / (sample * 2) >= HEIGHT * 2) sample *= 2
            return sample
        }
    }
}
