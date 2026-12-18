package familyhub.app.ui.family

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.WriterException
import com.google.zxing.qrcode.QRCodeWriter
import com.google.zxing.qrcode.decoder.ErrorCorrectionLevel

/**
 * A QR code, made by ZXing's encoder (`QRCode` of `fh:ios/FamilyHub/UI/Family/FamilyParts.swift`, family-hub v1.11.0,
 * which uses Core Image's generator at error correction level M).
 */
object QrCode {
    /** The code's modules: [size] by [size], `true` for a dark one. No quiet zone. */
    class Modules internal constructor(val size: Int, private val dark: BooleanArray) {
        operator fun get(x: Int, y: Int): Boolean = dark[y * size + x]
    }

    /** The modules of [text], at error correction level M; null for text that does not fit. */
    fun modules(text: String): Modules? {
        val hints = mapOf(
            EncodeHintType.ERROR_CORRECTION to ErrorCorrectionLevel.M,
            EncodeHintType.CHARACTER_SET to "UTF-8",
            EncodeHintType.MARGIN to 0,
        )
        val matrix = try {
            QRCodeWriter().encode(text, BarcodeFormat.QR_CODE, 0, 0, hints)
        } catch (_: WriterException) {
            return null
        } catch (_: IllegalArgumentException) {
            return null
        }
        val size = matrix.width
        val dark = BooleanArray(size * size) { matrix[it % size, it / size] }
        return Modules(size, dark)
    }
}

/** The quiet zone a reader needs around a code, in modules (ISO/IEC 18004). */
private const val QUIET_ZONE_MODULES = 4

/**
 * A QR code, black on white whatever the appearance, so every camera reads it (`QRCodeView`). [label] is what a screen
 * reader says.
 */
@Composable
fun QrCodeView(text: String, label: String, modifier: Modifier = Modifier, size: Dp = 200.dp) {
    val modules = remember(text) { QrCode.modules(text) }
    Canvas(
        modifier
            .clip(RoundedCornerShape(16.dp))
            .background(Color.White)
            .padding(12.dp)
            .size(size)
            .semantics {
                contentDescription = label
                role = Role.Image
            },
    ) {
        if (modules == null) return@Canvas
        val cells = modules.size + 2 * QUIET_ZONE_MODULES
        val cell = this.size.minDimension / cells
        for (y in 0 until modules.size) {
            for (x in 0 until modules.size) {
                if (modules[x, y]) {
                    drawRect(
                        Color.Black,
                        topLeft = Offset((x + QUIET_ZONE_MODULES) * cell, (y + QUIET_ZONE_MODULES) * cell),
                        // A hair over the cell, so that no seam shows between two dark ones.
                        size = Size(cell + 0.5f, cell + 0.5f),
                    )
                }
            }
        }
    }
}
