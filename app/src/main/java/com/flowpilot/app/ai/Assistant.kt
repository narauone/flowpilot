package com.flowpilot.app.ai

import android.content.Context
import androidx.compose.runtime.*
import com.flowpilot.app.R
import com.flowpilot.app.analysis.AutomationConflictAnalyzer
import com.flowpilot.app.data.AutomationRepository
import com.flowpilot.app.data.model.Automation
import com.flowpilot.app.data.model.ExecutionHistoryEntry
import com.flowpilot.app.data.security.SecretCipher
import com.flowpilot.app.places.*
import com.flowpilot.app.ui.AutomationUI
import com.flowpilot.app.engine.AutomationService
import java.util.UUID
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

@Serializable
internal data class ChatLine(val user: Boolean, val text: String, val model: String = "")

@Serializable
internal data class ThreadData(val id: String = UUID.randomUUID().toString(), val lines: List<ChatLine> = emptyList())

@Serializable
internal data class Library(
    val profiles: List<Profile> = emptyList(),
    val chats: List<ThreadData> = emptyList(),
    val backup: Vendor? = null,
)

internal class Vault(context: Context) {
    private val prefs = context.getSharedPreferences("assistant_private", Context.MODE_PRIVATE)
    fun load(): Library {
        val encrypted = prefs.getString("state", null) ?: return Library()
        require(SecretCipher.isEncrypted(encrypted))
        return Json.decodeFromString(Library.serializer(), SecretCipher.decryptStrict(encrypted))
    }
    fun save(data: Library) {
        val encrypted = SecretCipher.encrypt(Json.encodeToString(Library.serializer(), data))
        check(SecretCipher.isEncrypted(encrypted))
        check(prefs.edit().putString("state", encrypted).commit())
    }
}

internal object ChatPolicy {
    private val keyPattern = Regex("""(?i)(?:\b(?:sk-|gsk_|AIza|csk-|sk_or_)[a-z0-9_-]{12,}|(?:authorization|api[_ -]?key|bearer)\s*[:= ]+\S{8,})""")
    private val phone = Regex("""(?<![\w.])(?:\+\d{1,3}[\s-]?)?\(?\d{3}\)?[ -]?\d{3}[ -]?\d{4}(?![\w.])|(?<!\w)\+\d{7,15}(?!\w)""")
    fun privateText(text: String) = phone.replace(text, "[private number]")
    fun checkRule(rule: Automation, profiles: List<Profile>) {
        // Local webhook authorization is legitimate, but a provider key cannot be stored in a rule.
        val encoded = Planner.fields(rule).toString()
        if (profiles.any { it.key.isNotEmpty() && encoded.contains(it.key) }) throw SecretInput()
        check(Planner.fields(rule.copy(webhookHeaders = "", webhookBody = "", webhookUrl = "", jsonCommandSource = "")).toString(), profiles)
    }
    fun check(text: String, profiles: List<Profile>) {
        if (keyPattern.containsMatchIn(text) || profiles.any { it.key.isNotEmpty() && text.contains(it.key) }) throw SecretInput()
    }
    // Keys cannot contain whitespace. Hold the unfinished token across chunk boundaries.
    fun progressive(raw: String, profiles: List<Profile>): String {
        check(raw, profiles)
        val boundary = raw.indexOfLast { it.isWhitespace() }
        return if (boundary < 0) "" else privateText(visible(raw.substring(0, boundary)))
    }
    fun visible(raw: String): String {
        val response = raw.trimStart()
        if (!response.startsWith("FLOWPILOT\n")) return ""
        return response.substringAfter('\n').substringBefore("<plan>").substringBefore('<').trim()
    }
    fun failure(e: Exception) = when (e) {
        is ProviderFailure -> when (e.code) {
            401, 403 -> R.string.ai_auth
            402, 429 -> R.string.ai_quota
            400, 404, 422 -> R.string.ai_unavailable
            else -> R.string.ai_network
        }
        is SecretInput -> R.string.ai_secret
        is InvalidReply -> R.string.ai_invalid
        is java.io.IOException, is TimeoutCancellationException -> R.string.ai_network
        else -> R.string.ai_invalid
    }
}

internal class Request(
    val profile: Profile, val fallback: Profile?, val text: String, val packet: String,
    val target: Automation?, val previous: Proposal?, val point: Place?,
)

