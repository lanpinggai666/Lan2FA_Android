package com.lanpinggai.lan2fa.data.update

import android.content.Context
import com.lanpinggai.lan2fa.BuildConfig
import com.lanpinggai.lan2fa.domain.model.AppUpdateRelease
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.security.MessageDigest
import java.util.Locale
import java.util.concurrent.TimeUnit
import javax.net.ssl.SSLException
import kotlin.coroutines.coroutineContext

/**
 * Semantic version comparator supporting tags like "v1.0.1", "1.10.0", "1.2.0-beta.1".
 */
object AppVersionComparator {

    fun normalize(raw: String): String =
        raw.trim().removePrefix("v").removePrefix("V").trim()

    fun isNewer(remoteVersion: String, currentVersion: String): Boolean =
        compare(remoteVersion, currentVersion) > 0

    fun compare(remoteRaw: String, localRaw: String): Int {
        val rClean = normalize(remoteRaw).substringBefore('+')
        val lClean = normalize(localRaw).substringBefore('+')

        val rCore = rClean.substringBefore('-')
        val lCore = lClean.substringBefore('-')

        val rParts = parseNumericParts(rCore)
        val lParts = parseNumericParts(lCore)
        val maxLen = maxOf(rParts.size, lParts.size)
        for (i in 0 until maxLen) {
            val rv = rParts.getOrElse(i) { 0L }
            val lv = lParts.getOrElse(i) { 0L }
            if (rv != lv) return rv.compareTo(lv)
        }

        val rPre = if ('-' in rClean) rClean.substringAfter('-') else ""
        val lPre = if ('-' in lClean) lClean.substringAfter('-') else ""
        if (rPre.isEmpty() && lPre.isEmpty()) return 0
        if (rPre.isEmpty()) return 1 // Final release > prerelease
        if (lPre.isEmpty()) return -1

        val rPreParts = rPre.split('.')
        val lPreParts = lPre.split('.')
        val maxPre = maxOf(rPreParts.size, lPreParts.size)
        for (i in 0 until maxPre) {
            if (i >= rPreParts.size) return -1
            if (i >= lPreParts.size) return 1
            val a = rPreParts[i]
            val b = lPreParts[i]
            val aNum = a.toLongOrNull()
            val bNum = b.toLongOrNull()
            val cmp = when {
                aNum != null && bNum != null -> aNum.compareTo(bNum)
                aNum != null -> -1 // SemVer 2.0.0: numeric identifiers < non-numeric
                bNum != null -> 1
                else -> a.compareTo(b)
            }
            if (cmp != 0) return cmp
        }
        return 0
    }

    private fun parseNumericParts(core: String): List<Long> =
        if (core.isBlank()) listOf(0L)
        else core.split('.').map { seg ->
            seg.takeWhile { it.isDigit() }.toLongOrNull() ?: 0L
        }
}

sealed interface UpdateCheckResult {
    data class Available(val release: AppUpdateRelease) : UpdateCheckResult
    data class UpToDate(val currentVersion: String) : UpdateCheckResult
    data class Error(val message: String) : UpdateCheckResult
}

@Serializable
internal data class GitHubReleaseDto(
    @SerialName("tag_name") val tagName: String = "",
    val name: String = "",
    val body: String = "",
    val draft: Boolean = false,
    val prerelease: Boolean = false,
    @SerialName("html_url") val htmlUrl: String = "",
    @SerialName("published_at") val publishedAt: String = "",
    val assets: List<GitHubAssetDto> = emptyList()
)

@Serializable
internal data class GitHubAssetDto(
    val name: String = "",
    val size: Long = 0L,
    @SerialName("browser_download_url") val browserDownloadUrl: String = "",
    val digest: String? = null
)

/**
 * Checks GitHub Releases for `lanpinggai666/Lan2FA_Android`, downloads the release APK over HTTPS,
 * verifies SHA-256 integrity, and prepares the FileProvider APK for package installation.
 */
