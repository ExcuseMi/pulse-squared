package io.github.excusemi.pulsesquared.ui.plugins

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContract
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import com.google.zxing.BarcodeFormat
import com.google.zxing.BinaryBitmap
import com.google.zxing.DecodeHintType
import com.google.zxing.MultiFormatReader
import com.google.zxing.PlanarYUVLuminanceSource
import com.google.zxing.common.HybridBinarizer
import io.github.excusemi.pulsesquared.R
import io.github.excusemi.pulsesquared.plugin.api.ScanFormat
import io.github.excusemi.pulsesquared.theme.PulseSquaredTheme
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

/**
 * The app's own code reader for a plugin's scan block ([io.github.excusemi.pulsesquared.plugin.api.UiBlock.Scan]): the
 * back camera with ZXing (open source, no Google Play services), one barcode or QR code of the formats asked, then it
 * closes with the code's text and format. The plugin gets only that: never the camera or a picture. Back or the close
 * button: nothing.
 */
class ScanActivity : ComponentActivity() {
    private val done = AtomicBoolean(false)
    private val analysis = Executors.newSingleThreadExecutor()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val formats = intent.getStringArrayListExtra(EXTRA_FORMATS).orEmpty().mapNotNull { n -> ScanFormat.entries.firstOrNull { it.name == n } }.toSet()
        val reader = MultiFormatReader().apply { setHints(ScanCodes.hints(formats)) }
        val preview = PreviewView(this)
        val providerFuture = ProcessCameraProvider.getInstance(this)
        providerFuture.addListener({
            runCatching {
                val p = Preview.Builder().build().also { it.surfaceProvider = preview.surfaceProvider }
                val a = ImageAnalysis.Builder().setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST).build()
                a.setAnalyzer(analysis) { image -> read(reader, image, formats) }
                providerFuture.get().apply { unbindAll(); bindToLifecycle(this@ScanActivity, CameraSelector.DEFAULT_BACK_CAMERA, p, a) }
            }.onFailure {
                io.github.excusemi.pulsesquared.log.AppLog.log(io.github.excusemi.pulsesquared.log.LogSource.App, "Plugin scan: camera not started (${it.javaClass.simpleName})")
                finish()
            }
        }, ContextCompat.getMainExecutor(this))
        setContent {
            PulseSquaredTheme {
                Box(Modifier.fillMaxSize().background(Color.Black)) {
                    AndroidView({ preview }, Modifier.fillMaxSize())
                    Box(Modifier.align(Alignment.Center).size(260.dp, 180.dp).border(2.dp, Color.White.copy(alpha = 0.8f), RoundedCornerShape(12.dp)))
                    Text(
                        stringResource(R.string.plugin_scan_hint), color = Color.White, style = MaterialTheme.typography.bodyMedium, textAlign = TextAlign.Center,
                        modifier = Modifier.align(Alignment.BottomCenter).fillMaxWidth().padding(24.dp).padding(bottom = 32.dp),
                    )
                    IconButton({ finish() }, Modifier.align(Alignment.TopStart).padding(12.dp).testTag("scan-close")) {
                        Icon(Icons.Filled.Close, stringResource(R.string.cancel), tint = Color.White)
                    }
                }
            }
        }
    }

    private fun read(reader: MultiFormatReader, image: ImageProxy, formats: Set<ScanFormat>) {
        image.use {
            if (done.get()) return
            val plane = it.planes[0]
            val buf = plane.buffer
            val bytes = ByteArray(buf.remaining()).also { b -> buf.get(b) }
            val source = PlanarYUVLuminanceSource(bytes, plane.rowStride, it.height, 0, 0, it.width, it.height, false)
            val result = runCatching { reader.decodeWithState(BinaryBitmap(HybridBinarizer(source))) }.getOrNull()
                ?: runCatching { reader.decodeWithState(BinaryBitmap(HybridBinarizer(source.invert()))) }.getOrNull()
            reader.reset()
            val format = result?.barcodeFormat?.let(ScanCodes::formatOf) ?: return
            if (formats.isNotEmpty() && format !in formats) return
            val text = result.text?.takeIf { t -> t.isNotEmpty() } ?: return
            if (!done.compareAndSet(false, true)) return
            runOnUiThread {
                setResult(Activity.RESULT_OK, Intent().putExtra(EXTRA_VALUE, text).putExtra(EXTRA_FORMAT, format.name))
                finish()
            }
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        analysis.shutdown()
    }

    /** Opens the reader for [ScanFormat]s (empty: all) and gives the code read, or null when the person went back. */
    class Read : ActivityResultContract<Set<ScanFormat>, Pair<String, ScanFormat>?>() {
        override fun createIntent(context: Context, input: Set<ScanFormat>): Intent =
            Intent(context, ScanActivity::class.java).putStringArrayListExtra(EXTRA_FORMATS, ArrayList(input.map { it.name }))

        override fun parseResult(resultCode: Int, intent: Intent?): Pair<String, ScanFormat>? {
            if (resultCode != Activity.RESULT_OK || intent == null) return null
            val value = intent.getStringExtra(EXTRA_VALUE) ?: return null
            val format = intent.getStringExtra(EXTRA_FORMAT)?.let { n -> ScanFormat.entries.firstOrNull { it.name == n } } ?: return null
            return value to format
        }
    }

    companion object {
        private const val EXTRA_FORMATS = "formats"
        private const val EXTRA_VALUE = "value"
        private const val EXTRA_FORMAT = "format"
    }
}

/** The plugin's scan formats as ZXing's and back. Android-free. */
object ScanCodes {
    private val ZXING = mapOf(
        ScanFormat.EAN13 to BarcodeFormat.EAN_13, ScanFormat.EAN8 to BarcodeFormat.EAN_8, ScanFormat.UPCA to BarcodeFormat.UPC_A,
        ScanFormat.UPCE to BarcodeFormat.UPC_E, ScanFormat.CODE128 to BarcodeFormat.CODE_128, ScanFormat.QR to BarcodeFormat.QR_CODE,
    )

    fun formatOf(f: BarcodeFormat): ScanFormat? = ZXING.entries.firstOrNull { it.value == f }?.key

    fun hints(formats: Set<ScanFormat>): Map<DecodeHintType, Any> = mapOf(
        DecodeHintType.POSSIBLE_FORMATS to (formats.ifEmpty { ScanFormat.entries.toSet() }).map { ZXING.getValue(it) },
        DecodeHintType.TRY_HARDER to true,
    )
}
