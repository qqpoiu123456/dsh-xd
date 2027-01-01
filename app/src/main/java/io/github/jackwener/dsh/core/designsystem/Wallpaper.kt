package io.github.jackwener.dsh.core.designsystem

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.media.ExifInterface
import android.net.Uri
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.shape.RoundedCornerShape
import io.github.jackwener.dsh.core.data.WallpaperKind
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream

/**
 * 聊天背景 (设置 → 通用 → 外观): a wallpaper behind the conversation, from the phone's gallery or one of
 * the built-in gradients, dimmed by a scrim so text keeps its contrast.
 *
 * The picture is copied into app storage at a screen-sized resolution (the gallery file is never
 * referenced: the user may delete it, and the grant on the picker's URI is temporary), so it keeps
 * working offline and costs a few hundred KB.
 */
object WallpaperStore {
    /** Longest side kept: enough for a 1440p phone at 3x, without a 12 MP bitmap in memory. */
    private const val MAX_SIDE = 1620
    private const val JPEG_QUALITY = 88
    private const val DIR = "theme"

    fun dir(context: Context): File = File(context.filesDir, DIR).apply { mkdirs() }

    /** The stored picture of [name], or null when it is gone (cleared data, an abandoned file). */
    fun photo(context: Context, name: String): File? =
        name.takeIf { it.isNotBlank() }?.let { File(dir(context), File(it).name) }?.takeIf { it.isFile && it.length() > 0 }

    /**
     * Copies [uri] (a gallery picture) into app storage, downsampled to [MAX_SIDE] and upright (the
     * camera's EXIF rotation is applied: BitmapFactory alone would show it sideways).
     * Returns the new file's name, or null when the picture cannot be decoded.
     */
    fun import(context: Context, uri: Uri): String? = try {
        val resolver = context.contentResolver
        // 1. Dimensions only (no pixels allocated yet).
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        resolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) } ?: return null
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null

        // 2. EXIF orientation, read from a fresh stream (before the decode, which ignores it).
        val rotation = resolver.openInputStream(uri)?.use { input ->
            runCatching {
                when (ExifInterface(input).getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)) {
                    ExifInterface.ORIENTATION_ROTATE_90 -> 90
                    ExifInterface.ORIENTATION_ROTATE_180 -> 180
                    ExifInterface.ORIENTATION_ROTATE_270 -> 270
                    else -> 0
                }
            }.getOrDefault(0)
        } ?: 0

        // 3. Downsampled decode: a power of two keeps BitmapFactory cheap and the result is re-encoded anyway.
        val opts = BitmapFactory.Options().apply {
            inSampleSize = sampleSize(bounds.outWidth, bounds.outHeight, MAX_SIDE)
            inPreferredConfig = Bitmap.Config.ARGB_8888
        }
        val decoded = resolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, opts) } ?: return null
        val upright = if (rotation == 0) decoded else runCatching {
            Bitmap.createBitmap(decoded, 0, 0, decoded.width, decoded.height,
                Matrix().apply { postRotate(rotation.toFloat()) }, true)
        }.getOrDefault(decoded)

        val bytes = ByteArrayOutputStream().use { out ->
            upright.compress(Bitmap.CompressFormat.JPEG, JPEG_QUALITY, out)
            out.toByteArray()
        }
        if (decoded !== upright) upright.recycle()
        decoded.recycle()
        if (bytes.isEmpty()) return null

        // 4. Atomic write: a half-written wallpaper would show as a black screen after a kill.
        val name = "wp-${System.currentTimeMillis()}.jpg"
        val dir = dir(context)
        val tmp = File(dir, "$name.tmp")
        FileOutputStream(tmp).use { out -> out.write(bytes); out.fd.sync() }
        val target = File(dir, name)
        if (!tmp.renameTo(target)) { tmp.delete(); return null }
        // Older pictures are dropped: the setting only ever points at one.
        dir.listFiles { f -> f.isFile && f.name.startsWith("wp-") && f.name != name }?.forEach { it.delete() }
        name
    } catch (t: Throwable) {
        android.util.Log.w("WallpaperStore", "importing the picture failed", t)
        null
    }

    /** Removes every stored picture (背景 → 无). */
    fun clear(context: Context) {
        dir(context).listFiles()?.forEach { runCatching { it.delete() } }
    }

    private fun sampleSize(width: Int, height: Int, maxSide: Int): Int {
        var sample = 1
        var longest = maxOf(width, height)
        while (longest / 2 >= maxSide) { longest /= 2; sample *= 2 }
        return sample
    }
}

/**
 * The built-in gradients: 明暗两套色, kept low-contrast so the conversation stays the focus.
 * A `Photo` background replaces them with the user's picture.
 */
