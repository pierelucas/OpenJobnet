package de.pierelucas.openjobnet.letter

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.IOException
import java.util.concurrent.TimeUnit

/** How a provider expects chat requests. */
enum class LlmApiStyle { OpenAi, Anthropic, Gemini }

/**
 * A provider preset that fills base URL, headers and a starter list of models.
 * Everything is OpenAI-compatible unless a native style is given.
 */
data class LlmProvider(
    val id: String,
    val label: String,
    val baseUrl: String,
    val style: LlmApiStyle = LlmApiStyle.OpenAi,
    val requiresKey: Boolean = true,
    val hint: String = "",
    val suggestedModels: List<String> = emptyList(),
) {
    val modelsUrl: String
        get() = when {
            baseUrl.endsWith("/chat/completions") -> baseUrl.removeSuffix("/chat/completions") + "/models"
            style == LlmApiStyle.Gemini -> baseUrl.trimEnd('/') + "/v1beta/models"
            else -> baseUrl.trimEnd('/') + "/models"
        }
}

object LlmProviders {
    val all: List<LlmProvider> = listOf(
        LlmProvider(
            id = "openai",
            label = "OpenAI",
            baseUrl = "https://api.openai.com/v1",
            suggestedModels = listOf("gpt-4.1-mini", "gpt-4.1", "gpt-4o-mini", "gpt-4o", "o4-mini"),
        ),
        LlmProvider(
            id = "anthropic",
            label = "Anthropic (Claude)",
            baseUrl = "https://api.anthropic.com/v1",
            style = LlmApiStyle.Anthropic,
            suggestedModels = listOf(
                "claude-sonnet-4-5", "claude-opus-4-1", "claude-haiku-4-5", "claude-3-7-sonnet-latest",
            ),
        ),
        LlmProvider(
            id = "gemini",
            label = "Google Gemini",
            baseUrl = "https://generativelanguage.googleapis.com",
            style = LlmApiStyle.Gemini,
            suggestedModels = listOf(
                "gemini-2.5-flash", "gemini-2.5-pro", "gemini-2.5-flash-lite", "gemini-2.0-flash",
            ),
        ),
        LlmProvider(
            id = "mistral",
            label = "Mistral",
            baseUrl = "https://api.mistral.ai/v1",
            suggestedModels = listOf("mistral-small-latest", "mistral-medium-latest", "mistral-large-latest"),
        ),
        LlmProvider(
            id = "groq",
            label = "Groq",
            baseUrl = "https://api.groq.com/openai/v1",
            suggestedModels = listOf("llama-3.3-70b-versatile", "llama-3.1-8b-instant", "qwen/qwen3-32b"),
        ),
        LlmProvider(
            id = "deepseek",
            label = "DeepSeek",
            baseUrl = "https://api.deepseek.com/v1",
            suggestedModels = listOf("deepseek-chat", "deepseek-reasoner"),
        ),
        LlmProvider(
            id = "openrouter",
            label = "OpenRouter",
            baseUrl = "https://openrouter.ai/api/v1",
            hint = "Zugriff auf viele Modelle mit einem Schlüssel.",
            suggestedModels = listOf(
                "openai/gpt-4.1-mini", "anthropic/claude-sonnet-4.5", "google/gemini-2.5-flash",
                "meta-llama/llama-3.3-70b-instruct",
            ),
        ),
        LlmProvider(
            id = "together",
            label = "Together AI",
            baseUrl = "https://api.together.xyz/v1",
            suggestedModels = listOf(
                "meta-llama/Llama-3.3-70B-Instruct-Turbo", "Qwen/Qwen2.5-72B-Instruct-Turbo",
            ),
        ),
        LlmProvider(
            id = "fireworks",
            label = "Fireworks",
            baseUrl = "https://api.fireworks.ai/inference/v1",
            suggestedModels = listOf(
                "accounts/fireworks/models/llama-v3p3-70b-instruct",
                "accounts/fireworks/models/qwen3-235b-a22b",
            ),
        ),
        LlmProvider(
            id = "xai",
            label = "xAI (Grok)",
            baseUrl = "https://api.x.ai/v1",
            suggestedModels = listOf("grok-4", "grok-3", "grok-3-mini"),
        ),
        LlmProvider(
            id = "perplexity",
            label = "Perplexity",
            baseUrl = "https://api.perplexity.ai",
            suggestedModels = listOf("sonar", "sonar-pro"),
        ),
        LlmProvider(
            id = "cerebras",
            label = "Cerebras",
            baseUrl = "https://api.cerebras.ai/v1",
            suggestedModels = listOf("llama-3.3-70b", "qwen-3-32b"),
        ),
        // Ollama and LM Studio are gone: they only speak http in the LAN, and the app is https-only.
        LlmProvider(
            id = "custom",
            label = "Eigener Endpunkt",
            baseUrl = "",
            requiresKey = false,
            hint = "OpenAI-kompatibler Server mit https://, z. B. vLLM oder ein Proxy mit Zertifikat. http:// ist nicht erlaubt.",
        ),
    )

