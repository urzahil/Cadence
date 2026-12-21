package rocks.urzahil.cadence.playback

import android.content.ContentProvider
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.database.Cursor
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.util.Log
import okhttp3.Request
import rocks.urzahil.cadence.CadenceApplication
import java.io.File
import java.io.FileNotFoundException
import java.io.IOException
import java.security.MessageDigest

/**
 * Serves show and episode artwork to Android Auto. Auto's browse lists only load images from
 * `content://` URIs, not from the web, so each artwork URL is wrapped in one of ours: the image
 * is downloaded once, scaled down to a size a car screen needs, and kept in the cache.
 *
 * Not exported. Auto reads it through a per-URI read grant that [MediaLibraryTree] gives the
 * package browsing the library, so no other app can use the provider to fetch URLs.
 */
class ArtworkProvider : ContentProvider() {

    override fun onCreate(): Boolean = true

    override fun getType(uri: Uri): String = MIME_TYPE

    override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor {
        if (mode != "r") throw SecurityException("Artwork is read-only")
        val remote = uri.getQueryParameter(PARAM_URL)
            ?.let(Uri::parse)
            ?.takeIf { it.scheme == "https" || it.scheme == "http" }
            ?: throw FileNotFoundException("No artwork URL in $uri")
        val context = context ?: throw FileNotFoundException("Provider not attached")
        val file = cachedFile(context, remote.toString())
        if (!file.exists()) {
            try {
                download(context, remote.toString(), file)
            } catch (e: IOException) {
                Log.w(TAG, "Couldn't fetch artwork for Android Auto", e)
                throw FileNotFoundException("Couldn't fetch artwork")
            }
        }
        return ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)
    }

    /**
     * Downloads [url], scales it to at most [MAX_EDGE_PX] on its longer side and writes it to
     * [target]. Written next to it first and renamed, so a half-written file is never served.
     */
    private fun download(context: Context, url: String, target: File) {
        val client = (context.applicationContext as CadenceApplication).container.okHttpClient
        val bytes = client.newCall(Request.Builder().url(url).build()).execute().use { response ->
            if (!response.isSuccessful) throw IOException("HTTP ${response.code}")
            val body = response.body
            val length = body.contentLength()
            if (length > MAX_DOWNLOAD_BYTES) throw IOException("Artwork too large ($length bytes)")
            // Buffers up to one byte past the limit: true means there was more than allowed.
            val source = body.source()
            if (source.request(MAX_DOWNLOAD_BYTES + 1L)) throw IOException("Artwork too large")
            source.readByteArray()
        }

        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) throw IOException("Not an image")
        var sample = 1
        while (maxOf(bounds.outWidth, bounds.outHeight) / (sample * 2) >= MAX_EDGE_PX) sample *= 2
        val decoded = BitmapFactory.decodeByteArray(
            bytes, 0, bytes.size, BitmapFactory.Options().apply { inSampleSize = sample }
        ) ?: throw IOException("Not an image")
        val longest = maxOf(decoded.width, decoded.height)
        val scaled = if (longest > MAX_EDGE_PX) {
            val factor = MAX_EDGE_PX.toFloat() / longest
            Bitmap.createScaledBitmap(
                decoded,
                (decoded.width * factor).toInt().coerceAtLeast(1),
                (decoded.height * factor).toInt().coerceAtLeast(1),
                true
            ).also { if (it !== decoded) decoded.recycle() }
        } else {
            decoded
        }

        target.parentFile?.mkdirs()
        val temp = File(target.parentFile, "${target.name}.tmp-${System.nanoTime()}")
        try {
            temp.outputStream().use { out ->
                if (!scaled.compress(Bitmap.CompressFormat.JPEG, JPEG_QUALITY, out)) {
                    throw IOException("Couldn't encode artwork")
                }
            }
            if (!temp.renameTo(target) && !target.exists()) throw IOException("Couldn't store artwork")
        } finally {
            scaled.recycle()
            temp.delete()
        }
        pruneCache(target.parentFile)
    }

    /** Keeps the cache to the most recent [MAX_CACHED_FILES] images. */
    private fun pruneCache(dir: File?) {
        val files = dir?.listFiles { file -> file.isFile && !file.name.contains(".tmp-") } ?: return
        if (files.size <= MAX_CACHED_FILES) return
        files.sortedByDescending { it.lastModified() }
            .drop(MAX_CACHED_FILES)
            .forEach { it.delete() }
    }

    override fun query(
        uri: Uri,
        projection: Array<out String>?,
        selection: String?,
        selectionArgs: Array<out String>?,
        sortOrder: String?
    ): Cursor? = null

    override fun insert(uri: Uri, values: ContentValues?): Uri? = null
    override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int = 0
    override fun update(
        uri: Uri,
        values: ContentValues?,
        selection: String?,
        selectionArgs: Array<out String>?
    ): Int = 0

    companion object {
        private const val TAG = "ArtworkProvider"
        private const val PARAM_URL = "u"
        private const val MIME_TYPE = "image/jpeg"
        private const val MAX_EDGE_PX = 512
        private const val JPEG_QUALITY = 90
        private const val MAX_DOWNLOAD_BYTES = 15 * 1024 * 1024
        private const val MAX_CACHED_FILES = 300

        private fun authority(context: Context) = "${context.packageName}.artwork"

        private fun cachedFile(context: Context, url: String): File {
            val digest = MessageDigest.getInstance("SHA-256").digest(url.toByteArray())
            val name = digest.joinToString("") { "%02x".format(it) }
            return File(File(context.cacheDir, "auto-artwork"), "$name.jpg")
        }

        /**
         * Our `content://` URI for the image at [remote], readable by [packageName]; null for
         * anything that isn't a web URL. The grant lasts until the device restarts.
         */
        fun uriFor(context: Context, remote: Uri, packageName: String): Uri? {
            if (remote.scheme != "https" && remote.scheme != "http") return null
            val uri = Uri.Builder()
                .scheme("content")
                .authority(authority(context))
                .appendPath("art")
                .appendQueryParameter(PARAM_URL, remote.toString())
                .build()
            if (packageName != context.packageName) {
                context.grantUriPermission(packageName, uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            return uri
        }
    }
}
