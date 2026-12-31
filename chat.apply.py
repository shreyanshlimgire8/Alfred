import re

A = 'android/app/src/main/java/com/alfred/app/'


def sub(p, old, new):
    s = open(p, encoding='utf-8').read()
    assert s.count(old) == 1, (p, old, s.count(old))
    open(p, 'w', encoding='utf-8').write(s.replace(old, new))


def need(p, name):
    s = open(p, encoding='utf-8').read()
    if f'import {name}\n' not in s:
        open(p, 'w', encoding='utf-8').write(s.replace('\nimport ', f'\nimport {name}\nimport ', 1))


# ---- server
p = 'backend/app/ai/base.py'
sub(p, '@dataclass\nclass ToolCall:', '@dataclass\nclass Thought:\n    """A summary of the model\'s reasoning, shown while it works."""\n\n    text: str\n\n\n@dataclass\nclass ToolCall:')
p = 'backend/app/ai/gemini.py'
s = open(p).read()
s, n = re.subn(r'^from \.base import', 'from .base import Thought\nfrom .base import', s, count=1, flags=re.M)
assert n == 1
open(p, 'w').write(s)
sub(p, '''                                if part.get("thought"):
                                    continue
''', '''                                if part.get("thought"):
                                    if part.get("text"):
                                        yield Thought(part["text"])
                                    continue
''')
sub(p, '''                ":streamGenerateContent?alt=sse"
            )
''', '''                ":streamGenerateContent?alt=sse"
            )
            body = payload
            if model.startswith(("gemini-2.5", "gemini-3")):
                config = payload.get("generationConfig", {})
                thinking = {**config.get("thinkingConfig", {}), "includeThoughts": True}
                body = {**payload, "generationConfig": {**config, "thinkingConfig": thinking}}
''')
sub(p, '"POST", url, json=payload,', '"POST", url, json=body,')

p = 'backend/app/main.py'
sub(p, 'from .auth import AuthedUser, current_user\n', 'from .ai.base import Thought\nfrom .auth import AuthedUser, current_user\n')
sub(p, 'import asyncio\n', 'import asyncio\nimport anyio\n')
sub(p, '_chat_events(req, settings, store, conv, history, profile, received, cut),', '_detached(_chat_events(req, settings, store, conv, history, profile, received, cut)),')
sub(p, 'async def _chat_events(', '''async def _detached(events):
    """Finishes and saves the reply even if the phone disconnects halfway."""
    queue: asyncio.Queue = asyncio.Queue()

    async def run():
        try:
            async for event in events:
                queue.put_nowait(event)
        finally:
            queue.put_nowait(None)

    task = asyncio.create_task(run())
    try:
        while (event := await queue.get()) is not None:
            yield event
    finally:
        if not task.done():
            with anyio.CancelScope(shield=True):
                await task


async def _chat_events(''')
sub(p, '''            elif isinstance(ev, Status):
''', '''            elif isinstance(ev, Thought):
                yield sse("thought", {"text": ev.text})
            elif isinstance(ev, Status):
''')

open('backend/app/chat_reply.py', 'a').write('''

SUGGEST_PROMPT = (
    "Given one exchange between a user and an assistant, write 3 short follow-up messages this user is likely "
    "to send next. Each must be specific to what was just said, written as the user would type it, in the "
    "user's language, at most 7 words. Answer with a JSON array of 3 strings."
)


class SuggestIn(BaseModel):
    question: str = Field(max_length=4000)
    answer: str = Field(max_length=8000)


@router.post("/suggest")
async def suggest(
    body: SuggestIn,
    user: AuthedUser = Depends(current_user),
    settings: Settings = Depends(get_settings),
):
    try:
        text = await get_provider(settings).generate(
            [{"text": f"USER: {body.question}\\nASSISTANT: {body.answer}"}], SUGGEST_PROMPT,
            json_mode=True, max_tokens=800,
        )
        ideas = json.loads(text)
        return {"suggestions": [i.strip()[:60] for i in ideas if isinstance(i, str) and i.strip()][:3]}
    except (ProviderError, ValueError, TypeError):
        return {"suggestions": []}
''')

# ---- app data
p = A + 'Data.kt'
sub(p, '''    val actions: List<ActionItem> = emptyList(),
)''', '''    val actions: List<ActionItem> = emptyList(),
    val thoughts: String = "",
    val suggestions: List<String> = emptyList(),
)''')
sub(p, '    data class Delta(val text: String) : ChatEvent\n', '    data class Delta(val text: String) : ChatEvent\n    data class Thought(val text: String) : ChatEvent\n')
sub(p, r'''            "delta" -> ChatEvent.Delta(''', r'''            "thought" -> ChatEvent.Thought(o["text"]?.jsonPrimitive?.contentOrNull ?: "")
            "status" -> ChatEvent.Thought((o["text"]?.jsonPrimitive?.contentOrNull ?: "") + "\n")
            "delta" -> ChatEvent.Delta(''')
