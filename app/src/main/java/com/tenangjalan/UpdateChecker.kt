package com.tenangjalan

import android.app.AlertDialog
import android.app.DownloadManager
import android.content.Context
import android.net.Uri
import android.os.Environment
import android.os.Handler
import android.os.Looper
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import kotlin.concurrent.thread

object UpdateChecker {
    // Ganti USERNAME dengan username GitHub kamu
    private const val LATEST_RELEASE_API =
        "https://api.github.com/repos/Yourhub-admin/TenangdiJalan/releases/latest"

    fun checkForUpdate(context: Context, currentVersion: String) {
        thread {
            try {
                val url = URL(LATEST_RELEASE_API)
                val conn = (url.openConnection() as HttpURLConnection).apply {
                    requestMethod = "GET"
                    setRequestProperty("Accept", "application/vnd.github+json")
                    connectTimeout = 8000
                    readTimeout = 8000
                }
                if (conn.responseCode != 200) return@thread

                val body = conn.inputStream.bufferedReader().use { it.readText() }
                val json = JSONObject(body)
                val latestTag = json.optString("tag_name").removePrefix("v")
                val assets = json.optJSONArray("assets") ?: return@thread
                if (assets.length() == 0) return@thread

                // Cari asset yang berakhiran .apk
                var apkUrl = ""
                var apkName = "TenangdiJalan-$latestTag.apk"
                for (i in 0 until assets.length()) {
                    val asset = assets.getJSONObject(i)
                    val name = asset.optString("name")
                    if (name.endsWith(".apk", ignoreCase = true)) {
                        apkUrl = asset.optString("browser_download_url")
                        apkName = name
                        break
                    }
                }
                if (apkUrl.isEmpty()) return@thread

                if (latestTag.isNotEmpty() && latestTag != currentVersion.removePrefix("v")) {
                    Handler(Looper.getMainLooper()).post {
                        AlertDialog.Builder(context)
                            .setTitle("Update Tersedia ($latestTag)")
                            .setMessage("Versi baru TenangdiJalan sudah rilis. Mau download sekarang?")
                            .setPositiveButton("Download") { _, _ ->
                                startDownload(context, apkUrl, apkName)
                            }
                            .setNegativeButton("Nanti", null)
                            .show()
                    }
                }
            } catch (_: Exception) {
                // Diam saja kalau tidak ada internet / rate limit
            }
        }
    }

    private fun startDownload(context: Context, url: String, fileName: String) {
        val request = DownloadManager.Request(Uri.parse(url))
            .setTitle(fileName)
            .setDescription("Mengunduh pembaruan TenangdiJalan...")
            .setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED)
            .setDestinationInExternalPublicDir(Environment.DIRECTORY_DOWNLOADS, fileName)
        val dm = context.getSystemService(Context.DOWNLOAD_SERVICE) as DownloadManager
        dm.enqueue(request)
    }
}
