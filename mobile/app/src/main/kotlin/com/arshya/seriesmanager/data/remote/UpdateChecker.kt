package com.arshya.seriesmanager.data.remote

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.core.content.FileProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File

data class AppUpdateInfo(
    val currentVersion: String,
    val latestVersion: String?,
    val updateAvailable: Boolean,
    val releaseNotes: String,
    val releaseUrl: String,
    val apkDownloadUrl: String?,
    val apkSize: Long?,
    val message: String? = null,
)

object AppVersion {
    const val CURRENT = "1.1.0"
    const val GITHUB_REPO = "Arshya-Mohammadi/series-manager"
    const val LATEST_RELEASE_API = "https://api.github.com/repos/$GITHUB_REPO/releases/latest"
    const val RELEASES_PAGE_URL = "https://github.com/$GITHUB_REPO/releases"
}

class UpdateChecker(
    private val context: Context,
    private val httpClient: OkHttpClient,
) {
    private val json = Json { ignoreUnknownKeys = true }
    private val digitsRe = Regex("""\d+""")

    private fun parseVersion(raw: String): List<Int> =
        digitsRe.findAll(raw.trim().removePrefix("v").removePrefix("V"))
            .mapNotNull { it.value.toIntOrNull() }
            .toList()
            .ifEmpty { listOf(0) }

    fun isNewer(latest: String, current: String): Boolean {
        val a = parseVersion(latest)
        val b = parseVersion(current)
        val len = maxOf(a.size, b.size)
        for (i in 0 until len) {
            val av = a.getOrElse(i) { 0 }
            val bv = b.getOrElse(i) { 0 }
            if (av != bv) return av > bv
        }
        return false
    }

    suspend fun checkForUpdate(): AppUpdateInfo = withContext(Dispatchers.IO) {
        try {
            val req = Request.Builder()
                .url(AppVersion.LATEST_RELEASE_API)
                .header("Accept", "application/vnd.github+json")
                .build()
            httpClient.newCall(req).execute().use { resp ->
                if (resp.code == 404) {
                    return@withContext AppUpdateInfo(
                        currentVersion = AppVersion.CURRENT,
                        latestVersion = null,
                        updateAvailable = false,
                        releaseNotes = "",
                        releaseUrl = AppVersion.RELEASES_PAGE_URL,
                        apkDownloadUrl = null,
                        apkSize = null,
                        message = "No published releases found on GitHub yet.",
                    )
                }
                if (!resp.isSuccessful) {
                    return@withContext AppUpdateInfo(
                        currentVersion = AppVersion.CURRENT,
                        latestVersion = null,
                        updateAvailable = false,
                        releaseNotes = "",
                        releaseUrl = AppVersion.RELEASES_PAGE_URL,
                        apkDownloadUrl = null,
                        apkSize = null,
                        message = "GitHub returned HTTP ${resp.code}.",
                    )
                }
                val body = resp.body?.string().orEmpty()
                val obj = json.parseToJsonElement(body).jsonObject
                val tag = obj["tag_name"]?.jsonPrimitive?.contentOrNull.orEmpty()
                val latest = tag.removePrefix("v").removePrefix("V").ifBlank { AppVersion.CURRENT }
                val notes = obj["body"]?.jsonPrimitive?.contentOrNull.orEmpty().trim()
                val htmlUrl = obj["html_url"]?.jsonPrimitive?.contentOrNull ?: AppVersion.RELEASES_PAGE_URL

                val assets = obj["assets"]?.jsonArray.orEmpty()
                var apkUrl: String? = null
                var apkSize: Long? = null
                for (el in assets) {
                    val assetObj = runCatching { el.jsonObject }.getOrNull() ?: continue
                    val name = assetObj["name"]?.jsonPrimitive?.contentOrNull.orEmpty().lowercase()
                    if (name.endsWith(".apk")) {
                        apkUrl = assetObj["browser_download_url"]?.jsonPrimitive?.contentOrNull
                        apkSize = assetObj["size"]?.jsonPrimitive?.longOrNull
                        break
                    }
                }

                AppUpdateInfo(
                    currentVersion = AppVersion.CURRENT,
                    latestVersion = latest,
                    updateAvailable = isNewer(latest, AppVersion.CURRENT),
                    releaseNotes = notes,
                    releaseUrl = htmlUrl,
                    apkDownloadUrl = apkUrl,
                    apkSize = apkSize,
                )
            }
        } catch (e: Throwable) {
            AppUpdateInfo(
                currentVersion = AppVersion.CURRENT,
                latestVersion = null,
                updateAvailable = false,
                releaseNotes = "",
                releaseUrl = AppVersion.RELEASES_PAGE_URL,
                apkDownloadUrl = null,
                apkSize = null,
                message = "Could not check for updates: ${e.message ?: "Network error"}",
            )
        }
    }

    suspend fun downloadAndInstallApk(apkUrl: String): Result<File> = withContext(Dispatchers.IO) {
        runCatching {
            val dir = File(context.filesDir, "updates").apply { mkdirs() }
            val dest = File(dir, "SeriesManager-update.apk")
            val req = Request.Builder().url(apkUrl).build()
            httpClient.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) error("Download failed (HTTP ${resp.code})")
                val body = resp.body ?: error("Empty response body")
                body.byteStream().use { input ->
                    dest.outputStream().use { output ->
                        input.copyTo(output)
                    }
                }
            }
            withContext(Dispatchers.Main) {
                launchApkInstaller(dest)
            }
            dest
        }
    }

    private fun launchApkInstaller(apkFile: File) {
        val uri: Uri = FileProvider.getUriForFile(
            context,
            "${context.packageName}.fileprovider",
            apkFile,
        )
        val intent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, "application/vnd.android.package-archive")
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        try {
            context.startActivity(intent)
        } catch (_: Throwable) {
            Toast.makeText(context, "Could not open package installer", Toast.LENGTH_SHORT).show()
        }
    }
}
