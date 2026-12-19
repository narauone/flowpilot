package com.flowpilot.app.places

import java.net.URI
import java.net.URLDecoder
import java.util.Locale

/** A map preview may supply a canonical place URL or a static map with an explicit marker. */
internal object MapPreview {
    private val tag = Regex("""<(?:meta|link)\s+[^>]{1,8192}>""", RegexOption.IGNORE_CASE)
    private val attribute = Regex("""(?i)\b(property|name|rel|content|href)\s*=\s*(?:"([^"]*)"|'([^']*)')""")
    private val marker = Regex("""(?:^|[|:])(-?\d{1,3}(?:\.\d+)?),(-?\d{1,3}(?:\.\d+)?)$""")

    private fun unescape(value: String) = value.replace("&amp;", "&").replace("&#39;", "'")
        .replace("&quot;", "\"").replace("&#x27;", "'").replace("&middot;", "·")

    fun parse(html: String): MapsInput.Pin? {
        val fields = mutableMapOf<String, String>()
        for (match in tag.findAll(html)) {
            val attrs = attribute.findAll(match.value).associate {
                it.groupValues[1].lowercase(Locale.ROOT) to unescape(it.groupValues[2].ifEmpty { it.groupValues[3] })
            }
            val key = attrs["property"] ?: attrs["name"] ?: attrs["rel"] ?: continue
            fields[key] = attrs["content"] ?: attrs["href"] ?: continue
        }
        val title = fields["og:title"].orEmpty().removeSuffix(" - Google Maps")
        val name = title.substringBefore(" · ").trim().takeUnless { it.equals("Google Maps", true) }.orEmpty()
        val address = title.substringAfter(" · ", "").trim()
        val canonical = listOfNotNull(fields["og:url"], fields["canonical"])
            .firstNotNullOfOrNull { (MapsLinks.parse(it) as? MapsInput.Pin)?.place }
        val point = canonical ?: run {
            val image = fields["og:image"] ?: return null
            val query = runCatching { URI(image).rawQuery }.getOrNull() ?: return null
            val markers = query.split('&').filter { it.startsWith("markers=") }.singleOrNull() ?: return null
            val spec = URLDecoder.decode(markers.substringAfter('='), "UTF-8")
            val coordinates = marker.find(spec) ?: return null
            if (spec.substringBeforeLast('|', "").contains(',')) return null
            Place(coordinates.groupValues[1].toDouble(), coordinates.groupValues[2].toDouble())
        }
        if (!point.valid()) return null
        return MapsInput.Pin(point.copy(label = name.ifBlank { point.label }.take(160), address = address.take(300)))
    }
}
