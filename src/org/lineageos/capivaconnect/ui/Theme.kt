// SPDX-License-Identifier: GPL-3.0-or-later
package org.lineageos.capivaconnect.ui

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalContext
import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.qrcode.QRCodeWriter

/** The system's wallpaper colors, light or dark with the system setting, like the other PC apps. */
private val SCHEMES: Map<Boolean, (Context) -> ColorScheme> = mapOf(false to ::dynamicLightColorScheme, true to ::dynamicDarkColorScheme)

@Composable
fun CapivaConnectTheme(content: @Composable () -> Unit) {
    val scheme = SCHEMES.getValue(isSystemInDarkTheme())(LocalContext.current)
    MaterialTheme(colorScheme = scheme, content = content)
}

/** Where the phone app is: its store page, shown as a QR code to scan with the phone. */
object PhoneApp {
    const val STORE_URL = "https://play.google.com/store/apps/details?id=br.com.capivapp.connect"

    /** A QR code of [text], drawn here (zxing): no network needed. Dark modules on white, as scanners expect. */
    fun buildQrCode(text: String, size: Int): Bitmap {
        val hints = mapOf(EncodeHintType.MARGIN to 1)
        val bits = QRCodeWriter().encode(text, BarcodeFormat.QR_CODE, size, size, hints)
        val pixels = IntArray(size * size) { index -> if (bits.get(index % size, index / size)) Color.BLACK else Color.WHITE }
        return Bitmap.createBitmap(pixels, size, size, Bitmap.Config.ARGB_8888)
    }
}
