package com.lanpinggai.lan2fa.ui.components

import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import androidx.biometric.BiometricManager
import androidx.biometric.BiometricPrompt
import androidx.core.content.ContextCompat
import androidx.fragment.app.FragmentActivity

enum class BiometricModality {
    FINGERPRINT,
    FACE,
    FINGERPRINT_AND_FACE,
    GENERIC,
    NONE
}

enum class BiometricStatus {
    AVAILABLE,
    NOT_ENROLLED,
    NO_HARDWARE,
    UNAVAILABLE
}

data class BiometricCapability(
    val modality: BiometricModality,
    val status: BiometricStatus
) {
    val isAvailable: Boolean get() = status == BiometricStatus.AVAILABLE

    val shortLabel: String
        get() = when (modality) {
            BiometricModality.FINGERPRINT -> "指纹"
            BiometricModality.FACE -> "人脸"
            BiometricModality.FINGERPRINT_AND_FACE -> "指纹 / 人脸"
            BiometricModality.GENERIC -> "生物识别"
            BiometricModality.NONE -> "指纹 / 人脸"
        }

    val unlockLabel: String
        get() = when (modality) {
            BiometricModality.FINGERPRINT -> "指纹解锁"
            BiometricModality.FACE -> "人脸解锁"
            BiometricModality.FINGERPRINT_AND_FACE -> "指纹 / 人脸解锁"
            BiometricModality.GENERIC -> "生物识别解锁"
            BiometricModality.NONE -> "指纹 / 人脸解锁"
        }

    val verifyButtonLabel: String
        get() = when (modality) {
            BiometricModality.FINGERPRINT -> "使用指纹验证"
            BiometricModality.FACE -> "使用人脸验证"
            BiometricModality.FINGERPRINT_AND_FACE -> "使用指纹 / 人脸验证"
            BiometricModality.GENERIC -> "使用生物识别验证"
            BiometricModality.NONE -> "使用指纹 / 人脸验证"
        }

    val verifySubtitle: String
        get() = when (modality) {
            BiometricModality.FINGERPRINT -> "请验证指纹"
            BiometricModality.FACE -> "请验证人脸"
            BiometricModality.FINGERPRINT_AND_FACE -> "请验证指纹 / 人脸"
            else -> "请验证身份"
        }

    val unavailableMessage: String
        get() = when (status) {
            BiometricStatus.AVAILABLE -> ""
            BiometricStatus.NOT_ENROLLED -> when (modality) {
                BiometricModality.FINGERPRINT -> "当前系统未录入指纹"
                BiometricModality.FACE -> "当前系统未录入人脸"
                BiometricModality.FINGERPRINT_AND_FACE -> "当前系统未录入指纹或人脸"
                else -> "当前系统未录入生物识别"
            }
            BiometricStatus.NO_HARDWARE -> "当前设备不支持指纹 / 人脸"
            BiometricStatus.UNAVAILABLE -> "${shortLabel}暂不可用"
        }
}

/**
 * Hardware BiometricPrompt (BIOMETRIC_STRONG: fingerprint / Class 3 face) helper
 * with fine-grained fingerprint vs face modality & enrollment detection.
 */
object BiometricHelper {

    fun getCapability(context: Context): BiometricCapability {
        val pm = context.packageManager
        val hasFingerprintHw = pm.hasSystemFeature(PackageManager.FEATURE_FINGERPRINT)
        val hasFaceHw = Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q &&
            pm.hasSystemFeature(PackageManager.FEATURE_FACE)

        val authCode = BiometricManager.from(context)
            .canAuthenticate(BiometricManager.Authenticators.BIOMETRIC_STRONG)

        val status = when (authCode) {
            BiometricManager.BIOMETRIC_SUCCESS -> BiometricStatus.AVAILABLE
            BiometricManager.BIOMETRIC_ERROR_NONE_ENROLLED -> BiometricStatus.NOT_ENROLLED
            BiometricManager.BIOMETRIC_ERROR_NO_HARDWARE -> BiometricStatus.NO_HARDWARE
            else -> BiometricStatus.UNAVAILABLE
        }

        val modality = when {
            hasFingerprintHw && hasFaceHw -> {
                // If both hardware HALs exist and biometrics are enrolled, check if fingerprints are enrolled.
                // If no fingerprint is enrolled while BIOMETRIC_SUCCESS is true, only face is active.
                if (status == BiometricStatus.AVAILABLE && hasEnrolledFingerprints(context) == false) {
                    BiometricModality.FACE
                } else {
                    BiometricModality.FINGERPRINT_AND_FACE
                }
            }
            hasFingerprintHw -> BiometricModality.FINGERPRINT
            hasFaceHw -> BiometricModality.FACE
            status == BiometricStatus.AVAILABLE || status == BiometricStatus.NOT_ENROLLED -> BiometricModality.GENERIC
            else -> BiometricModality.NONE
        }

        return BiometricCapability(modality = modality, status = status)
    }

    fun isStrongBiometricAvailable(context: Context): Boolean = getCapability(context).isAvailable

    private fun hasEnrolledFingerprints(context: Context): Boolean? {
        return runCatching {
            val service = context.getSystemService("fingerprint") ?: return null
            val detected = service.javaClass.getMethod("isHardwareDetected").invoke(service) as? Boolean
            if (detected != true) return false
            service.javaClass.getMethod("hasEnrolledFingerprints").invoke(service) as? Boolean
        }.getOrNull()
    }

    fun authenticate(
        activity: FragmentActivity,
        title: String,
        subtitle: String,
        negativeButtonText: String = "取消",
        onSuccess: () -> Unit,
        onError: (String) -> Unit = {},
        onCancel: () -> Unit = {}
    ) {
        val executor = ContextCompat.getMainExecutor(activity)
        val callback = object : BiometricPrompt.AuthenticationCallback() {
            override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) {
                super.onAuthenticationSucceeded(result)
                onSuccess()
            }

            override fun onAuthenticationError(errorCode: Int, errString: CharSequence) {
                super.onAuthenticationError(errorCode, errString)
                if (errorCode == BiometricPrompt.ERROR_NEGATIVE_BUTTON ||
                    errorCode == BiometricPrompt.ERROR_USER_CANCELED ||
                    errorCode == BiometricPrompt.ERROR_CANCELED
                ) {
                    onCancel()
                } else {
                    onError(errString.toString())
                }
            }
        }

        val promptBuilder = BiometricPrompt.PromptInfo.Builder()
            .setTitle(title)
            .setNegativeButtonText(negativeButtonText)
            .setAllowedAuthenticators(BiometricManager.Authenticators.BIOMETRIC_STRONG)

        if (subtitle.isNotBlank()) {
            promptBuilder.setSubtitle(subtitle)
        }

        BiometricPrompt(activity, executor, callback).authenticate(promptBuilder.build())
    }
}
