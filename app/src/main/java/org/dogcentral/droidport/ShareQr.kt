package org.dogcentral.droidport

import android.graphics.Bitmap
import android.graphics.Color
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.unit.dp
import com.google.zxing.BarcodeFormat
import com.google.zxing.qrcode.QRCodeWriter
import java.net.URI

fun shareCode(url: String): Bitmap {
    val uri = URI(url)
    require(uri.scheme == "https" && uri.host != null && uri.port == 8443 &&
        uri.rawUserInfo == null && uri.rawQuery == null && uri.rawFragment == null &&
        (uri.rawPath.isEmpty() || uri.rawPath == "/"))
    val matrix = QRCodeWriter().encode(url, BarcodeFormat.QR_CODE, 512, 512)
    val pixels = IntArray(matrix.width * matrix.height) { i ->
        if (matrix[i % matrix.width, i / matrix.width]) Color.BLACK else Color.WHITE
    }
    return Bitmap.createBitmap(pixels, matrix.width, matrix.height, Bitmap.Config.ARGB_8888)
}

@Composable fun ShareQr(url: String, modifier: Modifier = Modifier) {
    val code = remember(url) { runCatching { shareCode(url).asImageBitmap() }.getOrNull() }
    if (code != null) Image(code, "iPhone으로 스캔할 접속 QR 코드", modifier.size(196.dp))
}
