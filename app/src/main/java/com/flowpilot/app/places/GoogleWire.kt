package com.flowpilot.app.places

import java.net.URI
import java.net.URLDecoder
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

    fun resolvedId(data: JsonObject): String? {
        if ("0" in data.part("failedRequests") || "0" in data.part("failed_requests")) return null
        val place = data.items("entities").singleOrNull()?.text("place") ?: return null
        if (!place.startsWith("places/")) return null
        return place.removePrefix("places/").takeIf(MapsLinks.placeId::matches)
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
            val expected = featureId.substringAfter(':').removePrefix("0x").toULongOrNull(16) ?: return null
            val exact = places.filter {
                val mapUrl = it.text("googleMapsUri")
                val cid = Regex("""[?&]cid=(\d+)(?:&|$)""").find(mapUrl)?.groupValues?.get(1)?.toULongOrNull()
                val id = MapsLinks.uri(mapUrl)?.let { GoogleWire.featureId(it) }
                cid == expected || id == featureId
            }
            if (exact.size == 1) return details(exact.single())
            return null
        }
        val candidates = places.mapNotNull(::details)
        val name = query.substringBefore(',').trim()
        return candidates.singleOrNull { it.label.equals(name, ignoreCase = true) }
    }
}
