package dev.pocketshare.runtime

import android.content.Context
import android.content.Intent
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.core.content.FileProvider
import androidx.core.content.pm.PackageInfoCompat
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import org.json.JSONException
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

/** Latest APK found on the GitHub release feed. */
data class AvailableUpdate(
    val versionName: String,
    val downloadUrl: String,
    val sizeBytes: Long,
)

enum class UpdateError {
    NETWORK,
    HTTP,
    RATE_LIMIT,
    NO_APK,
    DOWNLOAD,
    INVALID_APK,
    STORAGE,
    INSTALL,
}

class UpdateException(
    val error: UpdateError,
    cause: Throwable? = null,
) : Exception(error.name, cause)

/** True when [remote] is a newer dotted version than [current]. */
fun isNewerVersion(
    remote: String,
    current: String,
): Boolean {
    val remoteParts = versionParts(remote)
    val currentParts = versionParts(current)
    if (remoteParts.isEmpty() || currentParts.isEmpty()) return false
    val count = maxOf(remoteParts.size, currentParts.size)
    for (index in 0 until count) {
        val left = remoteParts.getOrElse(index) { 0 }
        val right = currentParts.getOrElse(index) { 0 }
        if (left != right) return left > right
    }
    return false
}

private fun versionParts(value: String): List<Int> {
    val core =
        value
            .trim()
            .removePrefix("v")
            .removePrefix("V")
            .substringBefore('-')
            .substringBefore('+')
    val parts = core.split('.')
    if (parts.any { part -> part.isEmpty() || part.any { it !in '0'..'9' } }) return emptyList()
    return parts.mapNotNull { it.toIntOrNull() }
}

