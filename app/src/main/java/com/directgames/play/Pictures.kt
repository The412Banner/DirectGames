package com.directgames.play

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ImageDecoder
import android.util.LruCache
import com.directgames.R
import com.directgames.core.Paths
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.math.BigInteger
import java.nio.ByteBuffer
import java.security.MessageDigest

/** A picture of the user's or of a shared layout. Its name comes from what is in it, so layouts with the same one keep it once. */
class Picture private constructor(val name: String, private val data: ByteArray?) {
    constructor(data: ByteArray) : this(BigInteger(1, MessageDigest.getInstance("SHA-1").digest(data)).toString(16).padStart(40, '0'), data)

    val file get() = File(folder, "$name.png")
    val bytes: ByteArray get() = data ?: file.readBytes()
    /** Only in memory so far, or inside a layout's file. */
    val loose get() = data != null

    fun keep(): Picture {
        if (data != null && file.length() != data.size.toLong()) {
            folder.mkdirs()
            val part = File(folder, "$name.part")
            part.writeBytes(data)
            if (!part.renameTo(file)) throw IOException("The picture could not be kept")
        }
        return Picture(name, null)
    }

    override fun equals(other: Any?) = other is Picture && other.name == name
    override fun hashCode() = name.hashCode()

    companion object {
        /** More than a button shows on any phone. */
        const val SIDE = 512
        private val folder get() = File(Paths.files, "layouts/pictures")

        fun kept(name: String): Picture? = if (Regex("[0-9a-f]{40}").matches(name)) Picture(name, null) else null
        /** Everything the user's layouts have, the newest first. */
        fun all(): List<Picture> = folder.listFiles().orEmpty().filter { it.extension == "png" }.sortedByDescending { it.lastModified() }.mapNotNull { kept(it.nameWithoutExtension) }
        fun sweep(used: Set<String>) { for (f in folder.listFiles().orEmpty()) if (f.nameWithoutExtension !in used) f.delete() }

        /** [data] as a PNG no larger than needed; null if it is no picture. */
        fun small(data: ByteArray): Picture? = runCatching {
            var fits = false
            val b = decode(data) { fits = it.mimeType == "image/png" && maxOf(it.size.width, it.size.height) <= SIDE }
            if (fits) Picture(data) else Picture(ByteArrayOutputStream().also { b.compress(Bitmap.CompressFormat.PNG, 100, it) }.toByteArray())
        }.getOrNull()
        fun small(f: File): Picture? = if (f.length() in 1..60_000_000) small(f.readBytes()) else null

        /** Upright as the camera held it, and scaled down while it is read. */
        internal fun decode(data: ByteArray, seen: (ImageDecoder.ImageInfo) -> Unit = {}): Bitmap = ImageDecoder.decodeBitmap(ImageDecoder.createSource(ByteBuffer.wrap(data))) { d, info, _ ->
            val w = info.size.width; val h = info.size.height
            require(w.toLong() * h <= 120_000_000)
            seen(info)
            d.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
            d.setOnPartialImageListener { true }
            if (maxOf(w, h) > SIDE) d.setTargetSize((w.toLong() * SIDE / maxOf(w, h)).toInt().coerceAtLeast(1), (h.toLong() * SIDE / maxOf(w, h)).toInt().coerceAtLeast(1))
        }
    }
}

/** What is drawn on the controls, decoded once and kept while there is room. */
object Pictures {
    private val cache = object : LruCache<String, Bitmap>(48 shl 20) { override fun sizeOf(key: String, value: Bitmap) = value.allocationByteCount }

    /** The ones layouts know by a number from 1 on, as in Winlator and Bannerlator. Only their shapes count, the colour is the control's. */
    val built = listOf(
        R.drawable.control_1, R.drawable.control_2, R.drawable.control_3, R.drawable.control_4, R.drawable.control_5, R.drawable.control_6, R.drawable.control_7, R.drawable.control_8, R.drawable.control_9, R.drawable.control_10,
        R.drawable.control_11, R.drawable.control_12, R.drawable.control_13, R.drawable.control_14, R.drawable.control_15, R.drawable.control_16, R.drawable.control_17, R.drawable.control_18, R.drawable.control_19, R.drawable.control_20,
        R.drawable.control_21, R.drawable.control_22, R.drawable.control_23, R.drawable.control_24, R.drawable.control_25, R.drawable.control_26, R.drawable.control_27, R.drawable.control_28, R.drawable.control_29, R.drawable.control_30,
        R.drawable.control_31, R.drawable.control_32, R.drawable.control_33, R.drawable.control_34, R.drawable.control_35, R.drawable.control_36, R.drawable.control_37, R.drawable.control_38, R.drawable.control_39,
    )

    /** Picture number [id] of [l]; null when there is none or it cannot be read. */
    fun of(c: Context, l: Layout, id: Int): Bitmap? {
        val own = l.pictures[id]
        val key = own?.name ?: "$id"
        return cache[key] ?: runCatching {
            if (own != null) Picture.decode(own.bytes) else built.getOrNull(id - 1)?.let { BitmapFactory.decodeResource(c.resources, it, BitmapFactory.Options().apply { inScaled = false }) }
        }.getOrNull()?.also { cache.put(key, it) }
    }
}
