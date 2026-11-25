package com.example.domain.ai

import android.util.Log
import kotlinx.coroutines.CancellationException
import java.net.ConnectException
import java.net.NoRouteToHostException
import java.net.SocketTimeoutException
import java.net.UnknownHostException

/**
 * Centralized Firebase AI Logic model configuration and selective fallback executor.
 *
 * - Primary model: [PRIMARY_MODEL] (`gemini-3.8-flash`)
 * - Fallback model: [FALLBACK_MODEL] (`gemini-3.5-flash-lite`)
 *
 * Selective fallback triggers ONLY on model unavailability/deprecation (404 / no longer available)
 * or rate-limit/capacity overload (429 / 503 / RESOURCE_EXHAUSTED / overloaded).
 * App Check / Play Integrity (403), geo-restrictions, offline/network errors, timeouts,
 * and coroutine cancellations fail fast so diagnostics remain accurate and transparent.
 */
object FirebaseAiModelPolicy {

    const val PRIMARY_MODEL = "gemini-3.8-flash"
    const val FALLBACK_MODEL = "gemini-3.5-flash-lite"

    val MODEL_CHAIN: List<String> = listOf(PRIMARY_MODEL, FALLBACK_MODEL)

    private val DEPRECATED_GEMINI_MODELS = setOf(
        "gemini-2.5-flash",
        "gemini-2.5-flash-lite",
        "gemini-2.0-flash",
        "gemini-2.0-pro",
        "gemini-1.5-flash",
        "gemini-1.5-pro",
        "gemini-pro"
    )

    fun isDeprecatedModel(modelName: String?): Boolean {
        val clean = AiSettings.sanitizeModel(modelName).lowercase()
        return clean.isNotBlank() && clean in DEPRECATED_GEMINI_MODELS
    }

    /**
     * Determines whether an exception from [PRIMARY_MODEL] should trigger a transparent
     * retry against [FALLBACK_MODEL].
     */
    fun shouldFallbackToSecondaryModel(error: Throwable): Boolean {
        if (error is CancellationException) return false

        val chain = collectCauseChain(error)
        if (chain.any {
                it is UnknownHostException ||
                    it is ConnectException ||
                    it is NoRouteToHostException ||
                    it is SocketTimeoutException
            }
        ) {
            return false
        }

        val combinedText = chain.joinToString(" | ") { t ->
            "${t::class.java.simpleName}: ${t.message.orEmpty()}"
        }

        // Fail fast on App Check / Play Integrity / Auth / 403 errors
        if (containsAnyIgnoreCase(
                combinedText,
                "appcheck",
                "app check",
                "403",
                "permission_denied",
                "unauthenticated",
                "play integrity",
                "integrity"
            )
        ) {
            return false
        }

        // Fail fast on geo-restriction errors
        if (containsAnyIgnoreCase(
                combinedText,
                "location is not supported",
                "user location",
                "region",
                "country",
                "geo"
            )
        ) {
            return false
        }

        // Fail fast on offline / DNS / socket / timeout / uninitialized SDK errors
        if (containsAnyIgnoreCase(
                combinedText,
                "unknownhost",
                "unable to resolve host",
                "failed to connect",
                "network is unreachable",
                "connection refused",
                "connection reset",
                "socket",
                "ssl",
                "timeout",
                "timed out",
                "firebaseapp is not initialized"
            )
        ) {
            return false
        }

        // Trigger fallback ONLY on model unavailability/deprecation or quota/overload
        return containsAnyIgnoreCase(
            combinedText,
            "404",
            "not_found",
            "not found",
            "no longer available",
            "deprecated",
            "unsupported model",
            "invalid model",
            "model is not supported",
            "model is not available",
            "429",
            "resource_exhausted",
            "quota",
            "rate limit",
            "too many requests",
            "503",
            "service unavailable",
            "overloaded",
            "high demand",
            "capacity"
        )
    }

    /**
     * Executes [block] with [primaryModel], selectively falling back to [fallbackModel]
     * only when [shouldFallbackToSecondaryModel] returns true.
     */
    suspend fun <T> executeWithFallback(
        tag: String,
        primaryModel: String = PRIMARY_MODEL,
        fallbackModel: String = FALLBACK_MODEL,
        onFallback: ((fromModel: String, toModel: String, error: Throwable) -> Unit)? = null,
        block: suspend (modelName: String) -> T
    ): T {
        return try {
            block(primaryModel)
        } catch (e: CancellationException) {
            throw e
        } catch (primaryErr: Exception) {
            if (fallbackModel.isBlank() ||
                fallbackModel == primaryModel ||
                !shouldFallbackToSecondaryModel(primaryErr)
            ) {
                throw primaryErr
            }
            Log.w(
                tag,
                "Primary model '$primaryModel' unavailable/throttled (${primaryErr::class.java.simpleName}); falling back to '$fallbackModel'."
            )
            onFallback?.invoke(primaryModel, fallbackModel, primaryErr)
            try {
                block(fallbackModel)
            } catch (e: CancellationException) {
                throw e
            } catch (fallbackErr: Exception) {
                Log.e(
                    tag,
                    "Fallback model '$fallbackModel' also failed (${fallbackErr::class.java.simpleName}).",
                    fallbackErr
                )
                throw fallbackErr
            }
        }
    }

    private fun collectCauseChain(error: Throwable): List<Throwable> {
        val list = mutableListOf<Throwable>()
        var current: Throwable? = error
        var depth = 0
        while (current != null && depth < 5 && current !in list) {
            list.add(current)
            current = current.cause
            depth++
        }
        return list
    }

    private fun containsAnyIgnoreCase(text: String, vararg needles: String): Boolean {
        return needles.any { text.contains(it, ignoreCase = true) }
    }
}