/** Checks GitHub Releases, downloads the APK in-app and hands it to the system installer. */
class AppUpdater(
    context: Context,
) {
    private val appContext = context.applicationContext
    private val packageManager = appContext.packageManager
    private val updatesDir = File(appContext.cacheDir, UPDATES_DIR)

    fun currentVersionName(): String = packageInfo()?.versionName ?: "-"

    fun currentVersionCode(): Long = packageInfo()?.let { PackageInfoCompat.getLongVersionCode(it) } ?: 0L

    suspend fun checkForUpdate(): Result<AvailableUpdate?> =
        withContext(Dispatchers.IO) {
            try {
                Result.success(fetchLatest())
            } catch (error: CancellationException) {
                throw error
            } catch (error: UpdateException) {
                Result.failure(error)
            } catch (error: IOException) {
                Result.failure(UpdateException(UpdateError.NETWORK, error))
            } catch (error: JSONException) {
                Result.failure(UpdateException(UpdateError.HTTP, error))
            } catch (error: SecurityException) {
                Result.failure(UpdateException(UpdateError.NETWORK, error))
            }
        }

    fun cachedUpdate(update: AvailableUpdate): File? {
        val file = File(updatesDir, updateFileName(update.versionName))
        if (!file.isFile || file.length() <= 0L) return null
        return runCatching {
            validateApk(file)
            file
        }.getOrNull()
    }

    suspend fun downloadUpdate(
        update: AvailableUpdate,
        onProgress: (downloadedBytes: Long, totalBytes: Long) -> Unit,
    ): Result<File> =
        withContext(Dispatchers.IO) {
            try {
                Result.success(download(update, onProgress))
            } catch (error: CancellationException) {
                throw error
            } catch (error: UpdateException) {
                Result.failure(error)
            } catch (error: IOException) {
                Result.failure(UpdateException(UpdateError.DOWNLOAD, error))
            } catch (error: SecurityException) {
                Result.failure(UpdateException(UpdateError.DOWNLOAD, error))
            }
        }

    fun canInstallPackages(): Boolean = packageManager.canRequestPackageInstalls()

    fun openInstallPermissionSettings() {
        val intent =
            Intent(
                Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                Uri.parse("package:${appContext.packageName}"),
            ).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
        runCatching { appContext.startActivity(intent) }
    }

    fun installApk(file: File): Result<Unit> =
        runCatching {
            val uri = FileProvider.getUriForFile(appContext, "${appContext.packageName}.fileprovider", file)
            val intent =
                Intent(Intent.ACTION_VIEW).apply {
                    setDataAndType(uri, APK_MIME_TYPE)
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_GRANT_READ_URI_PERMISSION)
                }
            appContext.startActivity(intent)
        }

    private fun fetchLatest(): AvailableUpdate? {
        val body = httpGetText(LATEST_RELEASE_URL, GITHUB_ACCEPT)
        val json = JSONObject(body)
        val version =
            json
                .optString("tag_name")
                .trim()
                .removePrefix("v")
                .removePrefix("V")
        if (version.isEmpty() || !isNewerVersion(version, currentVersionName())) return null
        val assets = json.optJSONArray("assets") ?: throw UpdateException(UpdateError.NO_APK)
        val candidates = mutableListOf<Pair<String, AvailableUpdate>>()
        for (index in 0 until assets.length()) {
            val asset = assets.optJSONObject(index) ?: continue
            val name = asset.optString("name")
            val url = asset.optString("browser_download_url")
            if (!name.endsWith(".apk", ignoreCase = true) || !isTrustedUrl(url)) continue
            val candidate =
                AvailableUpdate(
                    versionName = version,
                    downloadUrl = url,
                    sizeBytes = asset.optLong("size"),
                )
            candidates += name to candidate
        }
        // Split releases ship one APK per ABI. Install the one that matches this phone, never
        // another architecture's build. Older universal releases still work as a fallback.
        val chosen =
            selectApkAsset(candidates.map { it.first }, Build.SUPPORTED_ABIS.toList())
                ?: throw UpdateException(UpdateError.NO_APK)
        return candidates.first { it.first == chosen }.second
    }

    private suspend fun download(
        update: AvailableUpdate,
        onProgress: (downloadedBytes: Long, totalBytes: Long) -> Unit,
    ): File {
        if (!updatesDir.exists() && !updatesDir.mkdirs()) throw UpdateException(UpdateError.STORAGE)
        updatesDir.listFiles()?.forEach { file -> if (file.isFile) file.delete() }
        val target = File(updatesDir, updateFileName(update.versionName))
        val partial = File(updatesDir, "${target.name}.part")
        val connection = openFollowingRedirects(update.downloadUrl, DOWNLOAD_ACCEPT)
        var completed = false
        try {
            val code = connection.responseCode
            if (code !in 200..299) throw UpdateException(UpdateError.DOWNLOAD)
            val total = connection.contentLengthLong.takeIf { it > 0L } ?: update.sizeBytes
            var downloaded = 0L
            connection.inputStream.use { input ->
                partial.outputStream().use { output ->
                    val buffer = ByteArray(BUFFER_BYTES)
                    while (true) {
                        currentCoroutineContext().ensureActive()
                        val read = input.read(buffer)
                        if (read < 0) break
                        output.write(buffer, 0, read)
                        downloaded += read
                        onProgress(downloaded, total)
                    }
                }
            }
            if (downloaded <= 0L || (total > 0L && downloaded != total)) {
                throw UpdateException(UpdateError.DOWNLOAD)
            }
            if (!partial.renameTo(target)) throw UpdateException(UpdateError.STORAGE)
            validateApk(target)
            completed = true
            return target
        } finally {
            connection.disconnect()
            if (!completed) {
                partial.delete()
                target.delete()
            }
        }
    }

    private fun validateApk(file: File) {
        val archive =
            packageManager.getPackageArchiveInfo(file.absolutePath, 0)
                ?: throw UpdateException(UpdateError.INVALID_APK)
        val archiveCode = runCatching { PackageInfoCompat.getLongVersionCode(archive) }.getOrDefault(0L)
        if (archive.packageName != appContext.packageName || archiveCode <= currentVersionCode()) {
            throw UpdateException(UpdateError.INVALID_APK)
        }
    }

    private fun httpGetText(
        url: String,
        accept: String,
    ): String {
        val connection = openFollowingRedirects(url, accept)
        try {
            val code = connection.responseCode
            if (code == 403 || code == 429) throw UpdateException(UpdateError.RATE_LIMIT)
            if (code !in 200..299) throw UpdateException(UpdateError.HTTP)
            val text = connection.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
            if (text.length > MAX_RESPONSE_CHARS) throw UpdateException(UpdateError.HTTP)
            return text
        } finally {
            connection.disconnect()
        }
    }

    private fun openFollowingRedirects(
        url: String,
        accept: String,
    ): HttpURLConnection {
        var current = url
        repeat(MAX_REDIRECTS) {
            if (!isTrustedUrl(current)) throw UpdateException(UpdateError.NETWORK)
            val connection = openConnection(current, accept)
            val code = connection.responseCode
            if (code in REDIRECT_CODES) {
                val location = connection.getHeaderField("Location")
                connection.disconnect()
                if (location.isNullOrBlank()) throw UpdateException(UpdateError.NETWORK)
                current = URL(URL(current), location).toString()
                return@repeat
            }
            return connection
        }
        throw UpdateException(UpdateError.NETWORK)
    }

    private fun openConnection(
        url: String,
        accept: String,
    ): HttpURLConnection {
        val connection =
            (URL(url).openConnection() as? HttpURLConnection)
                ?: throw UpdateException(UpdateError.NETWORK)
        connection.instanceFollowRedirects = false
        connection.connectTimeout = TIMEOUT_MILLIS
        connection.readTimeout = TIMEOUT_MILLIS
        connection.setRequestProperty("Accept", accept)
        connection.setRequestProperty("User-Agent", "PocketShare/${currentVersionName()}")
        return connection
    }

    private fun packageInfo(): PackageInfo? =
        try {
            packageManager.getPackageInfo(appContext.packageName, 0)
        } catch (_: PackageManager.NameNotFoundException) {
            null
        }

    private fun updateFileName(versionName: String): String {
        val safe = versionName.filter { it.isLetterOrDigit() || it == '.' || it == '-' || it == '_' }
        val abi = Build.SUPPORTED_ABIS.firstOrNull { abi -> abi.startsWith("arm64") || abi == "x86_64" }
        val suffix = abi?.filter { it.isLetterOrDigit() || it == '-' || it == '_' }?.let { "-$it" }.orEmpty()
        return "PocketShare-${safe.ifEmpty { "update" }}$suffix.apk"
    }

    private companion object {
        const val LATEST_RELEASE_URL = "https://api.github.com/repos/muhammad1505/PhoneServer/releases/latest"
        const val GITHUB_ACCEPT = "application/vnd.github+json"
        const val DOWNLOAD_ACCEPT = "application/octet-stream"
        const val APK_MIME_TYPE = "application/vnd.android.package-archive"
        const val UPDATES_DIR = "updates"
        const val TIMEOUT_MILLIS = 20_000
        const val BUFFER_BYTES = 64 * 1024
        const val MAX_RESPONSE_CHARS = 512 * 1024
        const val MAX_REDIRECTS = 5
        val REDIRECT_CODES = setOf(301, 302, 303, 307, 308)
    }
}

