package com.streamflixreborn.streamflix.kids

import android.content.Context
import android.widget.ImageView
import com.bumptech.glide.Glide
import com.bumptech.glide.Priority
import com.bumptech.glide.load.engine.DiskCacheStrategy
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runInterruptible

internal object KidArtwork {
    @Volatile private var existingFiles: Map<String, java.io.File> = emptyMap()

    fun indexExistingFiles(context: Context, urls: List<String>) {
        val directory = java.io.File(context.noBackupFilesDir, "kidflix-artwork")
        val names = directory.list()?.toHashSet().orEmpty()
        if (names.isEmpty()) return
        val digest = java.security.MessageDigest.getInstance("SHA-256")
        val digits = "0123456789abcdef"
        existingFiles = urls.distinct().mapNotNull { url ->
            val key = buildString(64) {
                for (byte in digest.digest(url.toByteArray(Charsets.UTF_8))) {
                    append(digits[(byte.toInt() and 255) ushr 4])
                    append(digits[byte.toInt() and 15])
                }
            }
            if (key in names) url to java.io.File(directory, key) else null
        }.toMap()
    }

    fun source(url: String?) = existingFiles[url] ?: url

    private fun request(manager: com.bumptech.glide.RequestManager, context: Context, url: String?, hero: Boolean, priority: Priority) =
        manager.asBitmap().load(source(url))
            .diskCacheStrategy(if (url in existingFiles) DiskCacheStrategy.NONE else DiskCacheStrategy.DATA)
            .override(if (hero) 1280 else context.resources.displayMetrics.widthPixels / 4)
            .dontTransform().dontAnimate().priority(priority)

    fun bind(view: ImageView, url: String?, hero: Boolean = false, loaded: ((Boolean) -> Unit)? = null) {
        val builder = request(Glide.with(view), view.context, url, hero, Priority.HIGH)
        val measure = android.util.Log.isLoggable("KidFlixPerf", android.util.Log.DEBUG)
        if (measure || loaded != null) {
            val start = android.os.SystemClock.elapsedRealtime()
            builder.listener(object : com.bumptech.glide.request.RequestListener<android.graphics.Bitmap> {
                override fun onLoadFailed(e: com.bumptech.glide.load.engine.GlideException?, model: Any?,
                    target: com.bumptech.glide.request.target.Target<android.graphics.Bitmap>, first: Boolean): Boolean {
                    loaded?.invoke(false)
                    return false
                }
                override fun onResourceReady(resource: android.graphics.Bitmap, model: Any,
                    target: com.bumptech.glide.request.target.Target<android.graphics.Bitmap>?,
                    dataSource: com.bumptech.glide.load.DataSource, first: Boolean): Boolean {
                    if (measure) android.util.Log.d("KidFlixPerf", "Artwork $dataSource in ${android.os.SystemClock.elapsedRealtime() - start} ms")
                    loaded?.invoke(true)
                    return false
                }
            })
        }
        builder.into(view)
    }
    fun bindHero(view: ImageView, url: String?) {
        request(Glide.with(view), view.context, url, true, Priority.IMMEDIATE)
            .listener(object : com.bumptech.glide.request.RequestListener<android.graphics.Bitmap> {
                override fun onLoadFailed(e: com.bumptech.glide.load.engine.GlideException?, model: Any?,
                    target: com.bumptech.glide.request.target.Target<android.graphics.Bitmap>, first: Boolean): Boolean {
                    android.util.Log.w("KidFlix", "Hero artwork unavailable")
                    return false
                }

                override fun onResourceReady(resource: android.graphics.Bitmap, model: Any,
                    target: com.bumptech.glide.request.target.Target<android.graphics.Bitmap>?,
                    dataSource: com.bumptech.glide.load.DataSource, first: Boolean): Boolean {
                    return false
                }
            }).into(view)
    }

    suspend fun prepare(context: Context, url: String, hero: Boolean = false) {
        val target = request(Glide.with(context.applicationContext), context, url, hero, Priority.LOW).submit()
        try {
            runInterruptible(Dispatchers.IO) { target.get() }
        } catch (_: java.util.concurrent.ExecutionException) {
            // A missing image leaves the title visible.
        } finally {
            Glide.with(context.applicationContext).clear(target)
        }
    }
}
