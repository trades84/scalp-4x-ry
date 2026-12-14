package com.scalp4xry.app

import android.app.DownloadManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Environment
import android.provider.Settings
import android.widget.Toast
import org.json.JSONArray
import java.net.HttpURLConnection
import java.net.URL

object AppUpdater {
    private const val RELEASES_URL = "https://api.github.com/repos/trades84/scalp-4x-ry/releases?per_page=20"

    data class UpdateInfo(val versionCode: Int, val downloadUrl: String, val versionName: String)

    fun check(context: Context, callback: (String, UpdateInfo?) -> Unit) {
        Thread {
            var connection: HttpURLConnection? = null
            try {
                connection = URL(RELEASES_URL).openConnection() as HttpURLConnection
                connection.connectTimeout = 10000
                connection.readTimeout = 15000
                connection.setRequestProperty("Accept", "application/vnd.github+json")
                connection.setRequestProperty("User-Agent", "SCALP-4X-RY-Android")
                val response = connection.inputStream.bufferedReader().use { it.readText() }
                val releases = JSONArray(response)
                var newest: UpdateInfo? = null
                for (i in 0 until releases.length()) {
                    val release = releases.getJSONObject(i)
                    if (release.optBoolean("draft", true) || release.optBoolean("prerelease", false)) continue
                    val tag = release.optString("tag_name")
                    val build = Regex("scalp-4x-ry-v([0-9.]+)-build-(\\d+)").find(tag) ?: continue
                    val code = build.groupValues[2].toIntOrNull() ?: continue
                    val name = build.groupValues[1]
                    val assets = release.optJSONArray("assets") ?: continue
                    for (j in 0 until assets.length()) {
                        val asset = assets.getJSONObject(j)
                        if (asset.optString("name") == "app-release.apk") {
                            if (newest == null || code > newest.versionCode) {
                                newest = UpdateInfo(code, asset.getString("browser_download_url"), name)
                            }
                        }
                    }
                }
                val result = newest
                android.os.Handler(context.mainLooper).post {
                    if (result == null) callback("Belum ada rilis resmi SCALP 4X RY.", null)
                    else if (result.versionCode > BuildConfig.VERSION_CODE) callback("Pembaruan tersedia: v${result.versionName} (Build ${result.versionCode}).", result)
                    else callback("SCALP 4X RY v${BuildConfig.VERSION_NAME} sudah versi terbaru.", null)
                }
            } catch (e: Exception) {
                android.os.Handler(context.mainLooper).post {
                    callback("Gagal memeriksa pembaruan. Periksa koneksi internet.", null)
                }
            } finally {
                connection?.disconnect()
            }
        }.start()
    }

    fun downloadAndInstall(context: Context, update: UpdateInfo) {
        if (android.os.Build.VERSION.SDK_INT >= 26 && !context.packageManager.canRequestPackageInstalls()) {
            val settings = Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${context.packageName}"))
            settings.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            context.startActivity(settings)
            Toast.makeText(context, "Izinkan pemasangan aplikasi dari sumber ini, lalu tekan Periksa Pembaruan lagi.", Toast.LENGTH_LONG).show()
            return
        }
        val request = DownloadManager.Request(Uri.parse(update.downloadUrl))
            .setTitle("SCALP 4X RY v${update.versionName}")
            .setDescription("Mengunduh pembaruan aplikasi")
            .setMimeType("application/vnd.android.package-archive")
            .setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED)
            .setAllowedOverMetered(true)
            .setAllowedOverRoaming(false)
            .setDestinationInExternalFilesDir(context, Environment.DIRECTORY_DOWNLOADS, "scalp-4x-ry-${update.versionName}-${update.versionCode}.apk")
        val manager = context.getSystemService(Context.DOWNLOAD_SERVICE) as DownloadManager
        val id = manager.enqueue(request)
        Toast.makeText(context, "Pembaruan diunduh. Pemasang Android akan dibuka setelah selesai.", Toast.LENGTH_LONG).show()

        Thread {
            var finished = false
            repeat(300) {
                if (finished) return@Thread
                val query = DownloadManager.Query().setFilterById(id)
                manager.query(query)?.use { cursor ->
                    if (cursor.moveToFirst()) {
                        val statusIndex = cursor.getColumnIndex(DownloadManager.COLUMN_STATUS)
                        when (cursor.getInt(statusIndex)) {
                            DownloadManager.STATUS_SUCCESSFUL -> {
                                finished = true
                                val apkUri = manager.getUriForDownloadedFile(id)
                                if (apkUri != null) {
                                    val install = Intent(Intent.ACTION_VIEW).apply {
                                        setDataAndType(apkUri, "application/vnd.android.package-archive")
                                        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                                        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                                    }
                                    context.startActivity(install)
                                } else {
                                    android.os.Handler(context.mainLooper).post {
                                        Toast.makeText(context, "Unduhan selesai, tetapi file APK tidak ditemukan.", Toast.LENGTH_LONG).show()
                                    }
                                }
                            }
                            DownloadManager.STATUS_FAILED -> {
                                finished = true
                                android.os.Handler(context.mainLooper).post {
                                    Toast.makeText(context, "Unduhan gagal. Silakan coba lagi.", Toast.LENGTH_LONG).show()
                                }
                            }
                        }
                    }
                }
                if (!finished) Thread.sleep(1000)
            }
        }.start()
    }
}
