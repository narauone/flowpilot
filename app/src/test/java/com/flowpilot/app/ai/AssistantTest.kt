package com.flowpilot.app.ai

import com.flowpilot.app.data.model.*
import com.flowpilot.app.places.Place
import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Test

class AssistantTest {
    private val request = """{"operation":"CREATE","rule":{"name":"Evening","triggers":[{"type":"TIME_SCHEDULE","scheduledMinute":1320}],"actions":["SET_MEDIA_VOLUME"],"mediaVolumePercent":30}}"""
    private fun create(text: String = request) = Planner.parse(text, null, null, null)
    private inline fun reject(block: () -> Unit) { assertTrue(runCatching { block() }.isFailure) }

    @Test fun generateAndModifyOneValue() {
        val first = create()
        assertEquals(TriggerEvent.TIME_SCHEDULE, first.candidate.triggerEvent)
        assertEquals(1320, first.candidate.scheduledMinute)
        val next = Planner.parse("""{"operation":"UPDATE","rule":{"mediaVolumePercent":10}}""", null, first, null)
        assertEquals(Operation.CREATE, next.operation)
        assertEquals(first.candidate.copy(mediaVolumePercent = 10), next.candidate)
        assertTrue(Planner.valid(next.candidate))
    }

    @Test fun targetedEditsPreserveOtherTriggersAndNestedLogic() {
        val first = create("""{"operation":"CREATE","rule":{"name":"Quiet","triggers":[{"type":"WIFI_CONNECTED","wifiSsid":"hidden-network"},{"type":"TIME_SCHEDULE","scheduledMinute":1000}],"actions":["WIFI_OFF"],"conditionTree":{"type":"group","combinator":"OR","children":[{"type":"leaf","condition":{"type":"BATTERY_ABOVE","batteryLevel":20}},{"type":"leaf","condition":{"type":"WIFI_ENABLED"}}]}}}""")
        val next = Planner.parse("""{"operation":"UPDATE","rule":{"triggerEdit":{"index":1,"set":{"scheduledMinute":900}},"conditionEdit":{"index":0,"set":{"batteryLevel":75}}}}""",null,first,null)
        assertEquals(first.candidate.normalizedTriggers().first(),next.candidate.normalizedTriggers().first())
        assertEquals(900,(next.candidate.normalizedTriggers().last() as TriggerDefinition.Schedule).scheduledMinute)
        assertEquals(75,next.candidate.conditions.first().batteryLevel)
        assertEquals(ConditionCombinator.OR,(next.candidate.conditionTree as ConditionNode.Group).combinator)
        assertFalse(Planner.summary(next.candidate).contains("hidden-network"))
    }

    @Test fun treeAndGeoUseSelectedPoint() {
        val plan = """{"operation":"CREATE","rule":{"name":"Leave","triggers":[{"type":"GEOFENCE_EXIT"}],
            "actions":["WIFI_OFF","HOTSPOT_ON"],"conditionTree":{"type":"group","combinator":"OR","children":[
            {"type":"leaf","condition":{"type":"BATTERY_ABOVE","batteryLevel":30}},
            {"type":"leaf","condition":{"type":"WIFI_ENABLED"}}]}}}"""
        val rule = Planner.parse(plan, null, null, Place(10.5, 20.5, "Point")).candidate
        assertEquals("Point", rule.geofenceName)
        assertEquals(2,rule.conditions.size)
        assertTrue(Planner.valid(rule))
        assertEquals(ConditionCombinator.OR, (rule.conditionTree as ConditionNode.Group).combinator)
    }

    @Test fun rejectsUnsupportedEventsActionsRuntimeFieldsAndUnsafeSources() {
        listOf(request.replace("TIME_SCHEDULE","MAGIC"),
            request.replace("SET_MEDIA_VOLUME","SET_RULE_ENABLED"),request.replace("SET_MEDIA_VOLUME","UNKNOWN"),
            request.replace("1320","1800"),request.replace("mediaVolumePercent","createdAt"),
            request.replace("mediaVolumePercent","enabled"),request.replace("mediaVolumePercent","webhookHeaders"),
            request.replace("mediaVolumePercent","executionRevision"), request.replace("scheduledMinute","arbitrary"),
            """{"operation":"DELETE"}""", "[]", "[".repeat(12000)).forEach { reject { create(it) } }
        assertFalse(Planner.valid(create(request.replace(":30}",":150}")).candidate))
    }

