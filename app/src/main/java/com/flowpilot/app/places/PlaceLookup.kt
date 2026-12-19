package com.flowpilot.app.places

import android.content.Context
import android.location.Address
import android.location.Geocoder
import android.location.Location
import android.net.Uri
import android.os.Build
import java.io.IOException
import java.net.URL
import javax.net.ssl.HttpsURLConnection
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.json.JSONObject

internal object PlaceLookup {
    @Suppress("DEPRECATION")
    suspend fun suggestions(context: Context, query: String, near: Place?, fromLink: Boolean = false): List<Place> =
        withContext(Dispatchers.IO) {
            if (!Geocoder.isPresent()) throw IOException()
            val geocoder = Geocoder(context)
            // Prefer local matches, but keep remote addresses reachable.
            suspend fun find(area: Place?): List<Address> {
                val south = ((area?.lat ?: 0.0) - 0.4).coerceAtLeast(-90.0)
                val west = ((area?.lon ?: 0.0) - 0.4).coerceAtLeast(-180.0)
                val north = ((area?.lat ?: 0.0) + 0.4).coerceAtMost(90.0)
                val east = ((area?.lon ?: 0.0) + 0.4).coerceAtMost(180.0)
                if (Build.VERSION.SDK_INT < 33) {
                    return if (area == null) geocoder.getFromLocationName(query, 5).orEmpty()
                    else geocoder.getFromLocationName(query, 5, south, west, north, east).orEmpty()
                }
                return suspendCancellableCoroutine { cont ->
                    val listener = object : Geocoder.GeocodeListener {
                        override fun onGeocode(addresses: MutableList<Address>) = cont.resume(addresses)
                        override fun onError(errorMessage: String?) = cont.resumeWithException(IOException())
                    }
                    if (area == null) geocoder.getFromLocationName(query, 5, listener)
                    else geocoder.getFromLocationName(query, 5, south, west, north, east, listener)
                }
            }
            val addresses = withTimeout(8500) {
                val nearby = if (near == null) emptyList() else try { find(near) } catch (_: IOException) { emptyList() }
                ensureActive()
                nearby.ifEmpty { find(null) }
            }
            val places = addresses.filter { it.hasLatitude() && it.hasLongitude() }.map {
                MapsLinks.addressResult(it.latitude, it.longitude, it.featureName, it.getAddressLine(0),
                    if (fromLink) "" else query)
            }
            rank(places, near)
        }

    private fun rank(places: List<Place>, near: Place?): List<Place> {
        val unique = places.filter(Place::valid).distinctBy { it.lat to it.lon }
        if (near == null) return unique
        return unique.sortedBy {
            val meters = FloatArray(1)
            Location.distanceBetween(near.lat, near.lon, it.lat, it.lon, meters)
            meters[0]
        }
    }

    private inline fun <T> request(url: String, read: (HttpsURLConnection) -> T): T {
        val connection = URL(url).openConnection() as HttpsURLConnection
        return try {
            connection.instanceFollowRedirects = false
            connection.useCaches = false
            connection.connectTimeout = 3500
            connection.readTimeout = 4500
            connection.setRequestProperty("User-Agent", "FlowPilot Android (github.com/emi-ran/flowpilot)")
            read(connection)
        } finally {
            connection.disconnect()
        }
    }

    suspend fun resolve(link: String) = withContext(Dispatchers.IO) {
        val start = MapsLinks.uri(link) ?: return@withContext MapsInput.Invalid
        MapsLinks.resolve(start) { uri ->
            ensureActive()
            request(uri.toASCIIString()) { connection ->
                connection.setRequestProperty("Accept", "text/html,application/xhtml+xml")
                connection.setRequestProperty("Accept-Language", java.util.Locale.getDefault().toLanguageTag())
                when (connection.responseCode) {
                    301, 302, 303, 307, 308 -> MapsLinks.Response(location = connection.getHeaderField("Location"))
                    200 -> {
                        val head = connection.inputStream.bufferedReader().use { reader ->
                            val data = StringBuilder()
                            val buffer = CharArray(4096)
                            while (data.length < 512 * 1024) {
                                ensureActive()
                                val length = reader.read(buffer)
                                if (length < 0) break
                                data.append(buffer, 0, length)
                            }
                            data.toString()
                        }
                        MapsLinks.Response(preview = head)
                    }
                    else -> MapsLinks.Response()
                }
            }
        }
    }

    private fun HttpsURLConnection.json(): JSONObject {
        if (responseCode != 200) throw IOException()
        val text = StringBuilder()
        inputStream.bufferedReader().use { reader ->
            val buffer = CharArray(4096)
            while (true) {
                val count = reader.read(buffer)
                if (count < 0) break
                if (text.length + count > 256 * 1024) throw IOException()
                text.append(buffer, 0, count)
            }
        }
        return JSONObject(text.toString())
    }

    // Explicit searches only. Proximity sorting stays on the device for Photon.
    suspend fun osm(query: String, near: Place?) = withContext(Dispatchers.IO) {
        val features = request("https://photon.komoot.io/api/?limit=5&q=" + Uri.encode(query)) {
            it.json().getJSONArray("features")
        }
        val results = buildList {
            for (i in 0 until features.length()) {
                val item = features.getJSONObject(i)
                val coords = item.getJSONObject("geometry").getJSONArray("coordinates")
                val properties = item.getJSONObject("properties")
                val address = listOf("housenumber", "street", "district", "city", "state", "country")
                    .map { properties.optString(it) }.filter(String::isNotBlank).distinct().joinToString(", ")
                add(MapsLinks.addressResult(coords.getDouble(1), coords.getDouble(0), properties.optString("name"), address, query))
            }
        }
        rank(results, near)
    }

    // Optional, user-initiated Place Details. Never persist a key or put it in the URL.
    suspend fun details(id: String, key: String) = withContext(Dispatchers.IO) {
        request("https://places.googleapis.com/v1/places/" + Uri.encode(id)) {
            it.setRequestProperty("X-Goog-Api-Key", key)
            it.setRequestProperty("X-Goog-FieldMask", "displayName,formattedAddress,location")
            val fields = it.json()
            val point = fields.getJSONObject("location")
            Place(point.getDouble("latitude"), point.getDouble("longitude"),
                fields.optJSONObject("displayName")?.optString("text").orEmpty(), fields.optString("formattedAddress")).also { p ->
                if (!p.valid()) throw IOException()
            }
        }
    }
}
