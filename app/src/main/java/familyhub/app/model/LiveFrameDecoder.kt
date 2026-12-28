package familyhub.app.model

import android.graphics.BitmapFactory
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap

/**
 * One frame of a live screen as a picture (`LiveFrameDecoder` of `fh:ios/HubKit/Sources/HubKit/Live/LiveFrames.swift`),
 * null for bytes that do not decode. Called off the main thread, with a JPEG whose size the queue has checked
 * ([familyhub.hubkit.live.LiveJpeg.fits]); the picture stays in memory only.
 */
internal fun decodeLiveFrame(jpeg: ByteArray): ImageBitmap? = try {
    BitmapFactory.decodeByteArray(jpeg, 0, jpeg.size)?.asImageBitmap()?.also { it.prepareToDraw() }
} catch (_: OutOfMemoryError) {
    // The largest frame is 64 MB decoded: a phone short of memory skips it and draws the next one.
    null
}
