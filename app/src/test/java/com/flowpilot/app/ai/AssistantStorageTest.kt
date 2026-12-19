package com.flowpilot.app.ai

import android.content.Context
import androidx.datastore.preferences.core.edit
import com.flowpilot.app.data.AutomationRepository
import com.flowpilot.app.data.security.SecretCipher
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.job
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import javax.crypto.KeyGenerator

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class AssistantStorageTest {
    private lateinit var context: Context
    @Before fun setup() {
        context = RuntimeEnvironment.getApplication()
        val key = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()
        SecretCipher.secretKeyProvider = { key }
    }
    @After fun reset() = runTest {
        SecretCipher.secretKeyProvider = null
        AutomationRepository(context).rawDataStore.edit { it.clear() }
        context.getSharedPreferences("assistant_private", 0).edit().clear().commit()
        Unit
    }
    @Test fun credentialsAndChatsAreEncryptedOutsideRules() {
        val vault = Vault(context)
        val profile = Profile(Vendor.OPENAI,Vendor.OPENAI.base,"fake-unit-test-value","model")
        vault.save(Library(listOf(profile),listOf(ThreadData(lines=listOf(ChatLine(true,"private test prompt"))))))
        val raw = context.getSharedPreferences("assistant_private",0).getString("state",null)!!
        assertFalse(raw.contains(profile.key))
        assertFalse(raw.contains("private test prompt"))
        assertEquals(profile.key,Vault(context).load().profiles.single().key)
        vault.save(Library())
        assertTrue(vault.load().chats.isEmpty())
    }
    @Test fun noWriteUntilReviewAndCannotReplayStaleProposal() = runTest {
        val repo = AutomationRepository(context)
        val proposal = Planner.parse("""{"operation":"CREATE","rule":{"name":"Test","triggers":[{"type":"CHARGER_CONNECTED"}],"actions":["WIFI_ON"]}}""",null,null,null)
        assertTrue(repo.automations.first().isEmpty())
        repo.applyReviewed(proposal,emptyMap())
        val first = repo.automations.first().single()
        val change = Planner.parse("""{"operation":"UPDATE","rule":{"name":"Edited"}}""",first,null,null)
        repo.setEnabled(first.id,false)
        assertTrue(runCatching { repo.applyReviewed(change,emptyMap()) }.isFailure)
        val changed = repo.automations.first().single()
        assertFalse(changed.enabled)
        assertEquals("Test",changed.name)
        repo.applyReviewed(Planner.parse("""{"operation":"DELETE"}""",changed,null,null),emptyMap())
        assertTrue(repo.automations.first().isEmpty())
    }

    @Test fun consentFallbackReviewAndPersistence() = runBlocking {
        suspend fun settle() {
            val parent = currentCoroutineContext().job
            while (parent.children.any()) parent.children.toList().joinAll()
        }
        val repo = AutomationRepository(context)
        val calls = mutableListOf<String>()
        val assistant = Assistant(context, this, repo) {
            AiTransport { url ->
                calls.add(url.host)
                if (url.host == "api.groq.com") ProviderContractTest.Fixture(url, "", 429)
                else ProviderContractTest.Fixture(url, """data: {"choices":[{"delta":{"content":"FLOWPILOT\nDraft ready\n<plan>{\"operation\":\"CREATE\",\"rule\":{\"name\":\"Test\",\"triggers\":[{\"type\":\"CHARGER_CONNECTED\"}],\"actions\":[\"WIFI_ON\"]}}"}}]}
data: [DONE]
""")
            }
        }
        settle()
        assertTrue(assistant.ready)
        assistant.configure(Profile(Vendor.OPENAI, Vendor.OPENAI.base,"test-first-key","fallback"))
        assistant.configure(Profile(Vendor.GROQ, Vendor.GROQ.base,"test-second-key","primary"))
        assistant.fallback(Vendor.OPENAI)
        assistant.query = "Create charging rule. Contact +12025550123"
        assistant.prepare(emptyList(),emptyList())
        settle()
        assertTrue(calls.isEmpty())
        assertFalse(assistant.pending!!.packet.contains("2025550123"))
        assistant.send(assistant.pending!!,false)
        settle()
        assertEquals(listOf("api.groq.com"),calls)
        assertNull(assistant.draft)
        assistant.prepare(emptyList(),emptyList())
        settle()
        assistant.send(assistant.pending!!,true)
        settle()
        assertEquals(listOf("api.groq.com","api.groq.com","api.openai.com"),calls)
        assertEquals("Draft ready",assistant.chat.lines.last().text)
        assertTrue(repo.automations.first().isEmpty())
        assistant.confirm(assistant.draft!!,emptyMap())
        settle()
        assertEquals("Test",repo.automations.first().single().name)
        assertNull(assistant.draft)
        val saved = Vault(context).load()
        assertFalse(saved.chats.single().lines.any { "2025550123" in it.text })
        assertEquals(Vendor.OPENAI, saved.backup)
    }
}