class UpdateRepository(
    private val context: Context,
    private val okHttpClient: OkHttpClient,
    private val json: Json
) {
    companion object {
        const val REPO_OWNER = "lanpinggai666"
        const val REPO_NAME = "Lan2FA_Android"
        const val LATEST_RELEASE_API_URL =
            "https://api.github.com/repos/$REPO_OWNER/$REPO_NAME/releases/latest"
        const val RELEASES_PAGE_URL =
            "https://github.com/$REPO_OWNER/$REPO_NAME/releases"

        private val HEX_64_REGEX = Regex("^[0-9a-f]{64}$")
        private const val MAX_JSON_BYTES = 2L * 1024L * 1024L
        private const val MAX_APK_BYTES = 200L * 1024L * 1024L

        internal fun parseGitHubReleaseJson(rawJson: String, json: Json): AppUpdateRelease? {
            val dto = runCatching { json.decodeFromString<GitHubReleaseDto>(rawJson) }.getOrNull()
                ?: return null
            if (dto.draft || dto.tagName.isBlank()) return null

            val versionName = AppVersionComparator.normalize(dto.tagName)
            if (versionName.isBlank()) return null

            val apkAssets = dto.assets.filter { asset ->
                asset.name.endsWith(".apk", ignoreCase = true) &&
                    asset.browserDownloadUrl.startsWith("https://", ignoreCase = true) &&
                    asset.size > 0L
            }
            val chosenApk = apkAssets.firstOrNull {
                !it.name.contains("unsigned", ignoreCase = true) &&
                    it.name.contains("release", ignoreCase = true)
            } ?: apkAssets.firstOrNull {
                !it.name.contains("unsigned", ignoreCase = true)
            } ?: apkAssets.firstOrNull()
            ?: return null

            val digestHex = extractSha256FromDigest(chosenApk.digest)
            val sumsAsset = dto.assets.firstOrNull { asset ->
                asset.name.equals("SHA256SUMS.txt", ignoreCase = true) &&
                    asset.browserDownloadUrl.startsWith("https://", ignoreCase = true)
            }

            val htmlUrl = dto.htmlUrl.takeIf { it.startsWith("https://", ignoreCase = true) }
                ?: RELEASES_PAGE_URL

            return AppUpdateRelease(
                tagName = dto.tagName.trim(),
                versionName = versionName,
                releaseName = dto.name.trim().ifBlank { dto.tagName.trim() },
                releaseNotes = formatReleaseNotes(dto.body),
                htmlUrl = htmlUrl,
                apkFileName = chosenApk.name.trim(),
                apkDownloadUrl = chosenApk.browserDownloadUrl.trim(),
                apkSizeBytes = chosenApk.size,
                sha256Hex = digestHex,
                sha256SumsUrl = sumsAsset?.browserDownloadUrl?.trim(),
                publishedAt = dto.publishedAt.trim()
            )
        }

        internal fun extractSha256FromDigest(digest: String?): String? {
            if (digest.isNullOrBlank()) return null
            val candidate = digest.trim()
                .lowercase(Locale.US)
                .removePrefix("sha256:")
                .trim()
            return candidate.takeIf { HEX_64_REGEX.matches(it) }
        }

        internal fun parseSha256Sums(content: String, targetFileName: String): String? {
            val targetBase = targetFileName.substringAfterLast('/').trim()
            for (rawLine in content.lineSequence()) {
                val line = rawLine.trim()
                if (line.isEmpty() || line.startsWith("#")) continue
                val parts = line.split(Regex("\\s+"), limit = 2)
                if (parts.size != 2) continue
                val hash = parts[0].lowercase(Locale.US)
                if (!HEX_64_REGEX.matches(hash)) continue
                val filePart = parts[1].trim().removePrefix("*").substringAfterLast('/')
                if (filePart.equals(targetBase, ignoreCase = true)) {
                    return hash
                }
            }
            return null
        }

        internal fun formatReleaseNotes(markdown: String): String {
            if (markdown.isBlank()) return ""
            val lines = markdown.replace("\r\n", "\n")
                .lines()
                .map { raw ->
                    var s = raw.trim()
                    if (s.startsWith("#")) {
                        s = s.trimStart('#').trim()
                    }
                    when {
                        s.startsWith("- ") -> "• " + s.removePrefix("- ").trim()
                        s.startsWith("* ") -> "• " + s.removePrefix("* ").trim()
                        else -> s
                    }
                        .replace("**", "")
                        .replace("`", "")
                }
                .filterNot { it.equals("校验", ignoreCase = true) || it.contains("SHA256SUMS.txt") }

            return lines.joinToString("\n")
                .replace(Regex("\n{3,}"), "\n\n")
                .trim()
        }
    }

    private val updatesDir: File
        get() = File(context.cacheDir, "updates").apply { if (!exists()) mkdirs() }

    private val downloadClient: OkHttpClient by lazy {
        okHttpClient.newBuilder()
            .readTimeout(60, TimeUnit.SECONDS)
            .callTimeout(10, TimeUnit.MINUTES)
            .build()
    }

    suspend fun checkLatestRelease(
        currentVersionName: String = BuildConfig.VERSION_NAME
    ): UpdateCheckResult = withContext(Dispatchers.IO) {
        val req = Request.Builder()
            .url(LATEST_RELEASE_API_URL)
            .header("Accept", "application/vnd.github+json")
            .header("User-Agent", "Lan2FA-Android/$currentVersionName")
            .get()
            .build()

        val call = okHttpClient.newCall(req)
        val cancelHandle = coroutineContext[Job]?.invokeOnCompletion { call.cancel() }

        try {
            call.execute().use { resp ->
                if (resp.code == 404) {
                    cleanupUpdatesDir()
                    return@withContext UpdateCheckResult.UpToDate(currentVersionName)
                }
                if (resp.code == 403 || resp.code == 429) {
                    return@withContext UpdateCheckResult.Error("GitHub 请求过于频繁，请稍后重试或通过浏览器查看")
                }
                if (!resp.isSuccessful) {
                    return@withContext UpdateCheckResult.Error("检查更新失败 (HTTP ${resp.code})")
                }
                val bodyBytes = resp.body?.bytes()
                    ?: return@withContext UpdateCheckResult.Error("服务端返回为空")
                if (bodyBytes.size.toLong() > MAX_JSON_BYTES) {
                    return@withContext UpdateCheckResult.Error("版本信息响应过大")
                }
                val release = parseGitHubReleaseJson(String(bodyBytes, Charsets.UTF_8), json)
                    ?: return@withContext UpdateCheckResult.Error("未找到可用的 APK 安装包")

                if (!AppVersionComparator.isNewer(release.versionName, currentVersionName)) {
                    cleanupUpdatesDir()
                    return@withContext UpdateCheckResult.UpToDate(currentVersionName)
                }

                UpdateCheckResult.Available(release)
            }
        } catch (ce: CancellationException) {
            throw ce
        } catch (_: SSLException) {
            UpdateCheckResult.Error("TLS/SSL 证书校验失败")
        } catch (e: IOException) {
            val msg = if (e.message?.contains("timeout", ignoreCase = true) == true) {
                "连接 GitHub 超时，请检查网络"
            } else {
                "无法连接 GitHub，请检查网络"
            }
            UpdateCheckResult.Error(msg)
        } catch (_: Exception) {
            UpdateCheckResult.Error("检查更新失败")
        } finally {
            cancelHandle?.dispose()
        }
    }

    /**
     * Returns the already-downloaded APK file if it exists locally and passes size + SHA-256 verification.
     */
    suspend fun getVerifiedCachedApkIfPresent(release: AppUpdateRelease): File? = withContext(Dispatchers.IO) {
        val target = targetApkFile(release)
        if (!target.isFile || target.length() <= 4L) return@withContext null
        if (release.apkSizeBytes > 0L && target.length() != release.apkSizeBytes) return@withContext null
        if (!hasZipMagicHeader(target)) return@withContext null

        val expectedSha = release.sha256Hex ?: return@withContext null
        val actualSha = computeFileSha256Hex(target) ?: return@withContext null
        if (constantTimeHexEquals(actualSha, expectedSha)) target else null
    }

    suspend fun downloadAndVerifyApk(
        release: AppUpdateRelease,
        onProgress: (downloadedBytes: Long, totalBytes: Long) -> Unit,
        onVerifying: () -> Unit
    ): Result<File> = withContext(Dispatchers.IO) {
        if (!release.apkDownloadUrl.startsWith("https://", ignoreCase = true)) {
            return@withContext Result.failure(IllegalArgumentException("仅支持通过 HTTPS 下载安装包"))
        }

        // Resolve expected SHA-256 upfront (from release API digest or SHA256SUMS.txt)
        val expectedSha = release.sha256Hex ?: fetchExpectedSha256FromSums(release)

        val finalFile = targetApkFile(release)
        if (finalFile.isFile &&
            (release.apkSizeBytes <= 0L || finalFile.length() == release.apkSizeBytes) &&
            hasZipMagicHeader(finalFile) &&
            expectedSha != null
        ) {
            onVerifying()
            val cachedSha = computeFileSha256Hex(finalFile)
            if (cachedSha != null && constantTimeHexEquals(cachedSha, expectedSha)) {
                return@withContext Result.success(finalFile)
            }
            finalFile.delete()
        }

        cleanupUpdatesDir()
        val partFile = File(updatesDir, "${finalFile.name}.part")
        if (partFile.exists()) partFile.delete()

        val req = Request.Builder()
            .url(release.apkDownloadUrl)
            .header("User-Agent", "Lan2FA-Android/${BuildConfig.VERSION_NAME}")
            .get()
            .build()

        val call = downloadClient.newCall(req)
        val cancelHandle = coroutineContext[Job]?.invokeOnCompletion { call.cancel() }

        try {
            call.execute().use { resp ->
                if (!resp.isSuccessful) {
                    return@withContext Result.failure(IOException("下载安装包失败 (HTTP ${resp.code})"))
                }
                val body = resp.body
                    ?: return@withContext Result.failure(IOException("下载响应为空"))
                val totalBytes = body.contentLength().takeIf { it > 0L } ?: release.apkSizeBytes
                if (totalBytes > MAX_APK_BYTES) {
                    return@withContext Result.failure(IOException("安装包体积异常，已中止下载"))
                }

                val digest = MessageDigest.getInstance("SHA-256")
                var downloaded = 0L
                var lastReportedAt = 0L
                val buf = ByteArray(32 * 1024)

                onProgress(0L, totalBytes)
                body.byteStream().use { input ->
                    FileOutputStream(partFile).use { output ->
                        while (true) {
                            coroutineContext.ensureActive()
                            val read = input.read(buf)
                            if (read < 0) break
                            if (read == 0) continue
                            downloaded += read
                            if (downloaded > MAX_APK_BYTES) {
                                throw IOException("安装包体积超出限制")
                            }
                            digest.update(buf, 0, read)
                            output.write(buf, 0, read)

                            val now = System.currentTimeMillis()
                            if (now - lastReportedAt >= 120L || downloaded == totalBytes) {
                                lastReportedAt = now
                                onProgress(downloaded, totalBytes)
                            }
                        }
                        output.fd.sync()
                    }
                }

                coroutineContext.ensureActive()
                onProgress(downloaded, maxOf(downloaded, totalBytes))
                onVerifying()

                if (downloaded <= 4L || (release.apkSizeBytes > 0L && downloaded != release.apkSizeBytes)) {
                    partFile.delete()
                    return@withContext Result.failure(IOException("安装包下载不完整，请重试"))
                }
                if (!hasZipMagicHeader(partFile)) {
                    partFile.delete()
                    return@withContext Result.failure(IOException("下载的文件不是有效的 APK 安装包"))
                }

                val actualSha = digest.digest().joinToString("") { "%02x".format(it) }
                if (expectedSha != null && !constantTimeHexEquals(actualSha, expectedSha)) {
                    partFile.delete()
                    return@withContext Result.failure(SecurityException("安装包 SHA-256 校验失败，请重试或通过浏览器下载"))
                }

                if (finalFile.exists()) finalFile.delete()
                if (!partFile.renameTo(finalFile)) {
                    partFile.copyTo(finalFile, overwrite = true)
                    partFile.delete()
                }

                Result.success(finalFile)
            }
        } catch (ce: CancellationException) {
            partFile.delete()
            throw ce
        } catch (e: IOException) {
            partFile.delete()
            Result.failure(IOException(e.message?.takeIf { it.isNotBlank() } ?: "下载安装包失败，请检查网络"))
        } catch (e: Exception) {
            partFile.delete()
            Result.failure(e)
        } finally {
            cancelHandle?.dispose()
        }
    }

    fun cleanupUpdatesDir() {
        runCatching {
            updatesDir.listFiles()?.forEach { file ->
                if (file.isFile) file.delete()
            }
        }
    }

    private fun targetApkFile(release: AppUpdateRelease): File {
        val safeVer = release.versionName.replace(Regex("[^A-Za-z0-9._-]"), "_")
        return File(updatesDir, "Lan2FA-$safeVer.apk")
    }

    private fun fetchExpectedSha256FromSums(release: AppUpdateRelease): String? {
        val sumsUrl = release.sha256SumsUrl ?: return null
        if (!sumsUrl.startsWith("https://", ignoreCase = true)) return null
        return runCatching {
            val req = Request.Builder()
                .url(sumsUrl)
                .header("User-Agent", "Lan2FA-Android/${BuildConfig.VERSION_NAME}")
                .get()
                .build()
            okHttpClient.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return@use null
                val bytes = resp.body?.bytes() ?: return@use null
                if (bytes.size > 64 * 1024) return@use null
                parseSha256Sums(String(bytes, Charsets.UTF_8), release.apkFileName)
            }
        }.getOrNull()
    }

    private fun hasZipMagicHeader(file: File): Boolean = runCatching {
        file.inputStream().use { input ->
            val hdr = ByteArray(4)
            val n = input.read(hdr)
            n == 4 && hdr[0] == 0x50.toByte() && hdr[1] == 0x4B.toByte() &&
                hdr[2] == 0x03.toByte() && hdr[3] == 0x04.toByte()
        }
    }.getOrDefault(false)

    private fun computeFileSha256Hex(file: File): String? = runCatching {
        val digest = MessageDigest.getInstance("SHA-256")
        val buf = ByteArray(32 * 1024)
        file.inputStream().use { input ->
            while (true) {
                val n = input.read(buf)
                if (n < 0) break
                if (n > 0) digest.update(buf, 0, n)
            }
        }
        digest.digest().joinToString("") { "%02x".format(it) }
    }.getOrNull()

    private fun constantTimeHexEquals(a: String, b: String): Boolean {
        val ab = a.lowercase(Locale.US).toByteArray(Charsets.US_ASCII)
        val bb = b.lowercase(Locale.US).toByteArray(Charsets.US_ASCII)
        return MessageDigest.isEqual(ab, bb)
    }
}
