package com.ifede.genie.ai

import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.SocketTimeoutException
import java.net.URL

data class GeminiConnectionResult(
    val success: Boolean,
    val model: String,
    val httpCode: Int?,
    val message: String
)

/**
 * Text-only diagnostic. It bypasses microphone, screen capture and accessibility.
 * It discovers usable models where possible, then probes a small set of candidates.
 */
object GeminiConnectionTest {
    private const val API_BASE = "https://generativelanguage.googleapis.com/v1beta/models"
    private const val DISCOVERY_CONNECT_TIMEOUT_MS = 6_000
    private const val DISCOVERY_READ_TIMEOUT_MS = 8_000
    private const val PROBE_CONNECT_TIMEOUT_MS = 6_000
    private const val PROBE_READ_TIMEOUT_MS = 9_000
    private const val MAX_MODELS_TO_TEST = 4

    private val fallbackModels = listOf(
        GeminiReasoningProvider.MODEL,
        "gemini-2.5-flash",
        "gemini-2.5-flash-lite",
        "gemini-2.5-pro",
        "gemini-2.0-flash"
    )

    fun run(apiKey: String): GeminiConnectionResult {
        if (apiKey.isBlank()) {
            return GeminiConnectionResult(false, GeminiReasoningProvider.MODEL, null, "No API key is saved.")
        }

        val discovered = discoverModels(apiKey)
        val candidates = (discovered ?: fallbackModels).distinct().take(MAX_MODELS_TO_TEST)
        val failures = mutableListOf<String>()

        for (model in candidates) {
            val result = probeModel(apiKey, model)
            if (result.success) return result
            failures += "$model: ${result.message}"
            // A bad model or model-specific request error should not prevent trying another candidate.
            if (result.httpCode == 401 || result.httpCode == 403 || result.httpCode == 429) {
                return result.copy(message = result.message + "\nStopped trying other models because the key, permission or quota response applies to the project.")
            }
        }

        val discoveryNote = if (discovered == null) {
            "Model discovery did not complete; tested the built-in fallback list instead.\n"
        } else {
            "Models discovered: ${discovered.size}.\n"
        }
        return GeminiConnectionResult(
            false,
            candidates.firstOrNull() ?: GeminiReasoningProvider.MODEL,
            failures.lastOrNull()?.let { null },
            "API CONNECTION: FAIL\n$discoveryNote" + failures.joinToString("\n")
        )
    }

    private fun discoverModels(apiKey: String): List<String>? {
        val connection = (URL("$API_BASE?pageSize=1000").openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            connectTimeout = DISCOVERY_CONNECT_TIMEOUT_MS
            readTimeout = DISCOVERY_READ_TIMEOUT_MS
            setRequestProperty("x-goog-api-key", apiKey)
        }
        return try {
            val code = connection.responseCode
            if (code !in 200..299) return null
            val models = JSONObject(connection.inputStream.bufferedReader().use { it.readText() })
                .optJSONArray("models") ?: JSONArray()
            val names = mutableListOf<String>()
            for (i in 0 until models.length()) {
                val item = models.optJSONObject(i) ?: continue
                val methods = item.optJSONArray("supportedGenerationMethods") ?: continue
                val supported = (0 until methods.length()).any {
                    methods.optString(it).equals("generateContent", ignoreCase = true)
                }
                val name = item.optString("name").removePrefix("models/")
                if (supported && name.startsWith("gemini-", ignoreCase = true) && name.isNotBlank()) {
                    names += name
                }
            }
            val ordered = (listOf(GeminiReasoningProvider.MODEL) + names.distinct().sortedWith(
                compareBy<String> {
                    when {
                        it.contains("flash", true) -> 0
                        it.contains("pro", true) -> 1
                        else -> 2
                    }
                }.thenByDescending { it }
            )).distinct()
            ordered.take(MAX_MODELS_TO_TEST)
        } catch (_: Exception) {
            null
        } finally {
            connection.disconnect()
        }
    }

    private fun probeModel(apiKey: String, model: String): GeminiConnectionResult {
        val connection = (URL("$API_BASE/$model:generateContent").openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            connectTimeout = PROBE_CONNECT_TIMEOUT_MS
            readTimeout = PROBE_READ_TIMEOUT_MS
            doOutput = true
            setRequestProperty("Content-Type", "application/json; charset=utf-8")
            setRequestProperty("x-goog-api-key", apiKey)
        }
        var stage = "connecting to Google"
        return try {
            val body = JSONObject()
                .put("contents", JSONArray().put(JSONObject()
                    .put("role", "user")
                    .put("parts", JSONArray().put(JSONObject()
                        .put("text", "Reply with exactly this text and nothing else: GENIE_LINK_OK")))))
                .put("generationConfig", JSONObject().put("maxOutputTokens", 40))
            stage = "sending the test request"
            connection.outputStream.use { it.write(body.toString().toByteArray(Charsets.UTF_8)) }
            stage = "waiting for Google's response"
            val code = connection.responseCode
            if (code !in 200..299) {
                val detail = runCatching {
                    (connection.errorStream ?: connection.inputStream).bufferedReader().use { it.readText() }
                }.getOrDefault("")
                val googleMessage = runCatching {
                    JSONObject(detail).optJSONObject("error")?.optString("message").orEmpty()
                }.getOrDefault("").take(220)
                val reason = when (code) {
                    400 -> "Google rejected the request (HTTP 400). $googleMessage"
                    401, 403 -> "Google rejected the API key or its permissions (HTTP $code). $googleMessage"
                    404 -> "This model is unavailable (HTTP 404). $googleMessage"
                    429 -> "Google rate-limited this API key or project (HTTP 429). $googleMessage"
                    in 500..599 -> "Google's Gemini service returned HTTP $code."
                    else -> "Gemini API returned HTTP $code. $googleMessage"
                }
                return GeminiConnectionResult(false, model, code, reason)
            }
            stage = "reading Google's response"
            val response = connection.inputStream.bufferedReader().use { it.readText() }
            val root = JSONObject(response)
            val parts = root.optJSONArray("candidates")?.optJSONObject(0)
                ?.optJSONObject("content")?.optJSONArray("parts")
            val answer = buildString {
                if (parts != null) for (i in 0 until parts.length()) {
                    append(parts.optJSONObject(i)?.optString("text").orEmpty())
                }
            }.trim()
            if (answer.isBlank()) {
                GeminiConnectionResult(false, model, code,
                    "Google responded successfully (HTTP $code), but Genie could not read the answer text.")
            } else {
                GeminiConnectionResult(true, model, code,
                    "API CONNECTION: PASS\nHTTP: $code\nMODEL: $model\nGEMINI REPLY: $answer")
            }
        } catch (_: SocketTimeoutException) {
            GeminiConnectionResult(false, model, null, "Timed out while $stage.")
        } catch (error: Exception) {
            GeminiConnectionResult(false, model, null,
                "Failed while $stage: ${error.message?.take(180) ?: error.javaClass.simpleName}")
        } finally {
            connection.disconnect()
        }
    }
}
