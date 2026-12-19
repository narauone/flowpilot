package com.flowpilot.app.ai

import android.content.Context
import androidx.datastore.preferences.core.edit
import com.flowpilot.app.data.AutomationRepository
import com.flowpilot.app.data.security.SecretCipher
import kotlinx.coroutines.flow.first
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
}
