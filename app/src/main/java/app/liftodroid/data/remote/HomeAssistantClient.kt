package app.liftodroid.data.remote

import io.ktor.client.HttpClient
import io.ktor.client.engine.HttpClientEngine
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.request.bearerAuth
import io.ktor.client.request.get
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.contentType
import io.ktor.http.isSuccess
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put

/**
 * The little of Home Assistant's REST API the barbell camera needs: read an entity's state, and publish an MQTT
 * message (through HA's own `mqtt.publish` action, so the phone needs no broker credentials). [baseUrl] and
 * [token] are read on every call, so changing them in Settings takes effect at once.
 */
class HomeAssistantClient(
    engine: HttpClientEngine,
    private val baseUrl: suspend () -> String?,
    private val token: suspend () -> String?,
) {
    class NotConfigured : Exception("Home Assistant isn't set up")
    class Failed(val status: Int, message: String) : Exception(message)

    private val http = HttpClient(engine) {
        expectSuccess = false
        install(HttpTimeout) {
            requestTimeoutMillis = 6_000
            connectTimeoutMillis = 4_000
        }
    }
    private val json = Json { ignoreUnknownKeys = true }

    private suspend fun target(): Pair<String, String> {
        val url = baseUrl()?.trimEnd('/')?.takeIf { it.isNotBlank() } ?: throw NotConfigured()
        val t = token()?.takeIf { it.isNotBlank() } ?: throw NotConfigured()
        return url to t
    }

    /** `GET /api/`: true when the URL and token work. */
    suspend fun ping(): Boolean {
        val (url, t) = target()
        val r = http.get("$url/api/") { bearerAuth(t) }
        runCatching { r.bodyAsText() }
        return r.status.isSuccess()
    }

    /** An entity's state object, or null if it doesn't exist. */
    suspend fun state(entityId: String): JsonObject? {
        val (url, t) = target()
        val r = http.get("$url/api/states/$entityId") { bearerAuth(t) }
        val text = r.bodyAsText()
        if (r.status.value == 404) return null
        if (!r.status.isSuccess()) throw Failed(r.status.value, "Home Assistant said ${r.status.value}")
        return json.parseToJsonElement(text).jsonObject
    }

    suspend fun publish(topic: String, payload: String, retain: Boolean = false) {
        val (url, t) = target()
        val body = buildJsonObject {
            put("topic", topic)
            put("payload", payload)
            put("retain", retain)
        }
        val r = http.post("$url/api/services/mqtt/publish") {
            bearerAuth(t)
            contentType(ContentType.Application.Json)
            setBody(body.toString())
        }
        runCatching { r.bodyAsText() }
        if (!r.status.isSuccess()) throw Failed(r.status.value, "Home Assistant said ${r.status.value}")
    }

    /** An absolute URL for a path Home Assistant hands out (e.g. an image entity's `entity_picture`). */
    suspend fun absolute(path: String): String? = baseUrl()?.trimEnd('/')?.let { "$it$path" }
}
