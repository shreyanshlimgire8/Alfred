package com.averin.app

import android.app.Application
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.launch

data class UiState(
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
)

class AverinViewModel(app: Application) : AndroidViewModel(app) {
    private val store = SessionStore(app)
    private val auth = AuthRepository(store)
    private val backend = BackendRepository(auth, store)

    var state by mutableStateOf(initialState())
        private set

    private fun initialState(): UiState {
        val server = store.loadServer()
        return UiState(server = server, session = if (server != null) store.load() else null)
    }

    init {
        if (state.session != null) loadAccountData()
    }

    // ---- server setup ----

    fun connect(input: String) {
        viewModelScope.launch {
            state = state.copy(setupBusy = true, setupMessage = null)
            try {
                val cfg = ServerSetup.fetch(input)
                store.saveServer(cfg)
                state = state.copy(server = cfg, setupBusy = false)
            } catch (e: Exception) {
                state = state.copy(setupBusy = false, setupMessage = e.message ?: "Could not connect")
            }
        }
    }

    fun changeServer() {
        store.clearServer()
        state = UiState()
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
            } catch (e: Exception) {
                state = state.copy(authBusy = false, authMessage = e.message ?: "Something went wrong")
            }
        }
    }

    fun signOut(message: String? = null) {
        store.clear()
        state = UiState(server = state.server, authMessage = message)
    }

    // ---- data ----

    private fun loadAccountData() {
        loadConversations()
        viewModelScope.launch {
            try {
                state = state.copy(profile = backend.profile())
            } catch (e: Exception) {
                handleError(e)
            }
        }
    }

    fun loadConversations() {
        viewModelScope.launch {
            try {
                state = state.copy(conversations = backend.conversations())
            } catch (e: Exception) {
                handleError(e)
            }
        }
    }

    fun openConversation(id: String) {
        viewModelScope.launch {
            val title = state.conversations.firstOrNull { it.id == id }?.title ?: "Chat"
            try {
                val msgs = backend.messages(id)
                state = state.copy(activeId = id, title = title, messages = msgs, error = null)
            } catch (e: Exception) {
                handleError(e)
            }
        }
    }

    fun newChat() {
        state = state.copy(activeId = null, title = "New chat", messages = emptyList(), error = null)
    }

    fun send(text: String) {
        val msg = text.trim()
        if (msg.isEmpty() || state.sending) return
        viewModelScope.launch {
            state = state.copy(
                messages = state.messages + ChatMessage(role = "user", content = msg),
                sending = true,
                error = null,
            )
            try {
                val r = backend.chat(state.activeId, msg)
                state = state.copy(
                    activeId = r.conversationId,
                    title = r.title,
                    messages = state.messages + r.message,
                    sending = false,
                )
                loadConversations()
            } catch (e: Exception) {
                state = state.copy(sending = false)
                handleError(e)
            }
        }
    }

    fun saveProfile(profile: BotProfile) {
        viewModelScope.launch {
            try {
                state = state.copy(profile = backend.saveProfile(profile), error = null)
            } catch (e: Exception) {
                handleError(e)
            }
        }
    }

    private fun handleError(e: Exception) {
        if (e is ApiException && e.code == 401) {
            signOut("Session expired. Please sign in again.")
        } else {
            state = state.copy(error = e.message ?: "Something went wrong")
        }
    }
}
