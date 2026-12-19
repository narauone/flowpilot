package com.flowpilot.app.places

import java.net.URI
import java.net.URLDecoder
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.Base64
import kotlinx.serialization.json.*

internal data class Prediction(val id: String, val name: String, val address: String)

/** Decode each response independently of Android so malformed or ambiguous links can be tested offline. */
internal object GoogleWire {
    private val feature = Regex("""(?i)(?:!1s|[?&]ftid=)(0x[0-9a-f]{1,16}:0x[0-9a-f]{1,16})(?=[!&/?#]|$)""")
    private val preload = Regex("""(?i)\bhref\s*=\s*["']((?:https://www\.google\.com)?/maps/preview/place\?[^"'<>]{1,7200})["']""")

    fun featureId(uri: URI): String? {
        if (uri.path.startsWith("/maps/dir/") || uri.path.startsWith("/maps/search/")) return null
        val decoded = URLDecoder.decode(uri.toASCIIString(), "UTF-8")
        return feature.findAll(decoded).map { it.groupValues[1].lowercase() }.distinct().singleOrNull()
    }

    fun previewUrl(id: String) = "https://www.google.com/maps/preview/place?authuser=0&pb=!1m1!1s$id"

    fun preloadUrl(html: String, id: String): String? {
        for (match in preload.findAll(html)) {
            val path = match.groupValues[1].replace("&amp;", "&").removePrefix("https://www.google.com")
            val uri = MapsLinks.uri("https://www.google.com$path") ?: continue
            if (uri.path == "/maps/preview/place" && featureId(uri) == id) return uri.toASCIIString()
        }
        return null
    }

    // The Maps page can reference a place record even when the shared URL contains no pin.
    // The preview layout is not a stable API. Reject mismatched IDs and incomplete records.
    fun previewPlace(payload: String, expectedId: String): Place? = runCatching {
        val raw = payload.trimStart().removePrefix(")]}'").trimStart()
        val row = Json.parseToJsonElement(raw).jsonArray[6].jsonArray
        if (!row[10].jsonPrimitive.content.equals(expectedId, true)) return null
        val position = row[9].jsonArray
        val name = row[11].jsonPrimitive.contentOrNull?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        val address = (row.getOrNull(18) as? JsonPrimitive)?.contentOrNull.orEmpty()
        Place(position[2].jsonPrimitive.double, position[3].jsonPrimitive.double,
            name.take(160), address.takeIf { it.length in 3..300 }.orEmpty()).takeIf(Place::valid)
    }.getOrNull()

    private fun JsonObject.text(key: String) = (this[key] as? JsonPrimitive)?.contentOrNull.orEmpty().trim()
    private fun JsonObject.part(key: String) = this[key] as? JsonObject ?: JsonObject(emptyMap())
    private fun JsonObject.items(key: String) = (this[key] as? JsonArray).orEmpty().filterIsInstance<JsonObject>()

    // Some Maps links contain only two hexadecimal feature words. Their encoding is
    // undocumented. Treat it as a candidate, and verify the returned Maps URL separately.
    fun candidateId(featureId: String): String? {
        val parts = featureId.split(':')
        if (parts.size != 2 || parts.any { !it.startsWith("0x") }) return null
        val cell = parts[0].drop(2).toULongOrNull(16) ?: return null
        val entity = parts[1].drop(2).toULongOrNull(16) ?: return null
        val bytes = ByteBuffer.allocate(20).order(ByteOrder.LITTLE_ENDIAN)
            .put(byteArrayOf(10, 18, 9)).putLong(cell.toLong()).put(17.toByte()).putLong(entity.toLong())
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes.array())
    }

    fun matchesFeature(data: JsonObject, expected: String): Boolean {
        val uri = MapsLinks.uri(data.text("googleMapsUri")) ?: return false
        val id = featureId(uri)
        if (id != null) return id == expected
        val expectedCid = expected.substringAfter(':').removePrefix("0x").toULongOrNull(16) ?: return false
        val cid = uri.rawQuery.orEmpty().split('&').singleOrNull { it.startsWith("cid=") }
        return cid?.removePrefix("cid=")?.toULongOrNull() == expectedCid
    }

    fun predictions(data: JsonObject) = data.items("suggestions").mapNotNull {
        val suggestion = it.part("placePrediction")
        val id = suggestion.text("placeId").takeIf(MapsLinks.placeId::matches) ?: return@mapNotNull null
        val structured = suggestion.part("structuredFormat")
        val name = structured.part("mainText").text("text").ifEmpty { suggestion.part("text").text("text") }
        if (name.isEmpty()) return@mapNotNull null
        Prediction(id, name, structured.part("secondaryText").text("text"))
    }.distinctBy { it.id }.take(5)

    fun details(data: JsonObject): Place? {
        val point = data.part("location")
        val lat = point.text("latitude").toDoubleOrNull() ?: return null
        val lon = point.text("longitude").toDoubleOrNull() ?: return null
        val name = data.part("displayName").text("text")
        return Place(lat, lon, name.take(160), data.text("formattedAddress").take(300)).takeIf(Place::valid)
    }

    /** Text search is weaker than an ID. Never pick the first branch of a chain by rank. */
    fun singleMatch(data: JsonObject, query: String, featureId: String?): Place? {
        val places = data.items("places")
        if (featureId != null) {
            return places.singleOrNull { matchesFeature(it, featureId) }?.let(::details)
        }
        val candidates = places.mapNotNull(::details)
        val name = query.substringBefore(',').trim()
        return candidates.singleOrNull { it.label.equals(name, ignoreCase = true) }
    }
}