    @Test fun attachedTargetOnly() {
        val old = create().candidate.copy(webhookHeaders="test-only",wifiSsid="hidden")
        val copy = Planner.parse("""{"operation":"DUPLICATE"}""", old, null, null)
        assertNotEquals(copy.candidate.id, old.id)
        assertFalse(copy.candidate.enabled)
        assertFalse(Planner.summary(old).contains("test-only"))
        assertFalse(Planner.summary(old).contains("hidden"))
        val update = Planner.parse("""{"operation":"UPDATE","rule":{"cooldownMinutes":8}}""",old,null,null)
        assertEquals("test-only",update.candidate.webhookHeaders)
        assertFalse(Planner.parse("""{"operation":"DISABLE"}""", old, null, null).candidate.enabled)
        reject { Planner.parse("""{"operation":"DELETE","rule":{"id":"foo"}}""", old,null,null) }
    }

    @Test fun detectsDirectAndIndirectDeviceCycles() {
        fun rule(id: String, event: TriggerEvent, action: ActionType) =
            Automation(id = id, name = id, triggerEvent = event, action = action, createdAt = 0)
        val a = rule("a",TriggerEvent.WIFI_ENABLED,ActionType.HOTSPOT_ON)
        val b = rule("b",TriggerEvent.HOTSPOT_ON,ActionType.WIFI_ON)
        assertTrue(Planner.cycle(a,listOf(b)))
        assertFalse(Planner.cycle(a,listOf(b.copy(enabled=false))))
        assertTrue(Planner.cycle(a.copy(action=ActionType.WIFI_ON),emptyList()))
        assertTrue(Planner.cycle(rule("c", TriggerEvent.DND_DISABLED, ActionType.DND_OFF), emptyList()))
        assertTrue(Planner.cycle(rule("d", TriggerEvent.RINGER_NORMAL, ActionType.SOUND_PROFILE_NORMAL), emptyList()))
        assertTrue(Planner.cycle(rule("e", TriggerEvent.MEDIA_TRACK_CHANGED, ActionType.MEDIA_NEXT), emptyList()))
        assertTrue(Planner.cycle(rule("f", TriggerEvent.CALL_ENDED, ActionType.CALL_NUMBER), emptyList()))
        assertFalse(Planner.cycle(rule("g", TriggerEvent.DND_ENABLED, ActionType.DND_OFF), emptyList()))
    }

    @Test fun catalogReflectsRealEnums() {
        val s = Planner.system
        TriggerEvent.entries.forEach { assertTrue(it.name, it.name in s) }
        ConditionType.entries.forEach { assertTrue(it.name, it.name in s) }
        ActionType.entries.forEach { assertTrue(it.name, it.name in s) }
    }

    @Test fun protectProviderCredentialsAndUrls() {
        val key = "synthetic-test-token"
        val p = Profile(Vendor.GROQ, "https://other.invalid", key, "test")
        assertEquals(Vendor.GROQ.base,p.base)
        assertEquals("Please review",ChatPolicy.progressive("FLOWPILOT\nPlease review synthetic-test-",listOf(p)))
        reject { ChatPolicy.progressive("FLOWPILOT\nPlease review $key ",listOf(p)) }
        reject { ChatPolicy.check("my key is $key",listOf(p)) }
        reject { ChatPolicy.check("sk-" + "x".repeat(40),emptyList()) }
        listOf("http://example.org","https://me:pwd@example.org","https://example.org?key=x",
            "https://example.org/v1#fragment", "https://example.org/../api").forEach { reject { Vendor.CUSTOM.endpoint(it) } }
        reject { Vendor.OLLAMA.endpoint("http://192.168.2.4:11434/v1") }
        reject { Profile(Vendor.OLLAMA,Vendor.OLLAMA.base,key,"local").check() }
        Profile(Vendor.OLLAMA,Vendor.OLLAMA.base,"","local").check()
        Vendor.entries.forEach { vendor ->
            val test = Profile(vendor,"https://example.org/v1",key,"chat")
            val body = Wire.body(test, "catalog", "question")
            assertFalse(body.toString().contains(key))
            assertEquals(vendor == Vendor.CLAUDE, "system" in body)
            assertEquals(JsonPrimitive(true), body["stream"])
        }
    }

    @Test fun supportsBothStreamingProtocolsAndRejectsErrors() {
        val events = """
            : ping
            data: {"choices":[{"delta":{"content":"Hello "}}]}
            data: {"type":"content_block_delta","delta":{"type":"text_delta","text":"ప్రపంచం"}}
            data: [DONE]
        """.trimIndent()
        assertEquals("Hello ప్రపంచం", Wire.stream(events.reader()){})
        reject { Wire.stream("""data: {"error":{"message":"private"}}""".reader()){} }
        assertEquals("",ChatPolicy.visible("OFF_TOPIC"))
        assertEquals("Okay",ChatPolicy.visible("FLOWPILOT\nOkay\n<plan>{}"))
        assertEquals(listOf("alpha","test"),Wire.ids(Json.parseToJsonElement(
            """{"data":[{"id":"test"},{"id":"alpha"},{"id":"test"},{}]}""").jsonObject))
    }
}
