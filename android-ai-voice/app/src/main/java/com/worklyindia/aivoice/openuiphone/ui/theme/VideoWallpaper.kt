package com.worklyindia.aivoice.openuiphone.ui.theme

import android.graphics.Matrix
import android.graphics.SurfaceTexture
import android.media.MediaPlayer
import android.view.Surface
import android.view.TextureView
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.viewinterop.AndroidView
import java.io.File

/** Looping muted video used as the app wallpaper (center-cropped). */
@Composable
fun VideoWallpaper(file: File, modifier: Modifier = Modifier) {
  val state = remember { VideoWallpaperState() }

  DisposableEffect(file) {
    onDispose { state.release() }
  }

  AndroidView(
    modifier = modifier,
    factory = { context ->
      TextureView(context).apply {
        val textureView = this
        surfaceTextureListener = object : TextureView.SurfaceTextureListener {
          override fun onSurfaceTextureAvailable(surface: SurfaceTexture, width: Int, height: Int) {
            state.attach(textureView, file)
          }

          override fun onSurfaceTextureSizeChanged(surface: SurfaceTexture, width: Int, height: Int) {
            state.applyTransform(textureView)
          }

          override fun onSurfaceTextureDestroyed(surface: SurfaceTexture): Boolean {
            state.release()
            return true
          }

          override fun onSurfaceTextureUpdated(surface: SurfaceTexture) {}
        }
      }
    }
  )
}

private class VideoWallpaperState {
  private var player: MediaPlayer? = null
  private var surface: Surface? = null

  fun attach(view: TextureView, file: File) {
    release()
    try {
      val texture = view.surfaceTexture ?: return
      surface = Surface(texture)
      player = MediaPlayer().apply {
        setDataSource(file.absolutePath)
        setSurface(surface)
        isLooping = true
        setVolume(0f, 0f)
        setOnVideoSizeChangedListener { _, _, _ -> applyTransform(view) }
        setOnPreparedListener { prepared ->
          try {
            prepared.start()
          } catch (_: Exception) {}
        }
        prepareAsync()
      }
      applyTransform(view)
    } catch (_: Throwable) {
      release()
    }
  }

  fun applyTransform(view: TextureView) {
    val prepared = player ?: return
    val videoWidth = prepared.videoWidth
    val videoHeight = prepared.videoHeight
    if (videoWidth <= 0 || videoHeight <= 0) return
    val viewWidth = view.width.toFloat()
    val viewHeight = view.height.toFloat()
    if (viewWidth <= 0f || viewHeight <= 0f) return

    val scale = maxOf(viewWidth / videoWidth, viewHeight / videoHeight)
    val dx = (viewWidth - videoWidth * scale) / 2f
    val dy = (viewHeight - videoHeight * scale) / 2f
    view.setTransform(
      Matrix().apply {
        setScale(scale, scale)
        postTranslate(dx, dy)
      }
    )
  }

  fun release() {
    try {
      player?.release()
    } catch (_: Exception) {}
    player = null
    try {
      surface?.release()
    } catch (_: Exception) {}
    surface = null
  }
}
