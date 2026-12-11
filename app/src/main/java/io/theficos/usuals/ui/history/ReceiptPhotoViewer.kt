package io.theficos.usuals.ui.history

import android.graphics.Bitmap
import androidx.compose.foundation.Image
import androidx.compose.foundation.gestures.rememberTransformableState
import androidx.compose.foundation.gestures.transformable
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import io.theficos.usuals.R

internal fun boundedReceiptOffset(bitmapWidth: Int, bitmapHeight: Int, size: IntSize, zoom: Float, offset: Offset): Offset {
    if (size.width == 0 || size.height == 0) return Offset.Zero
    val fit = minOf(size.width.toFloat() / bitmapWidth, size.height.toFloat() / bitmapHeight)
    val horizontal = ((bitmapWidth * fit * zoom - size.width) / 2).coerceAtLeast(0f)
    val vertical = ((bitmapHeight * fit * zoom - size.height) / 2).coerceAtLeast(0f)
    return Offset(offset.x.coerceIn(-horizontal, horizontal), offset.y.coerceIn(-vertical, vertical))
}

@Composable
internal fun ReceiptPhotoViewer(bitmap: Bitmap, image: io.theficos.usuals.llm.ModelImage? = null, close: () -> Unit) {
    var zoom by rememberSaveable { mutableFloatStateOf(1f) }
    val detailed by rememberReceiptBitmap(if (zoom > 1.5f) image else null, maxSide = 4096)
    val displayed = detailed ?: bitmap
    var x by rememberSaveable { mutableFloatStateOf(0f) }
    var y by rememberSaveable { mutableFloatStateOf(0f) }
    var size by remember { mutableStateOf(IntSize.Zero) }
    fun move(scale: Float = zoom, offset: Offset = Offset(x, y)) {
        zoom = scale.coerceIn(1f, 8f)
        val bounded = boundedReceiptOffset(bitmap.width, bitmap.height, size, zoom, offset)
        x = bounded.x; y = bounded.y
    }
    LaunchedEffect(size, zoom) { move() }
    val transform = rememberTransformableState { scale, pan, _ -> move(zoom * scale, Offset(x + pan.x, y + pan.y)) }
    Dialog(onDismissRequest = close, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
            Column(Modifier.fillMaxSize().safeDrawingPadding()) {
                Box(Modifier.fillMaxWidth().weight(1f).onSizeChanged { size = it }.clipToBounds().transformable(transform).testTag("receipt_full_photo")) {
                    Image(displayed.asImageBitmap(), stringResource(R.string.receipt_preview), Modifier.fillMaxSize().graphicsLayer {
                        scaleX = zoom; scaleY = zoom; translationX = x; translationY = y
                    }, contentScale = ContentScale.Fit)
                    FilledIconButton(onClick = close, modifier = Modifier.align(Alignment.TopEnd).padding(16.dp).testTag("receipt_photo_close")) {
                        Icon(Icons.Outlined.Close, stringResource(R.string.recipe_close))
                    }
                }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.Center) {
                    IconButton(onClick = { move(zoom / 1.5f) }, enabled = zoom > 1f) { Icon(Icons.Outlined.ZoomOut, stringResource(R.string.receipt_zoom_out)) }
                    TextButton(onClick = { move(1f, Offset.Zero) }) { Text(stringResource(R.string.receipt_zoom_reset)) }
                    IconButton(onClick = { move(zoom * 1.5f) }, enabled = zoom < 8f) { Icon(Icons.Outlined.ZoomIn, stringResource(R.string.receipt_zoom_in)) }
                }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.Center) {
                    IconButton(onClick = { move(offset = Offset(x + size.width / 2f, y)) }) { Icon(Icons.Outlined.ArrowBack, stringResource(R.string.receipt_pan_left)) }
                    IconButton(onClick = { move(offset = Offset(x, y + size.height / 2f)) }) { Icon(Icons.Outlined.ArrowUpward, stringResource(R.string.receipt_pan_up)) }
                    IconButton(onClick = { move(offset = Offset(x, y - size.height / 2f)) }) { Icon(Icons.Outlined.ArrowDownward, stringResource(R.string.receipt_pan_down)) }
                    IconButton(onClick = { move(offset = Offset(x - size.width / 2f, y)) }) { Icon(Icons.Outlined.ArrowForward, stringResource(R.string.receipt_pan_right)) }
                }
            }
        }
    }
}
