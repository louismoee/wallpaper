package com.example.flutter_live_wallpaper

import android.content.SharedPreferences
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Movie
import android.media.MediaPlayer
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.service.wallpaper.WallpaperService
import android.util.Log
import android.view.SurfaceHolder
import java.io.File
import java.io.IOException
import java.util.Locale

class DynamicWallpaperService : WallpaperService() {
  override fun onCreateEngine(): Engine = DynamicEngine()

  private enum class ContentType { GIF, IMAGE, VIDEO }

  private companion object {
    private const val TAG = "DynamicWallpaper"
    private const val PREFS_NAME = "wallpaper_prefs"
    private const val KEY_TYPE = "wallpaper_type"
    private const val KEY_FILENAME = "wallpaper_filename"
  }

  inner class DynamicEngine :
    Engine(),
    MediaPlayer.OnPreparedListener,
    MediaPlayer.OnErrorListener {

    private val handler = Handler(Looper.getMainLooper())
    private val prefs: SharedPreferences =
      this@DynamicWallpaperService.getSharedPreferences(PREFS_NAME, MODE_PRIVATE)
    private val prefsListener =
      SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
        if (key == KEY_TYPE || key == KEY_FILENAME) {
          handler.post { loadContent() }
        }
      }
    private val drawRunnable = Runnable { drawFrame() }
    private var visible = false

    private var contentType = ContentType.GIF
    private var movie: Movie? = null
    private var movieStart = 0L
    private var bitmap: Bitmap? = null
    private var mediaPlayer: MediaPlayer? = null
    private var videoPrepared = false
    private var videoFile: File? = null

    override fun onCreate(surfaceHolder: SurfaceHolder) {
      super.onCreate(surfaceHolder)
      prefs.registerOnSharedPreferenceChangeListener(prefsListener)
      loadContent()
    }

    override fun onSurfaceCreated(holder: SurfaceHolder) {
      super.onSurfaceCreated(holder)
      if (contentType == ContentType.VIDEO) {
        prepareMediaPlayer()
      } else if (visible) {
        handler.post(drawRunnable)
      }
    }

    override fun onSurfaceChanged(
      holder: SurfaceHolder,
      format: Int,
      width: Int,
      height: Int,
    ) {
      super.onSurfaceChanged(holder, format, width, height)
      if (visible && contentType != ContentType.VIDEO) {
        handler.post(drawRunnable)
      }
    }

    override fun onVisibilityChanged(visible: Boolean) {
      this.visible = visible
      when (contentType) {
        ContentType.GIF -> {
          if (visible) {
            movieStart = 0L
            handler.post(drawRunnable)
          } else {
            handler.removeCallbacks(drawRunnable)
          }
        }
        ContentType.IMAGE -> {
          if (visible) {
            handler.post(drawRunnable)
          } else {
            handler.removeCallbacks(drawRunnable)
          }
        }
        ContentType.VIDEO -> {
          if (visible) {
            if (videoPrepared) {
              mediaPlayer?.start()
            }
          } else {
            mediaPlayer?.pause()
          }
        }
      }
    }

    override fun onSurfaceDestroyed(holder: SurfaceHolder) {
      super.onSurfaceDestroyed(holder)
      visible = false
      handler.removeCallbacks(drawRunnable)
      if (contentType == ContentType.VIDEO) {
        releaseMediaPlayer()
      }
    }

    override fun onDestroy() {
      handler.removeCallbacks(drawRunnable)
      releaseMediaPlayer()
      prefs.unregisterOnSharedPreferenceChangeListener(prefsListener)
      super.onDestroy()
    }

    override fun onPrepared(mp: MediaPlayer) {
      videoPrepared = true
      if (visible) {
        mp.start()
      }
    }

    override fun onError(mp: MediaPlayer?, what: Int, extra: Int): Boolean {
      Log.e(TAG, "MediaPlayer error what=$what extra=$extra")
      fallbackToGif()
      return true
    }

    private fun loadContent() {
      handler.removeCallbacks(drawRunnable)
      releaseMediaPlayer()
      movie = null
      bitmap = null
      videoPrepared = false
      movieStart = 0L

      val storedType = prefs.getString(KEY_TYPE, ContentType.GIF.name)
      val fileName = prefs.getString(KEY_FILENAME, null)
      val file = fileName?.let { File(filesDir, it) }?.takeIf { it.exists() }

      contentType = storedType?.let {
        try {
          ContentType.valueOf(it.uppercase(Locale.US))
        } catch (_: IllegalArgumentException) {
          ContentType.GIF
        }
      } ?: ContentType.GIF

      when (contentType) {
        ContentType.GIF -> loadGif(file)
        ContentType.IMAGE -> {
          if (!loadImage(file)) {
            fallbackToGif()
          }
        }
        ContentType.VIDEO -> {
          if (!loadVideo(file)) {
            fallbackToGif()
          }
        }
      }
    }

