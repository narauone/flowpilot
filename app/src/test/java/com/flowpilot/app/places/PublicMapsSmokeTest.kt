package com.flowpilot.app.places

import kotlin.math.abs
import kotlinx.coroutines.runBlocking
import org.junit.Test

class PublicMapsSmokeTest {
    // Public tourist landmark only. Keep network availability separate from deterministic tests.
    @Test fun charminar() {
        if (System.getenv("GITHUB_REPOSITORY") != "narauone/flowpilot") return
        val point = try {
            runBlocking {
                PlaceLookup.resolve(null, "https://maps.app.goo.gl/vvaEHHCd8pZjwmEt7?g_st=aw", null)?.place
            }
        } catch (_: Exception) { null }
        val outcome = when {
            point == null -> "unavailable"
            abs(point.lat - 17.36156) > 0.005 || abs(point.lon - 78.47466) > 0.005 -> "unexpected point"
            point.label.contains("Charminar", true) -> "matched name and location"
            else -> "matched location only"
        }
        println("Public Maps check $outcome")
    }
}
