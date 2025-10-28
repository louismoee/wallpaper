package com.example.flutter_live_wallpaper

import android.app.WallpaperManager
import android.content.ComponentName
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.webkit.MimeTypeMap
import io.flutter.embedding.android.FlutterActivity
import io.flutter.embedding.engine.FlutterEngine
import io.flutter.plugin.common.MethodChannel
import java.io.File
import java.io.FileOutputStream
import java.util.Locale

class MainActivity : FlutterActivity() {
  private val channelName = "dynamic_wallpaper"

  private companion object {
    private const val PREFS_NAME = "wallpaper_prefs"
    private const val KEY_TYPE = "wallpaper_type"
    private const val KEY_FILENAME = "wallpaper_filename"
  }

  private enum class MediaType { GIF, IMAGE, VIDEO }

  override fun configureFlutterEngine(flutterEngine: FlutterEngine) {
    super.configureFlutterEngine(flutterEngine)
    MethodChannel(flutterEngine.dartExecutor.binaryMessenger, channelName)
      .setMethodCallHandler { call, result ->
        when (call.method) {
          "saveMedia" -> saveMedia(call.argument<String>("path"), result)
          "openLiveWallpaperPicker" -> openPicker(result)
          else -> result.notImplemented()
        }
      }
  }

  private fun saveMedia(rawPath: String?, result: MethodChannel.Result) {
    val path = rawPath ?: run {
      result.error("ARG", "Missing path", null); return
    }
    val uri = if (path.startsWith("content://")) Uri.parse(path) else Uri.fromFile(File(path))
    val classification = classify(uri, path)
    if (classification == null) {
      result.error("TYPE", "Unsupported file type", null); return
    }
    val (type, extension) = classification
    val prefs = getSharedPreferences(PREFS_NAME, MODE_PRIVATE)
    val previousName = prefs.getString(KEY_FILENAME, null)
    val fileName = "wallpaper_${System.currentTimeMillis()}.$extension"
    val target = File(filesDir, fileName)
    previousName
      ?.let { File(filesDir, it) }
      ?.takeIf { it.exists() }
      ?.delete()
    try {
      contentResolver.openInputStream(uri).use { input ->
        if (input == null) {
          result.error("IO", "Cannot open input", null); return
        }
        FileOutputStream(target).use { output -> input.copyTo(output) }
      }
      prefs.edit()
        .putString(KEY_TYPE, type.name)
        .putString(KEY_FILENAME, fileName)
        .apply()
      result.success(type.name)
    } catch (e: Throwable) {
      result.error("IO", e.message, null)
    }
  }

  private fun openPicker(result: MethodChannel.Result) {
    try {
      val intent = Intent(WallpaperManager.ACTION_CHANGE_LIVE_WALLPAPER).apply {
        putExtra(
          WallpaperManager.EXTRA_LIVE_WALLPAPER_COMPONENT,
          ComponentName(this@MainActivity, DynamicWallpaperService::class.java),
        )
      }
      startActivity(intent)
      result.success(true)
    } catch (e: Throwable) {
      result.error("INTENT", e.message, null)
    }
  }

  private fun classify(uri: Uri, originalPath: String): Pair<MediaType, String>? {
    val extFromPath = originalPath.substringAfterLast('.', "").lowercase(Locale.US)
    val extension = if (extFromPath.isNotEmpty()) {
      extFromPath
    } else {
      val mime = contentResolver.getType(uri) ?: return null
      MimeTypeMap.getSingleton().getExtensionFromMimeType(mime)?.lowercase(Locale.US) ?: return null
    }
    val type = when (extension) {
      "gif" -> MediaType.GIF
      "png", "jpg", "jpeg", "webp", "bmp", "heic", "heif" -> MediaType.IMAGE
      "mp4", "m4v", "mov", "webm", "3gp", "mkv" -> MediaType.VIDEO
      else -> return null
    }
    return type to extension
  }
}
