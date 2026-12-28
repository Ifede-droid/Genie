package com.ifede.genie.ai

import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

data class GeminiConnectionResult(
    val success: Boolean,
    val model: String,
    val httpCode: Int?,
    val message: String
)

/** A text-only API probe. It deliberately bypasses microphone, screen capture and accessibility. */
object GeminiConnectionTest {
    fun run(apiKey: String): GeminiConnectionResult {
        if (apiKey.isBlank()) return GeminiConnectionResult(false, GeminiReasoningProvider.MODEL, null,
            "No API key is saved.")
        val model = GeminiReasoningProvider.MODEL
        val connection = (URL("https://generativelanguage.googleapis.com/v1beta/models/$model:generateContent")
            .openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            connectTimeout = 10000
            readTimeout = 20000
            doOutput = true
            setRequestProperty("Content-Type", "application/json; charset=utf-8")
            setRequestProperty("x-goog-api-key", apiKey)
        }
        return try {
            val body = JSONObject()
                .put("contents", org.json.JSONArray().put(JSONObject()
                    .put("role", "user")
                    .put("parts", org.json.JSONArray().put(JSONObject()
                        .put("text", "Reply with exactly this text and nothing else: GENIE_LINK_OK")))))
                .put("generationConfig", JSONObject().put("maxOutputTokens", 40))
            connection.outputStream.use { it.write(body.toString().toByteArray(Charsets.UTF_8)) }
            val code = connection.responseCode
            if (code !in 200..299) {
                val detail = runCatching {
                    (connection.errorStream ?: connection.inputStream).bufferedReader().use { it.readText() }
                }.getOrDefault("")
                val googleMessage = runCatching {
                    JSONObject(detail).optJSONObject("error")?.optString("message").orEmpty()
                }.getOrDefault("").take(240)
                val reason = when (code) {
                    400 -> "Google rejected the request (HTTP 400). $googleMessage"
                    401, 403 -> "Google rejected the API key or its permissions (HTTP $code). $googleMessage"
                    404 -> "The configured Gemini model was not found or is unavailable (HTTP 404). $googleMessage"
                    429 -> "Google rate-limited this API key or project (HTTP 429). $googleMessage"
                    in 500..599 -> "Google's Gemini service returned HTTP $code. Try again later."
                    else -> "Gemini API returned HTTP $code. $googleMessage"
                }
                return GeminiConnectionResult(false, model, code, reason)
            }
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
                    "Google responded successfully (HTTP $code), but Genie could not find readable answer text.")
            } else {
                GeminiConnectionResult(true, model, code,
                    "API CONNECTION: PASS\nHTTP: $code\nMODEL: $model\nGEMINI REPLY: $answer")
            }
        } catch (error: Exception) {
            GeminiConnectionResult(false, model, null,
                "Connection test failed: ${error.message?.take(220) ?: error.javaClass.simpleName}")
        } finally {
            connection.disconnect()
        }
    }
}