object WallpaperPresets {
    /** [kind]'s colors as a vertical gradient, tuned per theme (a dark preset is not shown on a light UI). */
    fun colors(kind: WallpaperKind, dark: Boolean): List<Color> = when (kind) {
        WallpaperKind.Night -> if (dark) listOf(Color(0xFF101A33), Color(0xFF1B1640), Color(0xFF0B0B14))
        else listOf(Color(0xFFE8ECF9), Color(0xFFDDE3F6), Color(0xFFF4F6FC))
        WallpaperKind.Mist -> if (dark) listOf(Color(0xFF0E1A1C), Color(0xFF16303A), Color(0xFF0A1214))
        else listOf(Color(0xFFEAF2F3), Color(0xFFDCE9EC), Color(0xFFF3F8F8))
        WallpaperKind.Sand -> if (dark) listOf(Color(0xFF231A12), Color(0xFF3A2A18), Color(0xFF120E0A))
        else listOf(Color(0xFFFBF3E6), Color(0xFFF3E3CB), Color(0xFFFDF8F0))
        else -> emptyList()
    }

    /** The accent glow drawn over the gradient (top-left), giving the flat ramp some depth. */
    fun glow(kind: WallpaperKind, dark: Boolean): Color = when (kind) {
        WallpaperKind.Night -> if (dark) Color(0x663B82F6) else Color(0x33FFFFFF)
        WallpaperKind.Mist -> if (dark) Color(0x5532C6B8) else Color(0x33FFFFFF)
        WallpaperKind.Sand -> if (dark) Color(0x55E0A552) else Color(0x33FFFFFF)
        else -> Color.Transparent
    }
}

/**
 * Draws [kind] behind [content] and dims it by [dim] (0…0.8). The app's surfaces are translucent while
 * a background is on ([DshTheme]), so the picture shows through around cards instead of behind them.
 */
@Composable
fun DshBackdrop(kind: WallpaperKind, photoName: String, dim: Float, content: @Composable () -> Unit) {
    if (kind == WallpaperKind.None) { content(); return }
    val dark = Dsh.colors.isDark
    val context = LocalContext.current
    val file = remember(photoName) { WallpaperStore.photo(context, photoName) }
    val bitmap by rememberWallpaper(file)
    val scrim = dim.coerceIn(0f, 0.8f)
    Box(Modifier.fillMaxSize().drawBehind {
        if (kind == WallpaperKind.Photo && bitmap != null) {
            drawPhoto(bitmap!!)
        } else {
            val colors = WallpaperPresets.colors(if (kind == WallpaperKind.Photo) WallpaperKind.Night else kind, dark)
            if (colors.isNotEmpty()) {
                drawRect(Brush.verticalGradient(colors))
                drawCircle(WallpaperPresets.glow(kind, dark), radius = size.maxDimension * 0.7f, center = Offset(size.width * 0.15f, size.height * 0.05f))
            }
        }
        if (scrim > 0f) drawRect(Color.Black.copy(alpha = scrim))
    }) { content() }
}

/** Crop-fills the screen with [bitmap] (the wallpaper is already screen-sized, so this is a cheap blit). */
private fun DrawScope.drawPhoto(bitmap: ImageBitmap) {
    val scale = maxOf(size.width / bitmap.width, size.height / bitmap.height)
    val w = bitmap.width * scale
    val h = bitmap.height * scale
    drawImage(bitmap, dstOffset = androidx.compose.ui.unit.IntOffset(((size.width - w) / 2f).toInt(), ((size.height - h) / 2f).toInt()),
        dstSize = androidx.compose.ui.unit.IntSize(w.toInt(), h.toInt()))
}

/** Loads the wallpaper off the main thread, keyed by the file (a new picture = a new decode). */
@Composable
fun rememberWallpaper(file: File?): androidx.compose.runtime.State<ImageBitmap?> = produceState<ImageBitmap?>(null, file?.path, file?.lastModified()) {
    value = if (file == null) null else withContext(Dispatchers.IO) {
        runCatching {
            // RGB_565: a wallpaper needs no alpha, and this halves the bitmap's memory.
            val opts = BitmapFactory.Options().apply { inPreferredConfig = Bitmap.Config.RGB_565 }
            BitmapFactory.decodeFile(file.path, opts)?.asImageBitmap()
        }.getOrNull()
    }
}

/** A small preview tile for the picker: the preset's gradient, or the stored picture. */
@Composable
fun WallpaperSwatch(kind: WallpaperKind, photoName: String, selected: Boolean, modifier: Modifier = Modifier, onClick: () -> Unit) {
    val dark = Dsh.colors.isDark
    val c = Dsh.colors
    val context = LocalContext.current
    val file = remember(photoName) { WallpaperStore.photo(context, photoName) }
    val bitmap by rememberWallpaper(file)
    val shape = RoundedCornerShape(10.dp)
    Box(
        modifier.size(52.dp, 68.dp)
            .clip(shape)
            .then(if (selected) Modifier.hairline(shape, c.brandPrimary) else Modifier.hairline(shape, c.borderL2))
            .drawBehind {
                if (kind == WallpaperKind.Photo) {
                    if (bitmap != null) drawPhoto(bitmap!!) else drawRect(c.bgLayer3)
                } else if (kind == WallpaperKind.None) {
                    drawRect(c.bgBase)
                    drawRect(if (dark) Color(0xFF101216) else Color(0xFFF7F7F8))
                } else {
                    drawRect(Brush.verticalGradient(WallpaperPresets.colors(kind, dark)))
                    drawCircle(WallpaperPresets.glow(kind, dark), radius = size.maxDimension * 0.7f, center = Offset(size.width * 0.2f, 0f))
                }
            }
            .pressable(onClick, shape),
    ) {}
}
