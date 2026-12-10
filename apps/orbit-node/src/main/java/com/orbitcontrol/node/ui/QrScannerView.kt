package com.orbitcontrol.node.ui

import android.util.Size
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.google.zxing.BinaryBitmap
import com.google.zxing.MultiFormatReader
import com.google.zxing.PlanarYUVLuminanceSource
import com.google.zxing.common.HybridBinarizer
import com.orbitcontrol.shared.ui.OrbitColors
import java.util.concurrent.Executors

@Composable
fun OrbitCameraQrScanner(
  modifier: Modifier = Modifier,
  onQrDecoded: (String) -> Unit
) {
  val context = LocalContext.current
  val lifecycleOwner = LocalLifecycleOwner.current
  val executor = remember { Executors.newSingleThreadExecutor() }
  val reader = remember { MultiFormatReader() }

  DisposableEffect(Unit) {
    onDispose { executor.shutdown() }
  }

  Box(modifier = modifier.clip(RoundedCornerShape(18.dp))) {
    AndroidView(
      factory = { ctx ->
        val previewView = PreviewView(ctx)
        val cameraProviderFuture = ProcessCameraProvider.getInstance(ctx)
        cameraProviderFuture.addListener({
          runCatching {
            val cameraProvider = cameraProviderFuture.get()
            val preview = Preview.Builder().build().also {
              it.surfaceProvider = previewView.surfaceProvider
            }
            @Suppress("DEPRECATION")
            val analysis = ImageAnalysis.Builder()
              .setTargetResolution(Size(960, 720))
              .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
              .build()
              .also { analyzer ->
                analyzer.setAnalyzer(executor) { image ->
                  try {
                    val plane = image.planes[0]
                    val buffer = plane.buffer
                    val bytes = ByteArray(buffer.remaining())
                    buffer.get(bytes)
                    val source = PlanarYUVLuminanceSource(
                      bytes,
                      image.width,
                      image.height,
                      0,
                      0,
                      image.width,
                      image.height,
                      false
                    )
                    val result = reader.decodeWithState(BinaryBitmap(HybridBinarizer(source)))
                    if (!result.text.isNullOrBlank()) {
                      ContextCompat.getMainExecutor(ctx).execute {
                        onQrDecoded(result.text)
                      }
                    }
                  } catch (_: Throwable) {
                    // Frame contained no QR code
                  } finally {
                    reader.reset()
                    image.close()
                  }
                }
              }

            cameraProvider.unbindAll()
            cameraProvider.bindToLifecycle(
              lifecycleOwner,
              CameraSelector.DEFAULT_BACK_CAMERA,
              preview,
              analysis
            )
          }
        }, ContextCompat.getMainExecutor(ctx))
        previewView
      },
      modifier = Modifier.fillMaxSize()
    )

    Surface(
      modifier = Modifier
        .size(190.dp)
        .align(Alignment.Center),
      color = Color.Transparent,
      shape = RoundedCornerShape(18.dp),
      border = BorderStroke(2.dp, OrbitColors.CyanPulse)
    ) {}
  }
}
