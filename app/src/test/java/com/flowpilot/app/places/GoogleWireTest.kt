package com.flowpilot.app.places

import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Test

class GoogleWireTest {
    private val id = "0xabc:0x123"
    private val url = "https://www.google.com/maps/place//data=!4m2!3m1!1s$id?entry=s"
    private val start = MapsLinks.uri("https://maps.app.goo.gl/example?g_st=ac")!!
    private fun json(text: String) = Json.parseToJsonElement(text).jsonObject

    @Test fun emptyPlacePathAndEncodedFtidAreBothValid() {
        for (link in listOf(url, "https://maps.google.com?q=The+Hall%2C+Main+Road&ftid=0xABC%3A0x123",
            "https://www.google.co.in/maps/place/River+Hall/data=%214m2%213m1%211s0xabc%3A0x123")) {
            assertEquals(id, GoogleWire.featureId(MapsLinks.uri(link)!!))
        }
        assertNull(MapsLinks.uri("https://www.google.com/maps/%2e%2e/admin"))
        assertNull(GoogleWire.featureId(MapsLinks.uri("https://www.google.com/maps/dir/a/b/data=!1s$id")!!))
        assertNull(GoogleWire.featureId(MapsLinks.uri("https://www.google.com/maps/place/A/data=!1s$id!1s0x123:0xabc")!!))
    }

    @Test fun namedPlaceRequiresAnExactIdAndValidCoordinates() {
        val payload = ")]}'\n" + """[null,null,null,null,null,null,[null,null,null,null,null,null,null,null,null,[null,null,17.36156,78.47466],"0xABC:0x123","River Hall"]]"""
        val pin = Place(17.36156, 78.47466, "River Hall")
        assertEquals(pin, GoogleWire.previewPlace(payload, id))
        assertNull(GoogleWire.previewPlace(payload, "0x111:0x222"))
        assertNull(GoogleWire.previewPlace(payload.replace("17.36156","170.0"), id))
        assertNull(GoogleWire.previewPlace("<html></html>", id))
        val resolved = MapsLinks.resolve(start) { uri ->
            if (uri == start) MapsLinks.Response(location = url)
            else MapsLinks.Response(verified = GoogleWire.previewPlace(payload, GoogleWire.featureId(uri)!!))
        }
        assertEquals(MapsInput.Pin(pin), resolved)
    }

    @Test fun preloadOnlyGoesToAnAllowedPathAndSameFeature() {
        val path = "/maps/preview/place?pb=!1m1!1s$id&amp;hl=en"
        assertEquals("https://www.google.com"+path.replace("&amp;", "&"),
            GoogleWire.preloadUrl("""<link rel="preload" href="$path">""", id))
        assertNull(GoogleWire.preloadUrl("""<link href="https://other.test$path">""", id))
        assertNull(GoogleWire.preloadUrl("""<link href="$path">""", "0xaa:0x22"))
    }

    @Test fun candidateMustBeVerifiedWithAnIndependentMapsUrl() {
        val ftid = "0x808fb73b6141f7b3:0x109239be3293d9ca"
        assertEquals("ChIJs_dBYTu3j4ARytmTMr45khA", GoogleWire.candidateId(ftid))
        assertNull(GoogleWire.candidateId("invalid"))
        assertTrue(GoogleWire.matchesFeature(json("""{"googleMapsUri":"https://maps.google.com/?cid=291"}"""), id))
        assertFalse(GoogleWire.matchesFeature(json("""{"googleMapsUri":"https://maps.google.com/?cid=292"}"""), id))
        assertFalse(GoogleWire.matchesFeature(json("""{"googleMapsUri":"https://wrong.test/?cid=291"}"""), id))
        assertFalse(GoogleWire.matchesFeature(json("""{}"""), id))
    }

    @Test fun placesDetailsAndTextSearch() {
        val point = json("""{"displayName":{"text":"The Hall"},"formattedAddress":"Central","location":{"latitude":12.345,"longitude":67.89}}""")
        assertEquals(Place(12.345,67.89,"The Hall","Central"), GoogleWire.details(point))
        assertNull(GoogleWire.details(json("""{"location":{"latitude":33.2}}""")))
        val row = JsonObject(point + ("googleMapsUri" to JsonPrimitive("https://maps.google.com/?cid=291")))
        val many = JsonObject(mapOf("places" to JsonArray(listOf(point, row))))
        assertNull(GoogleWire.singleMatch(many, "The Hall", null))
        assertEquals("The Hall", GoogleWire.singleMatch(many,"The Hall",id)?.label)
    }

    @Test fun liveSuggestionsUseMainTextAndDoNotDuplicateIds() {
        val item = """{"placePrediction":{"placeId":"ChIJexample","structuredFormat":{"mainText":{"text":"The Hall"},"secondaryText":{"text":"Central"}}}}"""
        val result = GoogleWire.predictions(json("""{"suggestions":[$item,{},$item]}"""))
        assertEquals(listOf(Prediction("ChIJexample","The Hall","Central")), result)
    }
}
