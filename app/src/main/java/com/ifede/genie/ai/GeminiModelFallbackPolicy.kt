package com.ifede.genie.ai

/**
 * Explicit model unavailability and transient upstream server failures may justify
 * trying another discovered Flash model. Quota/authentication/request errors must not fan out.
 */
internal object GeminiModelFallbackPolicy {
    const val MAX_ATTEMPTS = 3

    fun isTransientServerError(httpCode: Int): Boolean =
        httpCode == 500 || httpCode == 502 || httpCode == 503 || httpCode == 504
}