/** Picks the APK asset name that matches the device ABI, or the universal APK when present. */
internal fun selectApkAsset(
    names: List<String>,
    supportedAbis: List<String>,
): String? {
    val apks = names.filter { it.endsWith(".apk", ignoreCase = true) }
    val deviceTags =
        supportedAbis
            .mapNotNull { abi ->
                when {
                    abi.startsWith("arm64", ignoreCase = true) -> "arm64-v8a"
                    abi.equals("x86_64", ignoreCase = true) -> "x86_64"
                    abi.startsWith("armeabi", ignoreCase = true) -> "armeabi-v7a"
                    else -> null
                }
            }.distinct()
    val tagged = apks.filter { name -> ABI_TAGS.any { name.contains(it, ignoreCase = true) } }
    val universal = apks.filter { name -> ABI_TAGS.none { name.contains(it, ignoreCase = true) } }
    return tagged.firstOrNull { name -> deviceTags.any { name.contains(it, ignoreCase = true) } }
        ?: universal.firstOrNull { it.startsWith("PocketShare", ignoreCase = true) }
        ?: universal.firstOrNull()
}

private val ABI_TAGS = listOf("arm64-v8a", "x86_64", "armeabi-v7a")

private fun isTrustedUrl(url: String): Boolean {
    val parsed = runCatching { URL(url) }.getOrNull() ?: return false
    if (parsed.protocol != "https") return false
    val host = parsed.host.lowercase()
    return host == "github.com" ||
        host == "api.github.com" ||
        host.endsWith(".github.com") ||
        host.endsWith(".githubusercontent.com")
}
