package com.ipomonitor.app.data.update

import android.content.Context
import android.content.Intent
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.core.content.FileProvider
import com.ipomonitor.app.BuildConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.FileOutputStream
import java.util.concurrent.TimeUnit

data class GithubReleaseApk(
    val versionName: String,
    val downloadUrl: String,
    val sizeBytes: Long
)

sealed class GithubUpdateCheck {
    data class UpToDate(val latestVersion: String) : GithubUpdateCheck()
    data class Available(val release: GithubReleaseApk) : GithubUpdateCheck()
}

class GithubUpdateClient(
    private val appContext: Context,
    private val httpClient: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(60, TimeUnit.SECONDS)
        .followRedirects(true)
        .followSslRedirects(true)
        .build()
) {
    companion object {
        private const val LATEST_RELEASE_URL =
            "https://api.github.com/repos/kr-mohit/ipo-monitor/releases/latest"
        private const val MAX_APK_SIZE_BYTES = 100L * 1024L * 1024L
    }

    suspend fun checkForUpdate(currentVersion: String): GithubUpdateCheck = withContext(Dispatchers.IO) {
        val request = Request.Builder()
            .url(LATEST_RELEASE_URL)
            .header("Accept", "application/vnd.github+json")
            .header("User-Agent", "IPO-Monitor-Android")
            .build()

        httpClient.newCall(request).execute().use { response ->
            check(response.isSuccessful) {
                if (response.code == 404) {
                    "GitHub releases are not publicly accessible. The app cannot check updates from a private repository."
                } else {
                    "GitHub update check failed (HTTP ${response.code})"
                }
            }
            check(response.request.url.isHttps) { "GitHub redirected the update check away from HTTPS" }
            val root = Json.parseToJsonElement(response.body?.string().orEmpty()).jsonObject
            val tag = root["tag_name"]?.jsonPrimitive?.content
                ?: error("GitHub release has no version tag")
            val version = tag.removePrefix("v").removePrefix("V")
            check(parseVersion(version) != null) { "GitHub release version is not a valid numeric version" }

            val expectedName = "ipo-monitor-$version.apk"
            val asset = root["assets"]?.jsonArray
                ?.map { it.jsonObject }
                ?.firstOrNull { it["name"]?.jsonPrimitive?.content == expectedName }
                ?: error("GitHub release does not contain $expectedName")
            val downloadUrl = asset["browser_download_url"]?.jsonPrimitive?.content
                ?: error("GitHub release APK has no download URL")
            val sizeBytes = asset["size"]?.jsonPrimitive?.content?.toLongOrNull() ?: 0L
            check(downloadUrl.startsWith("https://", ignoreCase = true)) {
                "GitHub release APK URL must use HTTPS"
            }
            check(sizeBytes in 1..MAX_APK_SIZE_BYTES) { "GitHub release APK size is invalid" }

            val release = GithubReleaseApk(version, downloadUrl, sizeBytes)
            if (compareVersions(version, currentVersion) > 0) {
                GithubUpdateCheck.Available(release)
            } else {
                GithubUpdateCheck.UpToDate(version)
            }
        }
    }

    suspend fun downloadAndValidate(
        release: GithubReleaseApk,
        onProgress: (Float) -> Unit
    ): File = withContext(Dispatchers.IO) {
        val request = Request.Builder()
            .url(release.downloadUrl)
            .header("Accept", "application/vnd.android.package-archive")
            .header("User-Agent", "IPO-Monitor-Android")
            .build()

        httpClient.newCall(request).execute().use { response ->
            check(response.isSuccessful) { "APK download failed (HTTP ${response.code})" }
            check(response.request.url.isHttps) { "APK download redirected away from HTTPS" }
            val body = response.body ?: error("GitHub returned an empty APK response")
            val contentLength = body.contentLength()
            check(contentLength in 1..MAX_APK_SIZE_BYTES) { "Downloaded APK size is invalid" }
            check(contentLength == release.sizeBytes) { "Downloaded APK size does not match the GitHub release asset" }

            val updateDir = File(appContext.cacheDir, "updates")
            check(updateDir.isDirectory || updateDir.mkdirs()) { "Could not create the update cache directory" }
            val partialFile = File(updateDir, "ipo-monitor-${release.versionName}.apk.part")
            val apkFile = File(updateDir, "ipo-monitor-${release.versionName}.apk")
            body.byteStream().use { input ->
                FileOutputStream(partialFile).use { output ->
                    val buffer = ByteArray(DEFAULT_BUFFER_SIZE * 4)
                    var downloaded = 0L
                    while (true) {
                        val count = input.read(buffer)
                        if (count < 0) break
                        downloaded += count
                        check(downloaded <= MAX_APK_SIZE_BYTES) { "Downloaded APK is too large" }
                        output.write(buffer, 0, count)
                        onProgress((downloaded.toFloat() / contentLength).coerceIn(0f, 1f))
                    }
                    output.fd.sync()
                    check(downloaded == contentLength) { "APK download was incomplete" }
                }
            }
            if (apkFile.exists()) check(apkFile.delete()) { "Could not replace the cached APK" }
            check(partialFile.renameTo(apkFile)) { "Could not save the downloaded APK" }
            validateApk(apkFile, release.versionName)
            apkFile
        }
    }

    fun canRequestPackageInstalls(): Boolean =
        Build.VERSION.SDK_INT < Build.VERSION_CODES.O || appContext.packageManager.canRequestPackageInstalls()

    fun installPermissionSettingsIntent(): Intent =
        Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${appContext.packageName}"))

    fun installerIntent(apkFile: File): Intent {
        val apkUri = FileProvider.getUriForFile(
            appContext,
            "${BuildConfig.APPLICATION_ID}.fileprovider",
            apkFile
        )
        return Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(apkUri, "application/vnd.android.package-archive")
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        }
    }

    private fun validateApk(apkFile: File, releaseVersion: String) {
        val flags = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            PackageManager.GET_SIGNING_CERTIFICATES
        } else {
            @Suppress("DEPRECATION") PackageManager.GET_SIGNATURES
        }
        val packageManager = appContext.packageManager
        val archive = packageManager.getPackageArchiveInfo(apkFile.absolutePath, flags)
            ?: error("Downloaded file is not a valid Android APK")
        check(archive.packageName == BuildConfig.APPLICATION_ID) { "Downloaded APK is for a different app" }
        check(archive.versionName == releaseVersion) { "Downloaded APK version does not match the GitHub release" }
        val archiveVersionCode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            archive.longVersionCode
        } else {
            @Suppress("DEPRECATION") archive.versionCode.toLong()
        }
        check(archiveVersionCode > BuildConfig.VERSION_CODE.toLong()) { "Downloaded APK is not a newer app version" }

        val installed = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            packageManager.getPackageInfo(
                appContext.packageName,
                PackageManager.PackageInfoFlags.of(flags.toLong())
            )
        } else {
            @Suppress("DEPRECATION") packageManager.getPackageInfo(appContext.packageName, flags)
        }
        check(signingCertificates(archive).isNotEmpty() &&
            signingCertificates(archive) == signingCertificates(installed)) {
            "Downloaded APK is not signed with this app's release key"
        }
    }

    private fun signingCertificates(packageInfo: PackageInfo): Set<String> {
        val signatures = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            packageInfo.signingInfo?.apkContentsSigners?.toList().orEmpty()
        } else {
            @Suppress("DEPRECATION") packageInfo.signatures?.toList().orEmpty()
        }
        return signatures.map { signature ->
            signature.toByteArray().joinToString("") { byte -> "%02x".format(byte) }
        }.toSet()
    }

    private fun compareVersions(left: String, right: String): Int {
        val leftParts = parseVersion(left) ?: error("Invalid release version: $left")
        val rightParts = parseVersion(right) ?: error("Invalid installed version: $right")
        for (index in 0 until maxOf(leftParts.size, rightParts.size)) {
            val comparison = (leftParts.getOrElse(index) { 0 }).compareTo(rightParts.getOrElse(index) { 0 })
            if (comparison != 0) return comparison
        }
        return 0
    }

    private fun parseVersion(version: String): List<Int>? {
        if (!version.matches(Regex("\\d+(\\.\\d+){0,3}"))) return null
        return version.split('.').mapNotNull { it.toIntOrNull() }.takeIf { it.size == version.count { char -> char == '.' } + 1 }
    }
}
