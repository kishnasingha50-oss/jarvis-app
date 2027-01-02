package com.jarvis.assistant.ai

import android.content.Context
import android.content.Intent
import android.net.Uri
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedOutputStream
import java.io.OutputStreamWriter
import java.net.HttpURLConnection
import java.net.ServerSocket
import java.net.URL

object WebsiteBuilder {
    private const val PROTO = "https"
    private const val HOST = "generativelanguage.googleapis.com"
    private const val LOCAL_PORT = 8765

    @Volatile
    private var latestHtml: String = ""

    @Volatile
    private var serverStarted = false

    private fun buildModelsUrl(cleanKey: String): String =
        "$PROTO://$HOST/v1beta/models?key=$cleanKey"

    private fun buildGenerateUrl(model: String, cleanKey: String): String =
        "$PROTO://$HOST/v1beta/models/$model:generateContent?key=$cleanKey"

    private fun startLocalServerIfNeeded() {
        if (serverStarted) return
        serverStarted = true
        Thread {
            try {
                val server = ServerSocket(LOCAL_PORT)
                while (true) {
                    try {
                        val socket = server.accept()
                        val input = socket.getInputStream().bufferedReader()
                        var line = input.readLine()
                        while (!line.isNullOrEmpty()) {
                            line = input.readLine()
                        }
                        val body = latestHtml.toByteArray(Charsets.UTF_8)
                        val out = BufferedOutputStream(socket.getOutputStream())
                        val header = (
                            "HTTP/1.1 200 OK\r\n" +
                                "Content-Type: text/html; charset=utf-8\r\n" +
                                "Content-Length: ${body.size}\r\n" +
                                "Cache-Control: no-store\r\n" +
                                "Connection: close\r\n\r\n"
                            ).toByteArray(Charsets.UTF_8)
                        out.write(header)
                        out.write(body)
                        out.flush()
                        socket.close()
                    } catch (_: Exception) {
                    }
                }
            } catch (_: Exception) {
                serverStarted = false
            }
        }.apply {
            isDaemon = true
            start()
        }
    }

    private fun discoverBestModels(cleanKey: String): List<String> {
        val preferred = mutableListOf<String>()
        try {
            val conn = (URL(buildModelsUrl(cleanKey)).openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = 8000
                readTimeout = 10000
            }
            if (conn.responseCode in 200..299) {
                val arr = JSONObject(conn.inputStream.bufferedReader().use { it.readText() })
                    .optJSONArray("models") ?: JSONArray()
                for (i in 0 until arr.length()) {
                    val m = arr.getJSONObject(i)
                    val name = m.optString("name", "").removePrefix("models/")
                    val methods = m.optJSONArray("supportedGenerationMethods")?.toString().orEmpty()
                    if (!methods.contains("generateContent")) continue
                    val low = name.lowercase()
                    if (!low.contains("gemini")) continue
                    if (low.contains("embedding") || low.contains("tts") || low.contains("image") ||
                        low.contains("imagen") || low.contains("live") || low.contains("veo") ||
                        low.contains("aqa") || low.contains("audio") || low.contains("robotics")
                    ) continue
                    if (low.contains("flash")) preferred.add(name)
                }
            }
            conn.disconnect()
        } catch (_: Exception) {
        }
        return (preferred.sortedDescending() + listOf("gemini-2.5-flash", "gemini-2.5-flash-lite")).distinct()
    }

    private fun cleanHtml(raw: String): String {
        var s = raw.trim()
        s = s.removePrefix("```html").removePrefix("```HTML").removePrefix("```").trim()
        if (s.endsWith("```")) s = s.removeSuffix("```").trim()
        val idx = s.indexOf("<!DOCTYPE", ignoreCase = true)
        if (idx > 0) s = s.substring(idx)
        return s
    }

    suspend fun generateWebsite(
        apiKey: String,
        topicPrompt: String
    ): Result<String> = withContext(Dispatchers.IO) {
        val cleanKey = apiKey.trim().replace("\n", "").replace(" ", "")
        if (cleanKey.isBlank()) {
            return@withContext Result.failure(IllegalStateException("Gemini API Key khaali hai."))
        }

        val instruction = """
            You are an expert web developer. Create a COMPLETE, stunning, modern, mobile-friendly single-file website for the user request below.
            RULES:
            - Output ONLY pure valid HTML starting with <!DOCTYPE html> and ending with </html>.
            - Put all CSS inside <style> and all JavaScript inside <script>.
            - NO external paid APIs, NO broken external image URLs (use CSS gradients, SVG icons, emojis, Canvas animations instead).
            - Make it look AWESOME, colorful, interactive, and polished on a mobile phone screen.
            - If the user asks for a Diwali website, include animated fireworks/sparkle canvas, glowing diyas, wishes, and interactive greeting card.
            - If the user asks for a Key Generator website, include real working JavaScript random key/password generator with length selector, copy button, history list, and custom prefix/name.
            - Use Hindi/Hinglish or English labels matching the user's request naturally.
            - Add a small clean footer: "Made with Krishna Jarvis AI".
            - Do NOT include markdown backticks or any explanation text.

            User website request: $topicPrompt
        """.trimIndent()

        val body = JSONObject().apply {
            put("contents", JSONArray().put(JSONObject().put("parts", JSONArray().put(
                JSONObject().put("text", instruction)
            ))))
        }

        var lastErr = "Network error"
        for (model in discoverBestModels(cleanKey).take(5)) {
            try {
                val conn = (URL(buildGenerateUrl(model, cleanKey))
                    .openConnection() as HttpURLConnection).apply {
                    requestMethod = "POST"
                    setRequestProperty("Content-Type", "application/json")
                    connectTimeout = 12000
                    readTimeout = 45000
                    doOutput = true
                }
                OutputStreamWriter(conn.outputStream).use { it.write(body.toString()) }
                val code = conn.responseCode
                val text = (if (code in 200..299) conn.inputStream else conn.errorStream)
                    ?.bufferedReader()?.use { it.readText() }.orEmpty()
                conn.disconnect()

                if (code == 404 || code == 503 || code == 429) {
                    lastErr = "$model ($code)"
                    continue
                }
                if (code !in 200..299) {
                    lastErr = "API error ($code)"
                    continue
                }

                val raw = JSONObject(text)
                    .getJSONArray("candidates")
                    .getJSONObject(0)
                    .getJSONObject("content")
                    .getJSONArray("parts")
                    .getJSONObject(0)
                    .getString("text")

                val html = cleanHtml(raw)
                if (html.contains("<html", ignoreCase = true) || html.contains("<body", ignoreCase = true)) {
                    latestHtml = html
                    return@withContext Result.success(html)
                }
                lastErr = "Adhura HTML mila"
            } catch (e: Exception) {
                lastErr = e.message ?: "Error"
            }
        }
        Result.failure(IllegalStateException(lastErr))
    }

    fun openInChrome(context: Context): String {
        startLocalServerIfNeeded()
        val localUrl = "http" + "://127.0.0.1:$LOCAL_PORT/"
        return try {
            val chromeIntent = Intent(Intent.ACTION_VIEW, Uri.parse(localUrl)).apply {
                setPackage("com.android.chrome")
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(chromeIntent)
            localUrl
        } catch (_: Exception) {
            try {
                context.startActivity(
                    Intent(Intent.ACTION_VIEW, Uri.parse(localUrl)).apply {
                        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    }
                )
                localUrl
            } catch (_: Exception) {
                ""
            }
        }
    }
}
