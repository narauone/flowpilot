package com.flowpilot.app.ai

import java.io.IOException
import java.net.HttpURLConnection
import java.net.URI
import java.net.URL
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.*
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.*

@Serializable
internal enum class Vendor(val title: String, val base: String) {
    GEMINI("Google Gemini", "https://generativelanguage.googleapis.com/v1beta/openai"),
    GROQ("Groq", "https://api.groq.com/openai/v1"),
    OPENROUTER("OpenRouter", "https://openrouter.ai/api/v1"),
    OPENAI("OpenAI", "https://api.openai.com/v1"),
    CLAUDE("Anthropic Claude", "https://api.anthropic.com/v1"),
    DEEPSEEK("DeepSeek", "https://api.deepseek.com"),
    MISTRAL("Mistral AI", "https://api.mistral.ai/v1"),
    CEREBRAS("Cerebras", "https://api.cerebras.ai/v1"),
    CUSTOM("OpenAI compatible", ""),
    OLLAMA("Ollama", "http://127.0.0.1:11434/v1");

    fun endpoint(input: String): String {
        val raw = if (this == CUSTOM || this == OLLAMA) input.trim().trimEnd('/') else base
        val uri = URI(raw)
        require(raw.length in 9..512 && !uri.host.isNullOrBlank() && uri.rawUserInfo == null &&
            uri.rawQuery == null && uri.rawFragment == null && uri.port in -1..65535 && uri.port != 0 &&
            uri.normalize() == uri && uri.rawPath.split('/').none { it == "." || it == ".." } &&
            '%' !in raw && '\\' !in raw)
        require(uri.scheme == "https" || (this == OLLAMA && uri.scheme == "http" &&
            uri.host in setOf("127.0.0.1", "localhost")))
        return raw
    }
}

@Serializable
internal class Profile(val vendor: Vendor, val endpoint: String, val key: String, val model: String) {
    val base get() = vendor.endpoint(endpoint)
    fun select(name: String) = Profile(vendor, endpoint, key, name)
    fun check() {
        require(key.length <= 2048 && key.all { it.code in 33..126 })
        require(key.isNotBlank() || vendor in setOf(Vendor.OLLAMA, Vendor.CUSTOM))
        require(key.isEmpty() || base.startsWith("https://"))
        require(base.isNotBlank())
    }
}

internal class ProviderFailure(val code: Int) : IOException()
internal class InvalidReply : Exception()
internal class SecretInput : Exception()

internal object Wire {
    fun JsonObject.str(name: String) = (get(name) as? JsonPrimitive)?.contentOrNull.orEmpty()
    fun ids(json: JsonObject): List<String> = (json["data"] as? JsonArray).orEmpty()
        .mapNotNull { (it as? JsonObject)?.str("id") }
        .filter { it.length in 1..192 && it.all { c -> c.code in 33..126 } }
        .distinct().sorted().take(3000)

    fun body(p: Profile, system: String, input: String) = buildJsonObject {
        put("model", p.model)
        put("stream", true)
        val claude = p.vendor == Vendor.CLAUDE
        if (claude) {
            put("system", system)
            put("max_tokens", 4096)
        }
        putJsonArray("messages") {
            if (!claude) addJsonObject { put("role", "system"); put("content", system) }
            addJsonObject { put("role", "user"); put("content", input) }
        }
    }

    fun delta(packet: JsonObject): String {
        if ("error" in packet || packet.str("type") == "error") throw ProviderFailure(502)
        if (packet.str("type") == "content_block_delta") return (packet["delta"] as? JsonObject)?.str("text").orEmpty()
        val choice = (packet["choices"] as? JsonArray)?.firstOrNull() as? JsonObject
        return ((choice?.get("delta") ?: choice?.get("message")) as? JsonObject)?.str("content").orEmpty()
    }

