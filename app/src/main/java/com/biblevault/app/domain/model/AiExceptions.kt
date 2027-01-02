package com.biblevault.app.domain.model

import java.io.IOException

/**
 * Android Device Genuine Offline Exception
 * Thrown ONLY when the device has no usable network connection.
 */
class AiOfflineException(
    message: String = "You're offline. Check your internet connection."
) : IOException(message)

/**
 * Backend DNS Failure Exception
 * Thrown when device has internet connection, but the backend server hostname/DNS fails to resolve.
 */
class AiBackendDnsException(
    message: String = "BibleNova AI cannot reach the backend server. Please try again.",
    cause: Throwable? = null
) : IOException(message, cause)

/**
 * Backend Unreachable Exception
 * Thrown when the device is online but cannot connect to the BibleNova AI backend server.
 */
class AiBackendUnreachableException(
    message: String = "BibleNova AI cannot reach the backend server. Please try again.",
    cause: Throwable? = null
) : IOException(message, cause)

/**
 * TLS/SSL Handshake & Certificate Exception
 * Thrown when HTTPS/TLS handshake or certificate verification fails.
 */
class AiTlsException(
    message: String = "Secure connection to BibleNova AI server failed. Please verify your system date/time or network.",
    cause: Throwable? = null
) : IOException(message, cause)

/**
 * Backend URL Not Configured Exception
 * Thrown when the build is run without a configured production HTTPS backend URL.
 */
class AiBackendNotConfiguredException(
    message: String = "BibleNova AI is temporarily unavailable. Please try again."
) : IOException(message)

class AiNetworkException(
    message: String = "BibleNova AI cannot reach the backend server. Please try again.",
    cause: Throwable? = null
) : IOException(message, cause)

class AiAppCheckException(
    message: String = "App integrity verification failed. Please try again."
) : IOException(message)

class AiAuthenticationException(
    message: String = "Bible AI authentication needs attention."
) : IOException(message)

class AiPermissionException(
    message: String = "Bible AI service access is restricted. Please check your setup."
) : IOException(message)

class AiModelException(
    message: String = "Configured AI model is unavailable or not found."
) : IOException(message)

class AiRateLimitException(
    message: String = "Bible AI is temporarily busy. Please try again shortly."
) : IOException(message)

class AiDailyLimitException(
    message: String = "You have reached your daily AI answer limit.",
    val resetAtMillis: Long? = null,
    val tier: String? = null,
    val limit: Int? = null,
    val used: Int? = null,
    val remaining: Int? = null
) : IOException(message)

class AiRewardVerificationException(
    message: String = "Ad reward verification is required before generating this answer.",
    val errorCode: String = "REWARD_REQUIRED"
) : IOException(message)

class AiProviderQuotaException(
    message: String = "BibleNova AI is temporarily at capacity. Your daily quota was not charged — please try again shortly."
) : IOException(message)

class AiSafetyBlockedException(
    message: String = "This question was filtered by safety policies. Please try rephrasing."
) : IOException(message)

class AiTimeoutException(
    message: String = "The AI request took too long. Please try again."
) : IOException(message)

class AiServerException(
    message: String = "The backend server encountered an error. Please try again."
) : IOException(message)

class AiServiceException(
    message: String = "Bible AI is temporarily unavailable."
) : IOException(message)

class AiProviderException(
    message: String = "Bible AI upstream provider is temporarily unavailable."
) : IOException(message)

class AiConfigurationException(
    message: String = "Bible AI configuration is incomplete."
) : IOException(message)

class AiResponseException(
    message: String = "Bible AI returned an unexpected response."
) : IOException(message)
