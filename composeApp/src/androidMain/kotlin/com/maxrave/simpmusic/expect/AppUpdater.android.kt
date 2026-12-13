package com.maxrave.simpmusic.expect

import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.FileProvider
import com.maxrave.logger.Logger
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.koin.mp.KoinPlatform.getKoin
import java.io.File
import java.io.FileOutputStream
import java.util.concurrent.TimeUnit

private const val TAG = "AppUpdater"

actual fun supportsInAppApkUpdate(): Boolean = true

actual suspend fun downloadAndInstallApk(
    url: String,
    versionTag: String,
    onProgress: (Float?) -> Unit,
): Result<Unit> =
    runCatching {
        val context: AppCompatActivity = getKoin().get()
        val apkFile =
            withContext(Dispatchers.IO) {
                val updatesDir = File(context.cacheDir, "updates").apply { mkdirs() }
                // Remove stale APKs from previous update attempts so cache stays small.
                updatesDir.listFiles()?.forEach { old -> old.delete() }

                val safeTag = versionTag.replace(Regex("[^A-Za-z0-9._-]"), "_").ifBlank { "latest" }
                val tempFile = File(updatesDir, "SimpMusic-Mod-$safeTag.apk.tmp")
                val targetFile = File(updatesDir, "SimpMusic-Mod-$safeTag.apk")

                val client =
                    OkHttpClient
                        .Builder()
                        .followRedirects(true)
                        .followSslRedirects(true)
                        .connectTimeout(30, TimeUnit.SECONDS)
                        .readTimeout(120, TimeUnit.SECONDS)
                        .build()

                val request =
                    Request
                        .Builder()
                        .url(url)
                        .header("Accept", "application/vnd.android.package-archive, application/octet-stream, */*")
                        .build()

                client.newCall(request).execute().use { response ->
                    if (!response.isSuccessful) {
                        error("HTTP ${response.code}: ${response.message}")
                    }
                    val body = response.body ?: error("Empty download response")
                    val totalBytes = body.contentLength()
                    var downloadedBytes = 0L
                    var lastReportedPct = -1

                    withContext(Dispatchers.Main) {
                        onProgress(if (totalBytes > 0L) 0f else null)
                    }

                    body.byteStream().use { input ->
                        FileOutputStream(tempFile).use { output ->
                            val buffer = ByteArray(16 * 1024)
                            while (true) {
                                val read = input.read(buffer)
                                if (read == -1) break
                                output.write(buffer, 0, read)
                                downloadedBytes += read
                                if (totalBytes > 0L) {
                                    val fraction = (downloadedBytes.toFloat() / totalBytes.toFloat()).coerceIn(0f, 1f)
                                    val pct = (fraction * 100).toInt()
                                    if (pct != lastReportedPct) {
                                        lastReportedPct = pct
                                        withContext(Dispatchers.Main) { onProgress(fraction) }
                                    }
                                }
                            }
                            output.flush()
                        }
                    }
                }

                // Basic sanity check: valid APK is a ZIP archive ("PK") > 1 MB.
                if (!tempFile.exists() || tempFile.length() < 1_000_000L) {
                    error("Downloaded APK is incomplete (${tempFile.length()} bytes)")
                }
                val header = ByteArray(2)
                tempFile.inputStream().use { it.read(header) }
                if (header[0] != 'P'.code.toByte() || header[1] != 'K'.code.toByte()) {
                    error("Downloaded file is not a valid APK")
                }
                if (!tempFile.renameTo(targetFile)) {
                    tempFile.copyTo(targetFile, overwrite = true)
                    tempFile.delete()
                }
                targetFile
            }

        withContext(Dispatchers.Main) {
            val uri = FileProvider.getUriForFile(context, "${context.packageName}.FileProvider", apkFile)
            val installIntent =
                Intent(Intent.ACTION_VIEW).apply {
                    setDataAndType(uri, "application/vnd.android.package-archive")
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_GRANT_READ_URI_PERMISSION)
                }
            try {
                context.startActivity(installIntent)
            } catch (e: SecurityException) {
                Logger.w(TAG, "Install blocked by unknown-sources setting; opening permission screen: ${e.message}")
                val permissionIntent =
                    Intent(
                        Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                        Uri.parse("package:${context.packageName}"),
                    ).apply {
                        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    }
                context.startActivity(permissionIntent)
            }
        }
    }.onFailure { error ->
        Logger.e(TAG, "Failed to download/install APK update: ${error.message}", error)
    }
