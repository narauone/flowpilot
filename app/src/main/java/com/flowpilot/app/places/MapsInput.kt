package com.flowpilot.app.places

import com.flowpilot.app.engine.isValidGeofenceConfig
import java.net.URI
import java.net.URLDecoder
import java.util.Locale

internal data class Place(val lat: Double, val lon: Double, val label: String = "", val address: String = "") {
    fun displayCoordinates(): String = listOf(lat, lon).joinToString(", ") {
        String.format(Locale.ROOT, "%.7f", it).trimEnd('0').trimEnd('.')
    }
    fun valid() = isValidGeofenceConfig(lat, lon, 150)
}

internal sealed interface MapsInput {
    data class Pin(val place: Place) : MapsInput
    data class Search(val query: String, val placeId: String? = null) : MapsInput
    data class Short(val uri: URI) : MapsInput
    data object Invalid : MapsInput
}

/** Parse the selected marker, never the @camera or ll/center viewport. */
internal object MapsLinks {
    private const val NUMBER = """[+-]?\d{1,3}(?:\.\d+)?"""
    private val pair = Regex("""($NUMBER)\s*,\s*($NUMBER)(?:\s*\([^)]*\))?""")
    private val marker = Regex("""!3d($NUMBER)!4d($NUMBER)(?=[!/?&#]|$)""")
    private val webLink = Regex("""(?i)https?://[^\s<>"]+""")
    private val placeId = Regex("[A-Za-z0-9_-]{8,255}")
    private val plusCode = Regex("""(?i)^[23456789CFGHJMPQRVWX]{2,8}\+[23456789CFGHJMPQRVWX]{2,}.*""")
    fun addressResult(lat: Double, lon: Double, feature: String?, address: String?, query: String): Place {
        val line = address.orEmpty().trim()
        val title = feature.orEmpty().trim().takeIf {
            it.any(Char::isLetter) && !plusCode.matches(it) && it != line && !it.contains("://")
        } ?: query.trim()
        return Place(lat, lon, title, line.takeUnless { it.equals(title, true) }.orEmpty())
    }

    private val google = setOf("google.com", "google.co.in", "google.co.uk", "google.com.tr")
    private val shortHosts = setOf("maps.app.goo.gl", "goo.gl", "g.co")

    fun sharedLink(text: String): String? {
        if (text.length > 8192) return null
        return webLink.find(text)?.value?.trimEnd('.', ',', ')')?.takeIf { uri(it) != null }
    }

    // Check every redirect target before opening it, including the scheme and port.
    fun uri(value: String): URI? = runCatching {
        if (value.length > 8192) return null
        val url = URI(value)
        if (url.scheme?.lowercase(Locale.ROOT) != "https" || url.rawUserInfo != null ||
            url.port != -1 || url.normalize().rawPath != url.rawPath) return null
        val host = url.host?.lowercase(Locale.ROOT) ?: return null
        val path = url.rawPath
        val mapsPath = path == "/maps" || path.startsWith("/maps/")
        val allowed = when (host) {
            "maps.app.goo.gl" -> path.length > 1
            "goo.gl" -> path.startsWith("/maps/")
            "g.co" -> path.startsWith("/kgs/")
            else -> (host.removePrefix("www.") in google && mapsPath) ||
                (host.startsWith("maps.") && host.removePrefix("maps.") in google &&
                    (path.isEmpty() || path == "/" || mapsPath))
        }
        url.takeIf { allowed }
    }.getOrNull()

    private fun pin(match: MatchResult, label: String = ""): MapsInput {
        val point = Place(match.groupValues[1].toDouble(), match.groupValues[2].toDouble(), label)
        return if (point.valid()) MapsInput.Pin(point) else MapsInput.Invalid
    }

    private fun decode(value: String) = URLDecoder.decode(value, "UTF-8")

    fun parse(value: String): MapsInput {
        val input = value.trim()
        if (input.isBlank() || input.length > 8192) return MapsInput.Invalid
        pair.matchEntire(input)?.let { return pin(it) }
        val link = sharedLink(input)
        if (link == null) {
            if (input.startsWith("place_id:")) {
                val id = input.removePrefix("place_id:")
                return if (placeId.matches(id)) MapsInput.Search("", id) else MapsInput.Invalid
            }
            if (input.startsWith("ChIJ") && placeId.matches(input)) return MapsInput.Search("", input)
            if (input.contains("://") || input.length > 256) return MapsInput.Invalid
            return MapsInput.Search(input)
        }
        val url = uri(link) ?: return MapsInput.Invalid
        if (url.host.lowercase(Locale.ROOT) in shortHosts) return MapsInput.Short(url)
        val args = url.rawQuery.orEmpty().split('&').associate {
            decode(it.substringBefore('=')) to decode(it.substringAfter('=', "")).trim()
        }
        val path = decode(url.rawPath)
        val name = path.substringAfter("/place/", "").substringBefore('/').trim()
        val query = args["destination"] ?: args["query"] ?: args["q"] ?: args["daddr"]
        val id = (args["query_place_id"] ?: args["destination_place_id"] ?: args["place_id"]
            ?: query?.takeIf { it.startsWith("place_id:") }?.removePrefix("place_id:"))
            ?.takeIf(placeId::matches)
        if (!path.startsWith("/maps/dir/")) {
            marker.find(path + "!" + args["data"].orEmpty())?.let {
                return pin(it, name.takeUnless(pair::matches).orEmpty().take(120))
            }
        }
        val target = query ?: name.ifEmpty { path.substringAfter("/search/", "").substringBefore('/') }
        pair.matchEntire(target)?.let { return pin(it) }
        val text = target.takeUnless { it.startsWith("place_id:") || it.startsWith("@") }.orEmpty()
        return when {
            id != null -> MapsInput.Search(text.take(256), id)
            text.isNotBlank() && text.length <= 256 && !text.contains("://") -> MapsInput.Search(text)
            else -> MapsInput.Invalid
        }
    }

    data class Response(val location: String? = null, val preview: String? = null)

    fun expand(short: MapsInput.Short, redirect: (URI) -> String?): MapsInput =
        resolve(short.uri) { Response(location = redirect(it)) }

    fun resolve(start: URI, fetch: (URI) -> Response): MapsInput {
        var current = uri(start.toString()) ?: return MapsInput.Invalid
        var fallback: MapsInput = MapsInput.Invalid
        val seen = mutableSetOf<URI>()
        repeat(5) {
            if (!seen.add(current)) return MapsInput.Invalid
            val parsed = parse(current.toString())
            if (parsed is MapsInput.Pin) return parsed
            if (parsed is MapsInput.Search && parsed.placeId != null) fallback = parsed
            val response = fetch(current)
            response.preview?.let { return MapPreview.parse(it) ?: fallback }
            val target = response.location ?: return fallback
            val next = runCatching { current.resolve(target) }.getOrNull() ?: return MapsInput.Invalid
            current = uri(next.toString()) ?: return MapsInput.Invalid
            val result = parse(current.toString())
            if (result is MapsInput.Pin) return result
        }
        return MapsInput.Invalid
    }
}
