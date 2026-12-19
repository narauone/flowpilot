package com.flowpilot.app.places

import android.content.Context
import java.io.IOException
import java.net.URL
import java.util.Locale
import java.util.UUID
import javax.net.ssl.HttpsURLConnection
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.*

internal class PlacesFailure(val status: Int) : IOException()

internal class PlacesClient(context: Context, private val key: String) {
    private val app = context.applicationContext
    private val signature by lazy { PlacesAccess.fingerprint(app) }
    private val language = Locale.getDefault().language.ifBlank { "en" }

    private suspend fun call(url: String, mask: String? = null, body: JsonObject? = null): JsonObject =
        withContext(Dispatchers.IO) {
            // Only constant Google API endpoints receive credentials. Never follow redirects with a key.
            val connection = URL(url).openConnection() as HttpsURLConnection
            try {
                connection.instanceFollowRedirects = false
                connection.useCaches = false
                connection.connectTimeout = 3500
                connection.readTimeout = 5000
                connection.setRequestProperty("X-Goog-Api-Key", key)
                connection.setRequestProperty("X-Android-Package", app.packageName)
                connection.setRequestProperty("X-Android-Cert", signature)
                if (mask != null) connection.setRequestProperty("X-Goog-FieldMask", mask)
                if (body != null) {
                    connection.requestMethod = "POST"
                    connection.doOutput = true
                    connection.setRequestProperty("Content-Type", "application/json; charset=utf-8")
                    connection.outputStream.use { it.write(body.toString().toByteArray()) }
                }
                val status = connection.responseCode
                if (status != 200) throw PlacesFailure(status)
                val json = connection.inputStream.bufferedReader().use { reader ->
                    val text = StringBuilder()
                    val block = CharArray(4096)
                    while (true) {
                        ensureActive()
                        val n = reader.read(block)
                        if (n < 0) break
                        if (text.length + n > 256 * 1024) throw IOException()
                        text.append(block, 0, n)
                    }
                    text.toString()
                }
                Json.parseToJsonElement(json).jsonObject
            } finally {
                connection.disconnect()
            }
        }

    suspend fun suggest(input: String, near: Place?, token: UUID): List<Prediction> {
        val body = buildJsonObject {
            put("input", input)
            put("languageCode", language)
            put("sessionToken", token.toString())
            if (near != null) putJsonObject("locationBias") {
                putJsonObject("circle") {
                    put("radius", 30000.0)
                    putJsonObject("center") {
                        put("latitude", near.lat)
                        put("longitude", near.lon)
                    }
                }
            }
        }
        return GoogleWire.predictions(call("https://places.googleapis.com/v1/places:autocomplete",
            "suggestions.placePrediction.placeId,suggestions.placePrediction.structuredFormat,suggestions.placePrediction.text", body))
    }

    suspend fun details(id: String, token: UUID? = null): Place {
        require(MapsLinks.placeId.matches(id))
        val session = token?.let { "&sessionToken=$it" }.orEmpty()
        return GoogleWire.details(call("https://places.googleapis.com/v1/places/$id?languageCode=$language$session",
            "displayName,formattedAddress,location")) ?: throw IOException()
    }

    suspend fun resolve(url: String): String? {
        require(MapsLinks.uri(url) != null)
        return GoogleWire.resolvedId(call("https://mapstools.googleapis.com/v1:resolveMapsUrls",
            body = buildJsonObject { putJsonArray("urls") { add(url) } }))
    }

    suspend fun match(query: String, feature: String?): Place? {
        val body = buildJsonObject {
            put("textQuery", query)
            put("languageCode", language)
            put("pageSize", 5)
        }
        return GoogleWire.singleMatch(call("https://places.googleapis.com/v1/places:searchText",
            "places.displayName,places.formattedAddress,places.location,places.googleMapsUri", body), query, feature)
    }
}
