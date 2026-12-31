package com.alfred.app

import kotlinx.coroutines.delay
import android.app.Application
import android.content.pm.PackageManager
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter

data class UiState(
    val booting: Boolean = false,
    val server: ServerConfig? = null,
    val setupBusy: Boolean = false,
    val setupMessage: String? = null,
    val session: Session? = null,
    val authBusy: Boolean = false,
    val authMessage: String? = null,
    val profile: BotProfile = BotProfile(),
    val conversations: List<ConversationSummary> = emptyList(),
    val activeId: String? = null,
    val title: String = "New chat",
    val messages: List<ChatMessage> = emptyList(),
    val sending: Boolean = false,
    val error: String? = null,
    val listening: Boolean = false,
    val partial: String = "",
    val speakReplies: Boolean = false,
    /** Why an action failed, by action id. */
    val actionNotes: Map<String, String> = emptyMap(),
    /** Android permissions the UI should ask the user for right now. */
    val pendingPermissions: List<String> = emptyList(),
)

class AlfredViewModel(app: Application) : AndroidViewModel(app) {
    private val store = SessionStore(app)
    private val auth = AuthRepository(store)
    private val backend = BackendRepository(auth, store)

    var state by mutableStateOf(UiState(booting = true))
        private set

    /** Actions already started, so none can run twice. */
    private val startedActions = mutableSetOf<String>()

    /** Actions waiting for the user to grant a permission. */
    private val awaitingPermission = LinkedHashMap<String, ActionItem>()

    private val voice = Voice(
        context = app,
        onText = { text ->
            state = state.copy(listening = false, partial = "")
            sendInternal(text, viaVoice = true)
        },
        onPartialText = { state = state.copy(partial = it) },
        onListeningChanged = { on -> state = state.copy(listening = on, partial = if (on) state.partial else "") },
        onProblem = { state = state.copy(listening = false, partial = "", error = it) },
    )

    init {
        // Reading encrypted storage can be slow, so keep it off the main thread.
        viewModelScope.launch {
            val loaded = withContext(Dispatchers.IO) {
                Triple(store.loadServer(), store.load(), store.getFlag("speak", false))
            }
            val server = loaded.first
            val session = if (server != null) loaded.second else null
            state = UiState(server = server, session = session, speakReplies = loaded.third)
            if (session != null) {
                loadAccountData()
                launch { backend.warmUp() }
            }
        }
    }

    override fun onCleared() {
        voice.shutdown()
    }

    // ---- server setup ----

    fun connect(input: String) {
        viewModelScope.launch {
            state = state.copy(setupBusy = true, setupMessage = null)
            try {
                val cfg = ServerSetup.fetch(input)
                store.saveServer(cfg)
                state = state.copy(server = cfg, setupBusy = false)
                launch { backend.warmUp() }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                state = state.copy(setupBusy = false, setupMessage = e.message ?: "Could not connect")
            }
        }
    }

    fun changeServer() {
        voice.stopSpeaking()
        store.clearServer()
        state = UiState(speakReplies = state.speakReplies)
    }

    // ---- auth ----

    fun signIn(email: String, password: String) = authenticate { auth.signIn(email.trim(), password) }

    fun signUp(email: String, password: String) = authenticate { auth.signUp(email.trim(), password) }

