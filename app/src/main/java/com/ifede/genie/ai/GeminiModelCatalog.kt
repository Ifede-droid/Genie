package com.ifede.genie.ai

import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.util.Locale

internal data class GeminiModelDescriptor(
    val name: String,
    val supportsGenerateContent: Boolean
)

/**
 * Discovers usable model identifiers from the API instead of assuming that a
 * model name embedded in the app will remain available forever.
 *
 * ListModels proves discovery access only; generation is verified separately.
 */
internal object GeminiModelCatalog {
    private const val ENDPOINT = "https://generativelanguage.googleapis.com/v1beta/models?pageSize=1000"
    private const val CONNECT_TIMEOUT_MS = 7_000
    private const val READ_TIMEOUT_MS = 7_000
    private const val CACHE_TTL_MS = 5 * 60_000L
    // Put low-latency Flash models first for an interactive phone assistant.
    // Keep the newer reasoning models as fallbacks, with their thinking levels
    // explicitly reduced by GeminiReasoningProvider.
    private val preferredOrder = listOf(
        "gemini-3.5-flash-lite",
        "gemini-3.8-flash",
        "gemini-4-hydrogen",
        "gemini-helium"
    )

    @Volatile private var cachedAtMs: Long = 0L
    @Volatile private var cachedKeyFingerprint: Int = 0
    @Volatile private var cachedModels: List<GeminiModelDescriptor> = emptyList()

    @Synchronized
    fun candidates(
        apiKey: String,
        cancellation: RequestCancellation?,
        forceRefresh: Boolean = false
    ): List<GeminiModelDescriptor> {
        cancellation?.throwIfCancelled()
        val now = System.currentTimeMillis()
        val fingerprint = apiKey.hashCode()
        if (!forceRefresh && cachedModels.isNotEmpty() &&
            cachedKeyFingerprint == fingerprint && now - cachedAtMs < CACHE_TTL_MS) {
            return order(cachedModels)
        }

        val connection = (URL(ENDPOINT).openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            connectTimeout = CONNECT_TIMEOUT_MS
            readTimeout = READ_TIMEOUT_MS
            setRequestProperty("x-goog-api-key", apiKey)
            setRequestProperty("Accept", "application/json")
        }
        cancellation?.attach(connection)
        try {
            cancellation?.throwIfCancelled()
            val code = connection.responseCode
            if (code !in 200..299) {
                val body = runCatching {
                    (connection.errorStream ?: connection.inputStream)
                        .bufferedReader().use { it.readText() }
                }.getOrDefault("")
                val error = GoogleErrorParser.parse(code, body, connection.getHeaderField("Retry-After"))
                if (code == 429) {
                    GeminiRequestCooldown.block(error.retryAfterMs)
                    throw RateLimitException(error.diagnosticMessage, error.retryAfterMs, error.quotaCategory, error.rawResponse)
                }
                throw ProviderException("Could not discover Gemini models. " + error.diagnosticMessage)
            }

            val root = JSONObject(connection.inputStream.bufferedReader().use { it.readText() })
            val models = root.optJSONArray("models")
            val discovered = mutableListOf<GeminiModelDescriptor>()
            if (models != null) {
                for (index in 0 until models.length()) {
                    val item = models.optJSONObject(index) ?: continue
                    val name = item.optString("name").removePrefix("models/").trim()
                    if (!isCandidateName(name)) continue
                    val methods = item.optJSONArray("supportedGenerationMethods") ?: continue
                    var supportsGenerate = false
                    for (methodIndex in 0 until methods.length()) {
                        if (methods.optString(methodIndex) == "generateContent") {
                            supportsGenerate = true
                            break
                        }
                    }
                    if (supportsGenerate) discovered += GeminiModelDescriptor(name, true)
                }
            }
            val distinct = discovered.distinctBy { it.name }
            if (distinct.isEmpty()) {
                throw ProviderException(
                    "Google returned a model list, but no supported Gemini Flash/Hydrogen/Helium model with generateContent was found for this API key."
                )
            }
            cachedModels = distinct
            cachedAtMs = now
            cachedKeyFingerprint = fingerprint
            return order(distinct)
        } catch (error: ProviderException) {
            throw error
        } catch (error: Exception) {
            if (error is InterruptedException) throw error
            throw ProviderException("Gemini model discovery failed: " +
                (error.message?.takeIf { it.isNotBlank() } ?: "network or response error"))
        } finally {
            cancellation?.attach(null)
            connection.disconnect()
        }
    }

    @Synchronized
    fun invalidate() {
        cachedAtMs = 0L
        cachedKeyFingerprint = 0
        cachedModels = emptyList()
    }

    private fun isCandidateName(name: String): Boolean {
        val value = name.lowercase(Locale.ROOT)
        if (!value.startsWith("gemini-")) return false
        if (listOf("embedding", "image", "tts", "live", "robotics", "computer-use").any { marker -> value.contains(marker) }) return false
        return value.contains("flash") || value.contains("hydrogen") || value.contains("helium")
    }

    private fun order(models: List<GeminiModelDescriptor>): List<GeminiModelDescriptor> {
        val rank = preferredOrder.withIndex().associate { it.value to it.index }
        return models.sortedWith(
            compareBy<GeminiModelDescriptor> { rank[it.name] ?: Int.MAX_VALUE }
                .thenBy { it.name }
        )
    }
}
