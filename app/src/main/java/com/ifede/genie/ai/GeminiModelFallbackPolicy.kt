package com.ifede.genie.ai

/**
 * Only transient upstream server failures justify discovering another Flash model.
 * Quota/authentication/request errors must not fan out to additional models.
 */
internal object GeminiModelFallbackPolicy {
    const val MAX_ATTEMPTS = 3

    fun isTransientServerError(httpCode: Int): Boolean =
        httpCode == 500 || httpCode == 502 || httpCode == 503 || httpCode == 504
}
