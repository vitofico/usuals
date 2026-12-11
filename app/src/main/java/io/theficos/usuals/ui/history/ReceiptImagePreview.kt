package io.theficos.usuals.ui.history

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.compose.runtime.*
import io.theficos.usuals.llm.ModelImage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** One owner shares the sampled preview between review and correction surfaces. */
@Composable
internal fun rememberReceiptBitmap(image: ModelImage?, maxSide: Int = 1600): State<Bitmap?> {
    val bitmap = produceState<Bitmap?>(null, image, maxSide) {
        value = null
        var decoded: Bitmap? = null
        try { if (image != null) value = withContext(Dispatchers.IO) {
            val bytes = image.bytes()
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
            var sample = 1
            while (maxOf(bounds.outWidth, bounds.outHeight) / sample > maxSide) sample *= 2
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, BitmapFactory.Options().apply { inSampleSize = sample }).also { decoded = it }
        } } catch (cancelled: kotlinx.coroutines.CancellationException) { decoded?.recycle(); throw cancelled }
    }
    DisposableEffect(bitmap.value) { val held = bitmap.value; onDispose { held?.recycle() } }
    return bitmap
}