sub(p, '''        .callTimeout(0, TimeUnit.SECONDS)
        .readTimeout(60, TimeUnit.SECONDS)''', '''        .callTimeout(0, TimeUnit.SECONDS)
        .readTimeout(180, TimeUnit.SECONDS)''')
sub(p, '    @Volatile private var streaming', '''    /** Follow-up questions written for this exchange. */
    suspend fun suggest(question: String, answer: String): List<String> {
        val body = buildJsonObject {
            put("question", question.take(4000))
            put("answer", answer.take(8000))
        }.toString()
        return call("/suggest", "POST", body) { text ->
            Http.json.parseToJsonElement(text).jsonObject["suggestions"]?.jsonArray?.map { it.jsonPrimitive.content }.orEmpty()
        }
    }

    @Volatile private var streaming''')
for name in ('jsonArray', 'jsonObject', 'jsonPrimitive', 'buildJsonObject', 'put'):
    need(p, 'kotlinx.serialization.json.' + name)

# ---- view model
p = A + 'AlfredViewModel.kt'
need(p, 'kotlinx.coroutines.delay')
sub(p, '            var finalText = ""\n', '            val known = state.messages.map { it.id }.toSet()\n            var finalText = ""\n')
sub(p, '''                        is ChatEvent.Meta -> state = state.copy(activeId = ev.conversationId, title = ev.title)
''', '''                        is ChatEvent.Meta -> {
                            state = state.copy(activeId = ev.conversationId, title = ev.title)
                            pendingStore.edit().putString("cid", ev.conversationId).putString("asked", asked)
                                .putLong("at", System.currentTimeMillis()).apply()
                        }
                        is ChatEvent.Thought -> updateLast { it.copy(thoughts = it.thoughts + ev.text) }
''')
sub(p, '''                            updateLast { it.copy(id = ev.message.id, content = ev.message.content) }
''', '''                            updateLast { it.copy(id = ev.message.id, content = ev.message.content) }
                            pendingStore.edit().clear().apply()
                            if (ev.message.id.isNotEmpty()) suggestAfter(msg, ev.message)
''')
sub(p, '''                val last = state.messages.lastOrNull()\n''', '''                // The server carries on after a dropped connection, so wait for what it saves.
                val cid = state.activeId
                if (!stopped && replaceFrom == null && cid != null && e is ApiException && e.code == 0) {
                    if (speakIt) voice.stopSpeaking()
                    state = state.copy(error = "Connection dropped. Fetching the reply\\u2026")
                    if (recover(cid, asked, known)) return@launch
                    state = state.copy(error = null)
                }
                val last = state.messages.lastOrNull()\n''')
sub(p, '    private fun loadAccountData() {\n', '    private fun loadAccountData() {\n        resumePending()\n')
sub(p, '    private fun updateLast(', '''    private val pendingStore get() = getApplication<Application>().getSharedPreferences("alfred_pending", 0)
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

    private fun updateLast(''')

# ---- chat screen
p = A + 'ChatScreen.kt'
sub(p, '''        if (mine) {\n            Box(''', '''        if (!mine && m.thoughts.isNotEmpty()) Thoughts(m.thoughts, live = writing && m.content.isEmpty())\n        if (mine) {\n            Box(''')
sub(p, '} else if (m.content.isEmpty() && m.actions.isEmpty()) {', '} else if (m.content.isEmpty() && m.actions.isEmpty() && m.thoughts.isEmpty()) {')
s = open(p, encoding='utf-8').read()
i = s.index('        if (!mine && latest && m.content.length > 60) {')
j = s.index('@Composable\nprivate fun Act(')
s = s[:i] + '        if (!mine && latest) FollowUps(m.suggestions) { actions.send(it) }\n    }\n}\n\n' + s[j:]
i = s.index('                DropdownMenu(expanded = adding')
j = s.index('            }\n            Box(Modifier.weight(1f).padding(start = 8.dp))')
s = s[:i] + '''                if (adding) {
                    AttachSheet(
                        onDismiss = { adding = false }, camera = actions.camera,
                        photos = { pick("image/*") }, files = { pick("*/*") },
                        talk = actions.talk, guide = { onText("Show me how to ") },
                    )
                }
''' + s[j:]
open(p, 'w', encoding='utf-8').write(s)