/** All UI state belongs to the Activity ViewModel. A draft never becomes a stored rule on restore. */
internal class Assistant(
    private val context: Context, private val scope: CoroutineScope, private val repo: AutomationRepository,
    private val connect: () -> AiTransport = { AiTransport() },
) {
    private val vault = Vault(context)
    private val writes = Mutex()
    var data by mutableStateOf(Library())
        private set
    var ready by mutableStateOf(false)
    var current by mutableStateOf<Profile?>(null)
    var chat by mutableStateOf(ThreadData())
    var query by mutableStateOf("")
    var partial by mutableStateOf("")
    var error by mutableIntStateOf(0)
    var draft by mutableStateOf<Proposal?>(null)
    var point by mutableStateOf<Place?>(null)
    var targetId by mutableStateOf<String?>(null)
    var pending by mutableStateOf<Request?>(null)
    var busy by mutableStateOf(false)
    var writing by mutableStateOf(false)
    var editing by mutableStateOf(false)
    var storageError by mutableStateOf(false)
    private var work: Job? = null
    private var transport: AiTransport? = null

    init {
        scope.launch {
            try {
                data = withContext(Dispatchers.IO) { vault.load() }
                current = data.profiles.firstOrNull()
                ready = true
            } catch (_: Exception) { storageError = true }
        }
    }

    private fun persist(next: Library) {
        data = next
        scope.launch {
            writes.withLock {
                try {
                    withContext(Dispatchers.IO) { vault.save(next) }
                    storageError = false
                } catch (_: Exception) { storageError = true }
            }
        }
    }

    fun configure(profile: Profile) {
        check(ready)
        profile.check()
        require(!profile.model.contains(profile.key) || profile.key.isEmpty())
        current = profile
        persist(data.copy(profiles = listOf(profile) + data.profiles.filterNot { it.vendor == profile.vendor },
            backup = data.backup.takeUnless { it == profile.vendor }))
    }

    fun remove(p: Profile) {
        val rest = data.profiles.filterNot { it.vendor == p.vendor }
        if (current?.vendor == p.vendor) current = rest.firstOrNull()
        persist(data.copy(profiles = rest, backup = data.backup.takeUnless { it == p.vendor }))
    }

    fun fallback(v: Vendor?) = persist(data.copy(backup = v))
    fun open(thread: ThreadData = ThreadData()) {
        if (busy || writing) return
        chat = thread
        query = ""
        targetId = null
        draft = null
        point = null
        pending = null
        error = 0
        partial = ""
    }
    fun forget(id: String?) {
        if (busy || writing) return
        if (id == null || chat.id == id) open()
        persist(data.copy(chats = data.chats.filter { id != null && it.id != id }))
    }

    private fun append(vararg lines: ChatLine) {
        chat = chat.copy(lines = (chat.lines + lines).takeLast(40))
        persist(data.copy(chats = (listOf(chat) + data.chats.filterNot { it.id == chat.id }).take(20)))
    }

    fun attach(id: String?) {
        draft = null
        targetId = id
        error = 0
    }

    fun stop() {
        work?.cancel()
        val c = transport
        scope.launch(Dispatchers.IO) { c?.cancel() }
        partial = ""
    }

    fun prepare(rules: List<AutomationUI>, history: List<ExecutionHistoryEntry>, regenerate: Boolean = false) {
        val p = current ?: return
        if (busy || writing || !ready) return
        val prompt = if (regenerate) chat.lines.lastOrNull { it.user }?.text.orEmpty() else query.trim()
        if (prompt.isBlank()) return
        val ui = rules.firstOrNull { it.rule.id == targetId }
        val rule = ui?.rule
        error = 0
        try { ChatPolicy.check(prompt, data.profiles) } catch (_: SecretInput) { error = R.string.ai_secret; return }
        val link = MapsLinks.sharedLink(prompt)
        busy = true
        work = scope.launch {
            try {
                if (link != null) {
                    val found = withTimeout(24000) { PlaceLookup.resolve(context, link) }
                    if (found == null || found.estimated) { error = R.string.place_link_unverified; return@launch }
                    point = found.place
                }
                val text = ChatPolicy.privateText(if (link != null) prompt.replace(link, "[local Maps point]") else prompt)
                val previous = if (regenerate) chat.lines.dropLast(2) else chat.lines
                val packet = buildString {
                    previous.takeLast(6).forEach {
                        appendLine((if (it.user) "User: " else "Assistant: ") + it.text.take(1000))
                    }
                    if (rule != null) {
                        appendLine("Attached rule: " + Planner.summary(rule))
                        appendLine("Capability: " + ui.capability.name + " Engine running: " + AutomationService.running.value)
                        appendLine("Conflicts: " + AutomationConflictAnalyzer.analyze(rule, rules.map { it.rule }).size)
                        history.firstOrNull { it.ruleId == rule.id }?.let { last ->
                            appendLine("Last run: " + last.status.name + " " + last.actions.map {
                                it.actionType.name + "=" + (it.reasonCode ?: it.resultCode?.name ?: it.success.toString())
                            })
                        }
                    }
                    draft?.let { appendLine("Draft: " + Planner.summary(it.candidate)) }
                    if (point != null) appendLine("Local Maps point attached")
                    append("User request: " + text)
                }
                ChatPolicy.check(packet, data.profiles)
                pending = Request(p, data.profiles.find { it.vendor == data.backup && it.vendor != p.vendor },
                    text, packet, rule, draft, point)
            } catch (e: TimeoutCancellationException) { error = R.string.ai_network }
            catch (e: CancellationException) { throw e }
            catch (e: Exception) { error = ChatPolicy.failure(e) }
            finally { busy = false }
        }
    }

    fun send(request: Request, consent: Boolean) {
        if (request !== pending || busy || writing) return
        pending = null
        busy = true
        partial = ""
        work = scope.launch {
            try {
                var used = request.profile
                suspend fun ask(p: Profile): String {
                    val connection = connect()
                    transport = connection
                    val buffer = StringBuilder()
                    var tick = 0L
                    val job = currentCoroutineContext()
                    return withTimeout(120000) {
                        connection.answer(p, Planner.system, request.packet) { part ->
                            job.ensureActive()
                            buffer.append(part)
                            val now = System.nanoTime()
                            if (now - tick > 70_000_000L) {
                                tick = now
                                val chunk = buffer.toString()
                                val visible = ChatPolicy.progressive(chunk, data.profiles)
                                if (job.isActive) partial = visible
                            }
                        }
                    }
                }
                val raw = try { ask(used) } catch (e: Exception) {
                    currentCoroutineContext().ensureActive()
                    val alt = request.fallback
                    if (!consent || alt == null || e !is java.io.IOException && e !is TimeoutCancellationException) throw e
                    partial = ""
                    used = alt
                    ask(alt)
                }.trim().replace("\r\n","\n")
                ensureActive()
                ChatPolicy.check(raw, data.profiles)
                val reply = when {
                    raw == "OFF_TOPIC" -> context.getString(R.string.ai_topic)
                    raw.startsWith("FLOWPILOT\n") -> ChatPolicy.privateText(ChatPolicy.visible(raw))
                    else -> throw InvalidReply()
                }
                if (reply.isBlank() || reply.length > 6000) throw InvalidReply()
                val proposal = if ("<plan>" in raw) {
                    val payload = raw.substringAfter("<plan>").trim()
                    withContext(Dispatchers.Default) { Planner.parse(payload, request.target, request.previous, request.point) }
                } else null
                if (proposal != null) {
                    ChatPolicy.checkRule(proposal.candidate, data.profiles)
                    draft = proposal
                }
                append(ChatLine(true, request.text), ChatLine(false, reply, used.vendor.title + " · " + used.model))
                query = ""
            } catch (e: TimeoutCancellationException) { error = R.string.ai_network }
            catch (e: CancellationException) { throw e }
            catch (e: Exception) { error = ChatPolicy.failure(e) }
            finally { busy = false; transport = null; partial = "" }
        }
    }

    fun confirm(proposal: Proposal, reviewed: Map<String, Long>) {
        if (draft !== proposal || busy || writing) return
        try { ChatPolicy.checkRule(proposal.candidate, data.profiles) }
        catch (_: SecretInput) { error = R.string.ai_secret; return }
        writing = true
        scope.launch {
            try {
                withContext(Dispatchers.IO) { repo.applyReviewed(proposal, reviewed) }
                draft = null
                targetId = if (proposal.operation == Operation.DELETE) null else proposal.candidate.id
                point = null
                error = 0
                append(ChatLine(false, context.getString(R.string.ai_applied)))
            } catch (_: Exception) { error = R.string.ai_changed }
            finally { writing = false }
        }
    }
}
