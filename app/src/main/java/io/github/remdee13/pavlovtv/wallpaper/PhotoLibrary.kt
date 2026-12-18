package io.github.remdee13.pavlovtv.wallpaper

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.net.Uri
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import io.github.remdee13.pavlovtv.data.Http
import java.io.File
import java.io.InputStream
import kotlin.math.max
import kotlin.math.min

/** Where a favorite came from: its credit line and, for a saved wallpaper, the address it was saved from. */
@Serializable
private data class PhotoMeta(val caption: String = "", val url: String = "")

/**
 * Favorites: wallpapers saved with the heart button, photos sent from a phone, pictures
 * imported from TV storage or USB. Kept on the TV, so they also work offline.
 */
class PhotoLibrary(private val context: Context) {
    val dir = File(context.filesDir, "photos").apply { mkdirs() }
    private val metaFile = File(dir, "meta.json")
    private var meta: Map<String, PhotoMeta> = runCatching {
        Http.json.decodeFromString<Map<String, PhotoMeta>>(metaFile.readText())
    }.getOrDefault(emptyMap())
    private val _sources = MutableStateFlow(sourcesOf(meta))

    /** Addresses of the online pictures already saved, to fill in the heart. */
    val sources: StateFlow<Set<String>> = _sources
    private val _photos = MutableStateFlow(scan())
    val photos: StateFlow<List<File>> = _photos

    private fun scan(): List<File> =
        dir.listFiles { f -> f.isFile && f.extension == "jpg" }?.sortedByDescending { it.lastModified() }.orEmpty()

    fun delete(file: File) {
        if (file.parentFile == dir) file.delete()
        editMeta { it - file.name }
        _photos.value = scan()
    }

    /** Credit line to show with [file], e.g. the photographer and license of a saved wallpaper. */
    fun caption(file: File): String = synchronized(this) { meta[file.name]?.caption.orEmpty() }

    /** The favorite saved from [url], if there is one. */
    fun savedFrom(url: String): File? = synchronized(this) {
        meta.entries.firstOrNull { it.value.url == url }?.let { File(dir, it.key) }?.takeIf { it.exists() }
    }

    /** Saves an online picture with its credit. [bytes] fetches it; returns null if that fails. */
    suspend fun saveRemote(url: String, caption: String, bytes: suspend () -> ByteArray): File? {
        savedFrom(url)?.let { return it }
        val data = runCatching { bytes() }.getOrNull() ?: return null
        // A full disk must not crash the launcher: the heart just reports it failed.
        val file = runCatching { import { data.inputStream() } }.getOrNull() ?: return null
        editMeta { it + (file.name to PhotoMeta(caption, url)) }
        return file
    }

    private fun editMeta(change: (Map<String, PhotoMeta>) -> Map<String, PhotoMeta>) = synchronized(this) {
        meta = change(meta)
        _sources.value = sourcesOf(meta)
        // Write aside and rename: a TV unplugged mid-write keeps the old list instead of an empty one.
        runCatching {
            val temp = File(dir, "meta.json.tmp")
            temp.writeText(Http.json.encodeToString(meta))
            if (!temp.renameTo(metaFile)) temp.delete()
        }
    }

    private fun sourcesOf(meta: Map<String, PhotoMeta>) = meta.values.map { it.url }.filter { it.isNotEmpty() }.toSet()

    /** Decodes, shrinks to at most 1920 px on the long side and stores as JPEG. */
    suspend fun import(rotationDegrees: Int = 0, open: () -> InputStream?): File? = withContext(Dispatchers.IO) {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        // A bounds-only decode always returns null: only the sizes it fills in tell if this is a picture.
        (open() ?: return@withContext null).use { BitmapFactory.decodeStream(it, null, bounds) }
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return@withContext null
        var sample = 1
        while (max(bounds.outWidth, bounds.outHeight) / (sample * 2) >= MAX_SIDE) sample *= 2
        val options = BitmapFactory.Options().apply {
            inSampleSize = sample
            inPreferredConfig = Bitmap.Config.ARGB_8888
        }
        val decoded = open()?.use { BitmapFactory.decodeStream(it, null, options) } ?: return@withContext null
        val scale = min(1f, MAX_SIDE.toFloat() / max(decoded.width, decoded.height))
        val matrix = Matrix().apply {
            if (scale < 1f) postScale(scale, scale)
            if (rotationDegrees != 0) postRotate(rotationDegrees.toFloat())
        }
        val output = if (matrix.isIdentity) decoded else Bitmap.createBitmap(decoded, 0, 0, decoded.width, decoded.height, matrix, true)
        val file = File(dir, "photo_${System.currentTimeMillis()}.jpg")
        file.outputStream().use { output.compress(Bitmap.CompressFormat.JPEG, 90, it) }
        if (output !== decoded) output.recycle()
        decoded.recycle()
        _photos.value = scan()
        file
    }

    suspend fun importUri(uri: Uri, rotationDegrees: Int = 0): File? =
        import(rotationDegrees) { context.contentResolver.openInputStream(uri) }

    suspend fun importBytes(bytes: ByteArray): File? = import { bytes.inputStream() }

    companion object {
        const val MAX_SIDE = 1920
    }
}