    private fun authenticate(call: suspend () -> Session?) {
        viewModelScope.launch {
            state = state.copy(authBusy = true, authMessage = null)
            try {
                val s = call()
                if (s == null) {
                    state = state.copy(authBusy = false, authMessage = "Account created. Confirm your email, then sign in.")
                } else {
                    store.save(s)
                    state = state.copy(session = s, authBusy = false)
                    loadAccountData()
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                state = state.copy(authBusy = false, authMessage = e.message ?: "Something went wrong")
            }
        }
    }

    fun signOut(message: String? = null) {
        voice.stopSpeaking()
        store.clear()
        state = UiState(server = state.server, authMessage = message, speakReplies = state.speakReplies)
    }

    // ---- data ----

    // Note: every update computes the network result first and only then copies the state,
    // so concurrent loads cannot overwrite each other with stale data.

    private fun loadAccountData() {
        resumePending()
        viewModelScope.launch {
            try {
                val (convs, prof) = coroutineScope {
                    val a = async { backend.conversations() }
                    val b = async { backend.profile() }
                    a.await() to b.await()
                }
                state = state.copy(conversations = convs, profile = prof)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                handleError(e)
            }
        }
    }

    fun loadConversations() {
        viewModelScope.launch {
            try {
                val convs = backend.conversations()
                state = state.copy(conversations = convs)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                handleError(e)
            }
        }
    }

    fun openConversation(id: String) {
        Projects.open(getApplication<Application>(), id)
        viewModelScope.launch {
            val title = state.conversations.firstOrNull { it.id == id }?.title ?: "Chat"
            try {
                val msgs = backend.messages(id)
                state = state.copy(activeId = id, title = title, messages = msgs, error = null)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                handleError(e)
            }
        }
    }

    fun newChat() {
        voice.stopSpeaking()
        state = state.copy(activeId = null, title = "New chat", messages = emptyList(), error = null)
    }

    // ---- chat management: deletes are permanent and happen in the database ----

    fun renameConversation(id: String, title: String) {
        val clean = title.trim()
        if (clean.isEmpty()) return
        viewModelScope.launch {
            try {
                backend.renameConversation(id, clean)
                state = state.copy(
                    conversations = state.conversations.map { if (it.id == id) it.copy(title = clean) else it },
                    title = if (state.activeId == id) clean else state.title,
                )
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                handleError(e)
            }
        }
    }

    fun deleteConversation(id: String) {
        if (state.sending) {
            state = state.copy(error = "Wait until Alfred finishes replying.")
            return
        }
        viewModelScope.launch {
            try {
                backend.deleteConversation(id)
                val wasActive = state.activeId == id
                state = state.copy(conversations = state.conversations.filter { it.id != id })
                if (wasActive) newChat()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                handleError(e)
            }
        }
    }

    fun deleteAllConversations() {
        if (state.sending) {
            state = state.copy(error = "Wait until Alfred finishes replying.")
            return
        }
        viewModelScope.launch {
            try {
                backend.deleteAllConversations()
                state = state.copy(conversations = emptyList())
                newChat()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                handleError(e)
            }
        }
    }

    // ---- chat ----

    fun send(text: String) = sendInternal(text, viaVoice = false)

    private var stopped = false

    fun send(text: String, attachment: Attachment?) = sendInternal(text, viaVoice = false, attachment = attachment)

    /** Stops the reply and keeps what has arrived. */
    fun stopReply() {
        if (!state.sending) return
        stopped = true
        backend.stop()
        voice.stopSpeaking()
    }

    /** Answers again, or answers the edited [text], dropping the old exchange and all after it. */
    fun redo(userIndex: Int, text: String) {
        if (state.sending || text.isBlank()) return
        val list = state.messages
        if (userIndex !in list.indices) return
        val id = list[userIndex].id.ifEmpty { list.getOrNull(userIndex + 1)?.id.orEmpty() }
        state = state.copy(messages = list.take(userIndex))
        sendInternal(text, viaVoice = false, replaceFrom = id.ifEmpty { null })
    }

    /** Reads a reply out, or stops reading. */
    fun readAloud(text: String) {
        if (voice.isSpeaking()) voice.stopSpeaking() else voice.speak(text)
    }

    private val pendingStore get() = getApplication<Application>().getSharedPreferences("alfred_pending", 0)
    private var resumed = false

    private fun suggestAfter(question: String, reply: ChatMessage) {
        viewModelScope.launch {
            val ideas = try {
                backend.suggest(question, reply.content)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                emptyList()
            }
            state = state.copy(messages = state.messages.map { if (it.id == reply.id) it.copy(suggestions = ideas) else it })
        }
    }

    /** Waits for a reply the server is still writing. */
    private suspend fun recover(cid: String, asked: String, known: Set<String>): Boolean {
        for (attempt in 1..60) {
            delay(3000)
            if (stopped || state.activeId != cid) return false
            val messages = try {
                backend.messages(cid)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                continue
            }
            val at = messages.indexOfLast { it.role == "user" && it.content == asked }
            val answer = messages.getOrNull(at + 1)
            if (at >= 0 && answer != null && answer.role == "assistant" && answer.id !in known) {
                state = state.copy(messages = messages, sending = false, error = null)
                pendingStore.edit().clear().apply()
                return true
            }
        }
        return false
    }

    /** The app was closed while a reply was on its way: go back to it. */
    private fun resumePending() {
        if (resumed) return
        resumed = true
        val cid = pendingStore.getString("cid", null) ?: return
        val asked = pendingStore.getString("asked", null) ?: return
        if (System.currentTimeMillis() - pendingStore.getLong("at", 0) > 600_000 || state.sending) return
        stopped = false
        state = state.copy(
            activeId = cid, title = "Chat", sending = true,
            messages = listOf(ChatMessage(role = "user", content = asked), ChatMessage(role = "assistant", content = "")),
        )
        viewModelScope.launch {
            val found = recover(cid, asked, emptySet())
            state = state.copy(sending = false)
            if (!found && state.activeId == cid) {
                pendingStore.edit().clear().apply()
                openConversation(cid)
            }
        }
    }

    private fun updateLast(change: (ChatMessage) -> ChatMessage) {
        val list = state.messages
        if (list.isEmpty()) return
        state = state.copy(messages = list.dropLast(1) + change(list.last()))
    }

    private fun sendInternal(
        text: String,
        viaVoice: Boolean,
        attachment: Attachment? = null,
        replaceFrom: String? = null,
    ) {
        val msg = text.trim()
        if (msg.isEmpty() || state.sending) return
        voice.stopSpeaking()
        stopped = false
        val asked = if (attachment == null) msg else "$msg\n\uD83D\uDCCE ${attachment.name}"
        viewModelScope.launch {
            state = state.copy(
                messages = state.messages +
                    ChatMessage(role = "user", content = asked) +
                    ChatMessage(role = "assistant", content = ""),
                sending = true,
                error = null,
            )
            // Speak as the words arrive instead of waiting for the whole reply.
            val speakIt = state.speakReplies && !MediaMemory.isAsk(msg)
            if (speakIt) voice.beginSpeech()
            val known = state.messages.map { it.id }.toSet()
            var finalText = ""
            try {
                val zone = ZoneId.systemDefault()
                val now = ZonedDateTime.now(zone).format(DateTimeFormatter.ISO_OFFSET_DATE_TIME)
                backend.chatStream(state.activeId, msg, now, zone.id, attachment, replaceFrom).collect { ev ->
                    when (ev) {
                        is ChatEvent.Meta -> {
                            state = state.copy(activeId = ev.conversationId, title = ev.title)
                            Projects.bind(getApplication<Application>(), ev.conversationId)
                            pendingStore.edit().putString("cid", ev.conversationId).putString("asked", asked)
                                .putLong("at", System.currentTimeMillis()).apply()
                        }
                        is ChatEvent.Thought -> updateLast { it.copy(thoughts = it.thoughts + ev.text) }
                        is ChatEvent.Delta -> {
                            updateLast { it.copy(content = it.content + ev.text) }
                            if (speakIt) voice.speakMore(ev.text)
                        }
                        is ChatEvent.Action -> {
                            updateLast { it.copy(actions = it.actions + ev.item) }
                            runAction(ev.item)
                        }
                        is ChatEvent.Done -> {
                            finalText = ev.message.content
                            updateLast { it.copy(id = ev.message.id, content = ev.message.content) }
                            pendingStore.edit().clear().apply()
                            if (ev.message.id.isNotEmpty()) suggestAfter(msg, ev.message)
                            if (speakIt) voice.endSpeech(ev.message.content)
                        }
                        is ChatEvent.Failure -> throw ApiException(500, ev.detail)
                    }
                }
                state = state.copy(sending = false)
                loadConversations()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                // The server carries on after a dropped connection, so wait for what it saves.
                val cid = state.activeId
                if (!stopped && replaceFrom == null && cid != null && e is ApiException && e.code == 0) {
                    if (speakIt) voice.stopSpeaking()
                    state = state.copy(error = "Connection dropped. Fetching the reply\u2026")
                    if (recover(cid, asked, known)) return@launch
                    state = state.copy(error = null)
                }
                val last = state.messages.lastOrNull()
                val messages = if (last != null && last.role == "assistant" && last.content.isEmpty() && last.actions.isEmpty()) {
                    state.messages.dropLast(1)
                } else {
                    state.messages
                }
                state = state.copy(messages = messages, sending = false)
                if (speakIt) voice.stopSpeaking()
                if (!stopped) handleError(e)
            }
        }
    }

    // ---- actions: they run as soon as Alfred decides ----

    private fun setActionStatus(id: String, status: String) {
        state = state.copy(
            messages = state.messages.map { m ->
                if (m.actions.any { it.id == id }) {
                    m.copy(actions = m.actions.map { if (it.id == id) it.copy(status = status) else it })
                } else {
                    m
                }
            },
        )
    }

    private fun missingPermissions(item: ActionItem): List<String> {
        val ctx = getApplication<Application>()
        return ActionExecutor.requiredPermissions(item.name, item.args)
            .filter { ctx.checkSelfPermission(it) != PackageManager.PERMISSION_GRANTED }
            .distinct()
    }

    private fun runAction(item: ActionItem) {
        if (!startedActions.add(item.id)) return
        setActionStatus(item.id, "running")
        val missing = missingPermissions(item)
        if (missing.isNotEmpty()) {
            awaitingPermission[item.id] = item
            state = state.copy(pendingPermissions = (state.pendingPermissions + missing).distinct())
            return
        }
        execute(item)
    }

    private fun execute(item: ActionItem) {
        viewModelScope.launch {
            val problem = try {
                ActionExecutor.run(getApplication<Application>(), item.name, item.args)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                e.message ?: "The action failed."
            }
            finishAction(item, problem)
        }
    }

    private fun finishAction(item: ActionItem, problem: String?) {
        val status = if (problem == null) "done" else "failed"
        setActionStatus(item.id, status)
        if (problem != null) state = state.copy(actionNotes = state.actionNotes + (item.id to problem))
        viewModelScope.launch {
            try {
                backend.decide(item.id, status)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                // The action itself already ran or failed on the phone; the audit record is best effort.
            }
        }
    }

    /** Called by the UI after the user answered the permission dialog. */
    fun onPermissionsResult() {
        state = state.copy(pendingPermissions = emptyList())
        val items = awaitingPermission.values.toList()
        awaitingPermission.clear()
        items.forEach { item ->
            if (missingPermissions(item).isEmpty()) {
                execute(item)
            } else {
                finishAction(item, "I need that permission to do this. You can allow it in Android settings.")
            }
        }
    }

    // ---- profile and voice ----

    fun saveProfile(profile: BotProfile) {
        viewModelScope.launch {
            try {
                val saved = backend.saveProfile(profile)
                state = state.copy(profile = saved, error = null)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                handleError(e)
            }
        }
    }

    fun toggleMic() {
        if (state.sending) return
        if (state.listening) voice.stopListening() else voice.startListening()
    }

    fun onMicDenied() {
        state = state.copy(error = "Microphone permission is needed for voice.")
    }

    fun setSpeakReplies(on: Boolean) {
        state = state.copy(speakReplies = on)
        if (!on) voice.stopSpeaking()
        viewModelScope.launch(Dispatchers.IO) { store.setFlag("speak", on) }
    }

    private fun handleError(e: Exception) {
        if (e is ApiException && e.code == 401) {
            signOut("Session expired. Please sign in again.")
        } else {
            state = state.copy(error = e.message ?: "Something went wrong")
        }
    }
}