    private fun loadGif(file: File?) {
      movie = try {
        val input = when {
          file != null -> file.inputStream()
          else -> assets.open("flutter_assets/assets/default.gif")
        }
        input.use { Movie.decodeStream(it) }
      } catch (e: IOException) {
        Log.e(TAG, "Failed to load GIF wallpaper", e)
        null
      }
      if (visible) {
        handler.post(drawRunnable)
      }
    }

    private fun loadImage(file: File?): Boolean {
      if (file == null) {
        return false
      }
      bitmap = try {
        file.inputStream().use { BitmapFactory.decodeStream(it) }
      } catch (e: IOException) {
        Log.e(TAG, "Failed to load image wallpaper", e)
        null
      }
      if (bitmap == null) {
        return false
      }
      if (visible) {
        handler.post(drawRunnable)
      }
      return true
    }

    private fun loadVideo(file: File?): Boolean {
      if (file == null) {
        return false
      }
      videoFile = file
      if (isSurfaceReady()) {
        prepareMediaPlayer()
      }
      return true
    }

    private fun prepareMediaPlayer() {
      val file = videoFile ?: return
      if (!isSurfaceReady()) {
        return
      }
      releaseMediaPlayer()
      mediaPlayer = MediaPlayer()
      try {
        mediaPlayer?.apply {
          setSurface(surfaceHolder.surface)
          isLooping = true
          setOnPreparedListener(this@DynamicEngine)
          setOnErrorListener(this@DynamicEngine)
          setDataSource(file.absolutePath)
          setVolume(0f, 0f)
          prepareAsync()
        }
      } catch (e: IOException) {
        Log.e(TAG, "Failed to prepare video wallpaper", e)
        fallbackToGif()
      } catch (e: IllegalStateException) {
        Log.e(TAG, "Illegal state preparing video wallpaper", e)
        fallbackToGif()
      }
    }

    private fun releaseMediaPlayer() {
      mediaPlayer?.let {
        try {
          it.setOnPreparedListener(null)
          it.setOnErrorListener(null)
          if (videoPrepared || it.isPlaying) {
            it.stop()
          }
        } catch (_: IllegalStateException) {
        }
        it.release()
      }
      mediaPlayer = null
      videoPrepared = false
    }

    private fun fallbackToGif() {
      if (contentType == ContentType.VIDEO) {
        releaseMediaPlayer()
      }
      contentType = ContentType.GIF
      movie = null
      bitmap = null
      videoFile = null
      loadGif(null)
    }

    private fun drawFrame() {
      when (contentType) {
        ContentType.GIF -> drawGifFrame()
        ContentType.IMAGE -> drawImageFrame()
        ContentType.VIDEO -> Unit
      }
    }

    private fun drawGifFrame() {
      val m = movie ?: return
      val canvas: Canvas? = try {
        surfaceHolder.lockCanvas()
      } catch (_: Throwable) {
        null
      }
      if (canvas != null) {
        try {
          canvas.drawColor(Color.BLACK)
          val width = canvas.width.toFloat()
          val height = canvas.height.toFloat()
          val duration = m.duration().takeIf { it > 0 } ?: 1000
          if (movieStart == 0L) {
            movieStart = SystemClock.uptimeMillis()
          }
          val rel = ((SystemClock.uptimeMillis() - movieStart) % duration).toInt()
          m.setTime(rel)

          val gifWidth = m.width().toFloat()
          val gifHeight = m.height().toFloat()
          val scale = maxOf(width / gifWidth, height / gifHeight)
          val dx = (width - gifWidth * scale) / 2f
          val dy = (height - gifHeight * scale) / 2f
          canvas.translate(dx, dy)
          canvas.scale(scale, scale)
          m.draw(canvas, 0f, 0f)
        } finally {
          try {
            surfaceHolder.unlockCanvasAndPost(canvas)
          } catch (_: Throwable) {
          }
        }
      }
      if (visible && contentType == ContentType.GIF) {
        handler.postDelayed(drawRunnable, 16L)
      }
    }

    private fun drawImageFrame() {
      val bmp = bitmap ?: return
      val canvas: Canvas? = try {
        surfaceHolder.lockCanvas()
      } catch (_: Throwable) {
        null
      }
      if (canvas != null) {
        try {
          canvas.drawColor(Color.BLACK)
          val width = canvas.width.toFloat()
          val height = canvas.height.toFloat()
          val scale = maxOf(width / bmp.width.toFloat(), height / bmp.height.toFloat())
          val dx = (width - bmp.width * scale) / 2f
          val dy = (height - bmp.height * scale) / 2f
          canvas.translate(dx, dy)
          canvas.scale(scale, scale)
          canvas.drawBitmap(bmp, 0f, 0f, null)
        } finally {
          try {
            surfaceHolder.unlockCanvasAndPost(canvas)
          } catch (_: Throwable) {
          }
        }
      }
      handler.removeCallbacks(drawRunnable)
    }

    private fun isSurfaceReady(): Boolean {
      return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.JELLY_BEAN_MR1) {
        try {
          surfaceHolder.surface.isValid
        } catch (_: Throwable) {
          false
        }
      } else {
        surfaceHolder.surface != null
      }
    }
  }
}
