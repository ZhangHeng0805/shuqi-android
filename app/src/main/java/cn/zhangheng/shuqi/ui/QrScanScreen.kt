package cn.zhangheng.shuqi.ui

import android.Manifest
import android.content.pm.PackageManager
import android.os.Handler
import android.os.Looper
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.google.zxing.BinaryBitmap
import com.google.zxing.MultiFormatReader
import com.google.zxing.PlanarYUVLuminanceSource
import com.google.zxing.common.HybridBinarizer
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

/**
 * 扫码页：CameraX 出预览，分析帧用 ZXing 解二维码，解到第一个就回调退出。
 * 只认送气助手的同步地址（http://ip:port/b?t=...），别的码提示一下继续扫。
 */
@Composable
fun QrScanScreen(
    onResult: (String) -> Unit,
    onHint: (String) -> Unit,
    onBack: () -> Unit
) {
    val ctx = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    var granted by remember {
        mutableStateOf(
            ContextCompat.checkSelfPermission(ctx, Manifest.permission.CAMERA) ==
                PackageManager.PERMISSION_GRANTED
        )
    }
    val perm = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        granted = it
        if (!it) onHint("没给相机权限，扫不了码；也可以在对面手输 IP 试试")
    }
    LaunchedEffect(Unit) { if (!granted) perm.launch(Manifest.permission.CAMERA) }

    val done = remember { AtomicBoolean(false) }
    val reader = remember { MultiFormatReader() }
    val executor = remember { Executors.newSingleThreadExecutor { r -> Thread(r, "qr-decode") } }
    val main = remember { Handler(Looper.getMainLooper()) }
    var provider by remember { mutableStateOf<ProcessCameraProvider?>(null) }
    DisposableEffect(Unit) {
        onDispose {
            try {
                provider?.unbindAll()
            } catch (e: Exception) {
            }
            executor.shutdownNow()
        }
    }
    androidx.activity.compose.BackHandler { onBack() }

    Box(Modifier.fillMaxSize().background(Color.Black)) {
        if (granted) {
            AndroidView(
                modifier = Modifier.fillMaxSize(),
                factory = { c ->
                    val pv = PreviewView(c).apply {
                        scaleType = PreviewView.ScaleType.FILL_CENTER
                        implementationMode = PreviewView.ImplementationMode.COMPATIBLE
                    }
                    val future = ProcessCameraProvider.getInstance(c)
                    future.addListener({
                        try {
                            val p = future.get()
                            provider = p
                            val preview = Preview.Builder().build().apply {
                                setSurfaceProvider(pv.surfaceProvider)
                            }
                            val analysis = ImageAnalysis.Builder()
                                .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                                .build()
                            analysis.setAnalyzer(executor) { image ->
                                if (done.get()) {
                                    image.close()
                                    return@setAnalyzer
                                }
                                val text = decode(image, reader)
                                image.close()
                                if (text != null && done.compareAndSet(false, true)) {
                                    if (isSyncUrl(text)) {
                                        main.post { onResult(text) }
                                    } else {
                                        done.set(false)
                                        main.post { onHint("这不是送气助手的同步码，换成主机的二维码再扫") }
                                    }
                                }
                            }
                            p.unbindAll()
                            p.bindToLifecycle(
                                lifecycleOwner, CameraSelector.DEFAULT_BACK_CAMERA, preview, analysis
                            )
                        } catch (e: Exception) {
                            main.post { onHint("相机起不来：${e.message ?: e.javaClass.simpleName}") }
                        }
                    }, ContextCompat.getMainExecutor(c))
                    pv
                }
            )
        } else {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Text("需要相机权限才能扫码", color = Color.White, fontSize = 13.sp)
            }
        }

        // 取景框
        Box(
            Modifier
                .align(Alignment.Center)
                .size(230.dp)
                .clip(RoundedCornerShape(16.dp))
                .background(Color.White.copy(alpha = 0.06f))
        )

        Text(
            "把主机上的二维码放进框里",
            color = Color.White,
            fontSize = 12.sp,
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .padding(bottom = 90.dp)
        )

        Text(
            "‹ 返回",
            color = Color.White,
            fontSize = 15.sp,
            fontWeight = FontWeight.Bold,
            modifier = Modifier
                .padding(16.dp)
                .clip(RoundedCornerShape(10.dp))
                .background(Color.Black.copy(alpha = 0.35f))
                .clickable { onBack() }
                .padding(horizontal = 12.dp, vertical = 8.dp)
        )
    }
}

private fun isSyncUrl(text: String): Boolean =
    text.startsWith("http://") && text.contains("/b?t=")

private fun decode(image: ImageProxy, reader: MultiFormatReader): String? {
    val plane = image.planes[0]
    val buffer = plane.buffer
    val raw = ByteArray(buffer.remaining())
    buffer.get(raw)
    val w = image.width
    val h = image.height
    val rowStride = plane.rowStride
    val pixels = if (rowStride == w) {
        raw
    } else {
        ByteArray(w * h).also { out ->
            for (y in 0 until h) System.arraycopy(raw, y * rowStride, out, y * w, w)
        }
    }
    return try {
        val source = PlanarYUVLuminanceSource(pixels, w, h, 0, 0, w, h, false)
        reader.decodeWithState(BinaryBitmap(HybridBinarizer(source))).text
    } catch (e: Exception) {
        null
    } finally {
        reader.reset()
    }
}