    /** Null when [url] may be used. The app talks https only. */
    fun validateBaseUrl(url: String): String? {
        val value = url.trim()
        if (value.isEmpty()) return null
        if (value.startsWith("http://", ignoreCase = true)) {
            return "Nur https:// ist erlaubt, die Adresse beginnt mit http://"
        }
        if (!value.startsWith("https://", ignoreCase = true)) {
            return "Die Adresse muss mit https:// beginnen"
        }
        val host = runCatching { java.net.URI(value).host }.getOrNull()
        if (host.isNullOrBlank()) return "Die Adresse ist ungültig"
        return null
    }

    fun byId(id: String?): LlmProvider? = all.firstOrNull { it.id == id }

    fun byBaseUrl(url: String): LlmProvider? = all.firstOrNull {
        it.baseUrl.isNotBlank() && url.trimEnd('/').startsWith(it.baseUrl.trimEnd('/'))
    }

    fun styleFor(baseUrl: String): LlmApiStyle = when {
        baseUrl.contains("anthropic.com", ignoreCase = true) -> LlmApiStyle.Anthropic
        baseUrl.contains("generativelanguage.googleapis.com", ignoreCase = true) &&
            !baseUrl.contains("/openai", ignoreCase = true) -> LlmApiStyle.Gemini
        else -> LlmApiStyle.OpenAi
    }
}

/** Model list plus how it was obtained (live from the provider or curated fallback). */
data class LlmModels(
    val models: List<String>,
    val live: Boolean,
)

/** Loads the model list of an OpenAI-compatible or native provider endpoint. */
class LlmCatalog(
    private val http: OkHttpClient = defaultClient,
) {
    private val json = Json { ignoreUnknownKeys = true; isLenient = true }

    suspend fun models(baseUrl: String, apiKey: String): LlmModels = withContext(Dispatchers.IO) {
        val provider = LlmProviders.byBaseUrl(baseUrl)
        runCatching {
            LlmModels(
                models = fetch(baseUrl.trimEnd('/'), apiKey, provider?.style ?: LlmProviders.styleFor(baseUrl))
                    .distinct()
                    .sorted(),
                live = true,
            )
        }.getOrElse { error ->
            val curated = provider?.suggestedModels.orEmpty().distinct().sorted()
            if (curated.isEmpty()) throw error
            LlmModels(models = curated, live = false)
        }
    }

    private fun fetch(baseUrl: String, apiKey: String, style: LlmApiStyle): List<String> {
        val url = when (style) {
            LlmApiStyle.Gemini -> baseUrl.trimEnd('/') + "/v1beta/models"
            else -> when {
                baseUrl.endsWith("/chat/completions") -> baseUrl.removeSuffix("/chat/completions") + "/models"
                else -> baseUrl + "/models"
            }
        }
        val builder = Request.Builder().url(url).get()
        when (style) {
            LlmApiStyle.Anthropic -> {
                if (apiKey.isNotBlank()) builder.header("x-api-key", apiKey)
                builder.header("anthropic-version", "2023-06-01")
            }
            LlmApiStyle.Gemini -> if (apiKey.isNotBlank()) builder.header("x-goog-api-key", apiKey)
            LlmApiStyle.OpenAi -> if (apiKey.isNotBlank()) {
                builder.header("Authorization", "Bearer $apiKey")
            }
        }
        http.newCall(builder.build()).execute().use { response ->
            val body = response.body.string()
            if (response.code !in 200..299) {
                throw IOException("HTTP ${response.code}: ${body.take(160)}")
            }
            return parse(body)
        }
    }

    internal fun parse(body: String): List<String> {
        val root = json.parseToJsonElement(body).jsonObject
        val names = mutableListOf<String>()
        (root["data"] as? JsonArray)?.forEach { entry ->
            val obj = entry as? JsonObject ?: return@forEach
            val id = (obj["id"] as? JsonPrimitive)?.content
            if (!id.isNullOrBlank()) names += id
        }
        (root["models"] as? JsonArray)?.forEach { entry ->
            val obj = entry as? JsonObject ?: return@forEach
            val name = (obj["name"] as? JsonPrimitive)?.content?.substringAfter("models/")
            if (!name.isNullOrBlank()) {
                val methods = (obj["supportedGenerationMethods"] as? JsonArray)
                    ?.mapNotNull { (it as? JsonPrimitive)?.content }
                if (methods == null || methods.contains("generateContent")) names += name
            }
        }
        // Gemini names carry a "models/" prefix and were handled above, including the
        // generateContent filter. Adding them again here produced "models/…" duplicates
        // that later built ".../models/models/…" URLs.
        return names.distinct()
    }

    companion object {
        private val defaultClient = OkHttpClient.Builder()
            .followRedirects(false)
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(30, TimeUnit.SECONDS)
            .build()
    }
}
