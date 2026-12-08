package com.lanpinggai.lan2fa.domain.model

/**
 * Metadata for an available GitHub Release update.
 */
data class AppUpdateRelease(
    val tagName: String,
    val versionName: String,
    val releaseName: String,
    val releaseNotes: String,
    val htmlUrl: String,
    val apkFileName: String,
    val apkDownloadUrl: String,
    val apkSizeBytes: Long,
    val sha256Hex: String?,
    val sha256SumsUrl: String?,
    val publishedAt: String
)

/**
 * UI progress/state for downloading and installing an update APK.
 */
sealed interface UpdateDownloadState {
    data object Idle : UpdateDownloadState

    data class Downloading(
        val downloadedBytes: Long,
        val totalBytes: Long
    ) : UpdateDownloadState

    data object Verifying : UpdateDownloadState

    data class ReadyToInstall(
        val apkFilePath: String,
        val requiresUnknownSourcesPermission: Boolean
    ) : UpdateDownloadState

    data class Error(
        val message: String
    ) : UpdateDownloadState
}