    fun stream(input: java.io.Reader, emit: (String) -> Unit): String {
        val out = StringBuilder()
        val line = StringBuilder()
        var bytes = 0
        var finished = false
        fun accept() {
            val raw = line.toString().trim()
            line.clear()
            if (!raw.startsWith("data:") && !raw.startsWith("{")) return
            val data = raw.removePrefix("data:").trim()
            if (data == "[DONE]") { finished = true; return }
            if (data.isEmpty()) return
            val packet = Json.parseToJsonElement(data).jsonObject
            if (packet.str("type") == "message_stop") finished = true
            val part = delta(packet)
            if (part.isNotEmpty()) {
                if (out.length + part.length > 32768) throw InvalidReply()
                out.append(part)
                emit(part)
            }
        }
        val reader = input.buffered()
        while (!finished) {
            val ch = reader.read()
            if (ch == -1) { if (line.isNotEmpty()) accept(); break }
            if (++bytes > 2_000_000 || line.length > 131072) throw InvalidReply()
            if (ch == 10) accept() else line.append(ch.toChar())
        }
        if (out.isBlank()) throw InvalidReply()
        return out.toString()
    }
}

/** One transport per foreground request. No automatic redirects, tool calls or response logging. */
internal class AiTransport(
    private val open: (URL) -> HttpURLConnection = { it.openConnection() as HttpURLConnection },
) {
    private val current = AtomicReference<HttpURLConnection?>()
    fun cancel() { current.getAndSet(null)?.disconnect() }

    private suspend fun <T> call(p: Profile, route: String, body: JsonObject? = null, read: (java.io.Reader) -> T): T =
        withContext(Dispatchers.IO) {
            p.check()
            ensureActive()
            val c = open(URL(p.base + route))
            current.set(c)
            try {
                c.instanceFollowRedirects = false
                c.useCaches = false
                c.connectTimeout = 10000
                c.readTimeout = 45000
                c.setRequestProperty("Accept", if (body == null) "application/json" else "text/event-stream")
                if (p.vendor == Vendor.CLAUDE) {
                    c.setRequestProperty("x-api-key", p.key)
                    c.setRequestProperty("anthropic-version", "2023-06-01")
                } else if (p.key.isNotEmpty()) c.setRequestProperty("Authorization", "Bearer " + p.key)
                if (body != null) {
                    c.requestMethod = "POST"
                    c.doOutput = true
                    c.setRequestProperty("Content-Type", "application/json")
                    val bytes = body.toString().toByteArray()
                    c.setFixedLengthStreamingMode(bytes.size)
                    c.outputStream.use { it.write(bytes) }
                }
                ensureActive()
                if (c.responseCode !in 200..299) throw ProviderFailure(c.responseCode)
                c.inputStream.reader(Charsets.UTF_8).use(read)
            } finally {
                current.compareAndSet(c, null)
                c.disconnect()
            }
        }

    private suspend fun get(p: Profile, path: String) = call(p, path) { reader ->
        val data = StringBuilder()
        val buffer = CharArray(8192)
        while (true) {
            val n = reader.read(buffer)
            if (n < 0) break
            require(data.length + n <= 8_388_608)
            data.append(buffer, 0, n)
        }
        Json.parseToJsonElement(data.toString()).jsonObject
    }

    suspend fun models(p: Profile): List<String> {
        if (p.vendor == Vendor.OPENROUTER) get(p, "/key")
        val names = Wire.ids(get(p, if (p.vendor == Vendor.CLAUDE) "/models?limit=1000" else "/models"))
        if (names.isEmpty()) throw ProviderFailure(404)
        if (p.key.isNotEmpty() && names.any { it.contains(p.key) }) throw SecretInput()
        return names
    }

    suspend fun answer(p: Profile, system: String, input: String, emit: (String) -> Unit) =
        call(p, if (p.vendor == Vendor.CLAUDE) "/messages" else "/chat/completions", Wire.body(p, system, input)) {
            Wire.stream(it, emit)
        }
}
