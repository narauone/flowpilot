package com.flowpilot.app.places

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class MapsLinksTest {
    @Test fun markerBeatsCameraAndPreservesPrecision() {
        val url = "https://www.google.com/maps/place/City+Mall/@17.34,78.30,17z/data=!3m1!4b1!8m2!3d17.342309!4d78.3096886!16s%2Fg?entry=ttu"
        assertEquals(MapsInput.Pin(Place(17.342309, 78.3096886, "City Mall")), MapsLinks.parse(url))
    }

    @Test fun pinsAndCoordinateFormsIncludeZeroAxesAndNegativeSigns() {
        for (input in listOf("-12.75, 0", "https://maps.google.com/?q=-12.75%2C0",
            "https://google.co.in/maps/place/-12.75,0/@-12,45,7z",
            "https://www.google.com/maps/search/?api=1&query=-12.75%2C0",
            "https://www.google.com/maps/dir/?api=1&destination=-12.75%2C0",
            "https://maps.google.com/maps?data=%213d-12.75%214d0")) {
            assertEquals(input, MapsInput.Pin(Place(-12.75, 0.0)), MapsLinks.parse(input))
        }
    }

    @Test fun cameraIsNeverSubstitutedForThePlace() {
        assertEquals(MapsInput.Invalid, MapsLinks.parse("https://www.google.com/maps/@1,2,3z"))
        assertEquals(MapsInput.Search("City Mall"), MapsLinks.parse("https://www.google.com/maps/place/City+Mall/@1,2,3z"))
        assertEquals(MapsInput.Invalid, MapsLinks.parse("https://maps.google.com/?ll=1,2"))
    }

    @Test fun queryAndIdentifiersStaySeparate() {
        val id = "ChIJabcd_1234"
        assertEquals(MapsInput.Search("Market Road", id),
            MapsLinks.parse("https://www.google.com/maps/search/?api=1&query=Market%20Road&query_place_id=$id"))
        assertEquals(MapsInput.Search("", id), MapsLinks.parse("https://maps.google.com/?q=place_id:$id"))
        assertEquals(MapsInput.Search("", id), MapsLinks.parse(id))
        assertEquals(MapsInput.Search("Hyderabad"), MapsLinks.parse("Hyderabad"))
    }

    @Test fun rangeErrorsAndUnsetCoordinatesAreRejected() {
        for (value in listOf("0,0", "90.1,1", "4,-181", "-91,34", "https://google.com/maps/?q=100,12")) {
            assertEquals(value, MapsInput.Invalid, MapsLinks.parse(value))
        }
    }

    @Test fun sharedTextAndShortRedirects() {
        val url = "https://maps.app.goo.gl/demo?g_st=ac"
        assertEquals(url, MapsLinks.sharedLink("Shared address\n$url\n"))
        val short = MapsLinks.parse(url) as MapsInput.Short
        val redirects = listOf("https://goo.gl/maps/demo", "https://www.google.com/maps/place/1,2").iterator()
        assertEquals(MapsInput.Pin(Place(1.0, 2.0)), MapsLinks.expand(short) { redirects.next() })
    }

    @Test fun refusesUnexpectedDestinationsAndRedirectCycles() {
        val short = MapsLinks.parse("https://maps.app.goo.gl/demo") as MapsInput.Short
        for (url in listOf("http://maps.app.goo.gl/test", "https://maps.app.goo.gl.evil.test/test",
            "https://www.google.com/url?q=1,2", "https://evil.test@maps.app.goo.gl/test",
            "https://maps.app.goo.gl:1234/test", "https://127.0.0.1/maps", "https://goo.gl/other")) {
            assertNull(MapsLinks.sharedLink(url))
            var hops = 0
            assertEquals(MapsInput.Invalid, MapsLinks.expand(short) { hops++; url })
            assertEquals(1, hops)
        }
        var count = 0
        assertEquals(MapsInput.Invalid, MapsLinks.expand(short) { count++; it.toString() })
        assertEquals(1, count)
        assertEquals(MapsInput.Invalid, MapsLinks.expand(short) { "https://maps.app.goo.gl/" + count++ })
        assertEquals(6, count)
    }

    @Test fun uniqueResultFromPreviewAndNoCameraGuess() {
        val start = MapsLinks.uri("https://maps.app.goo.gl/short123")!!
        val metadata = """<meta property="og:title" content="Bakery &amp; Cafe · High Street">
            <meta content="https://maps.example/static?center=1,2&amp;markers=color:red%7C17.3950694%2C78.4389318" property="og:image">"""
        assertEquals(MapsInput.Pin(Place(17.3950694, 78.4389318, "Bakery & Cafe", "High Street")),
            MapsLinks.resolve(start) { MapsLinks.Response(preview = metadata) })
        assertEquals(MapsInput.Invalid, MapsLinks.resolve(start) {
            MapsLinks.Response(preview = metadata.substringBefore("&amp;markers") + "\" property=\"og:image\">")
        })
    }

    @Test fun namedSearchAndDisplayPrecision() {
        val point = MapsLinks.addressResult(17.3950694, 78.43893179999999, "88R5+WVG", "88R5+WVG, Road", "City Mall")
        assertEquals("City Mall", point.label)
        assertEquals("88R5+WVG, Road", point.address)
        assertEquals("17.3950694, 78.4389318", point.displayCoordinates())
        assertEquals(78.43893179999999, point.lon, 0.0)
    }
}
