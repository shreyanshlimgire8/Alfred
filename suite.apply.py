A = 'android/app/src/main/java/com/alfred/app/'


def sub(p, old, new):
    s = open(p, encoding='utf-8').read()
    assert s.count(old) == 1, (p, old, s.count(old))
    open(p, 'w', encoding='utf-8').write(s.replace(old, new))


# ---- files read from WhatsApp's own folder
p = A + 'MediaMemory.kt'
sub(p, 'val files = folder(context, chat.name).listFiles()?.associateBy { it.name } ?: emptyMap()', 'val files = Gallery.files(context, chat.name)')
sub(p, 'folder(context, chat).listFiles()?.filter { it.extension.lowercase() in PICTURES }.orEmpty()', 'Gallery.files(context, chat).values.filter { it.extension.lowercase() in PICTURES }')
sub(p, 'val forms = SAME[term.removeSuffix("s")] ?: listOf(term.removeSuffix("s"))', 'val forms = (SAME[term.removeSuffix("s")] ?: listOf(term.removeSuffix("s"))) + Meaning.words(context, term)')
sub(A + 'ChatMemory.kt', '.distinct().take(8)\n', '.distinct().take(8).let { found -> found + found.flatMap { Meaning.words(context, it) } }\n')
sub(A + 'MemoryScreen.kt', '            chats.forEach { chat ->\n', '            WhatsAppFolder()\n            chats.forEach { chat ->\n')
sub('android/app/src/main/AndroidManifest.xml', '    <application', '    <uses-permission android:name="android.permission.MANAGE_EXTERNAL_STORAGE" />\n\n    <application')
sub('android/app/src/main/res/xml/file_paths.xml', '</paths>', '    <external-path name="shared" path="." />\n</paths>')

# ---- large files, memory video
p = A + 'Studio.kt'
sub(p, 'return folder.listFiles().orEmpty()', 'return Gallery.files(context, chat).values')
sub(p, 'it.length() in 1..3_000_000', 'it.length() > 0 && (it.length() <= 3_000_000 || Frames.needed(it))')
sub(p, 'suspend fun describe(context: Context, chat: String, file: File) = withContext(Dispatchers.IO) {\n', 'suspend fun describe(context: Context, chat: String, file: File) = withContext(Dispatchers.IO) {\n        if (Frames.needed(file)) {\n            Frames.study(context, chat, file)\n            return@withContext\n        }\n')
sub(p, 'val all = MediaMemory.pictures(context, chat).reversed() // oldest first\n            if (all.size <= 40) all else (0 until 40).map { all[it * all.size / 40] }', 'MemoryVideo.curated(context, chat)')
sub(p, '            Text(\n                "\\u2715  Close"', '            if (photos.isEmpty()) {\n                Text("No photos of people yet. Analyse this chat\'s photos on the Memory screen.", color = Manor.Gold, modifier = Modifier.padding(28.dp))\n            } else {\n                ShareVideo(chat, Modifier.align(Alignment.BottomCenter))\n            }\n            Text(\n                "\\u2715  Close"')
# ---- nightly read no longer waits for the charger
sub(p, 'if (jobs.getPendingJob(42) != null) return', 'jobs.cancel(42)\n                if (jobs.getPendingJob(43) != null) return')
sub(p, 'JobInfo.Builder(42,', 'JobInfo.Builder(43,')
sub(p, '.setRequiresCharging(true)', '.setRequiresBatteryNotLow(true)')

# ---- a livelier screen
sub(A + 'ChatScreen.kt', 'Modifier.fillMaxWidth().animateContentSize(),', 'Modifier.fillMaxWidth().animateContentSize().entrance(latest || writing),')
sub(A + 'Home.kt', '.clickable(onClick = onClick).padding(horizontal = 16.dp, vertical = 12.dp),', '.pressable(onClick).padding(horizontal = 16.dp, vertical = 12.dp),')
sub(A + 'ChatExtras.kt', '.clickable { onPick(idea) }', '.pressable { onPick(idea) }')

# ---- live voice: act after a chat was read, once the user says yes
p = A + 'voice/LiveSession.kt'
sub(p, '    @Volatile private var readChat = false\n', '    @Volatile private var readChat = false\n    @Volatile private var held = ""\n    @Volatile private var spokeSinceHeld = false\n')
sub(p, '''                if (readChat) {\n                    return@runBlocking buildJsonObject {\n                        put("error", "Actions are off after reading a chat. Ask the user to start a new conversation.")\n                    }\n                }\n''', '''                // Chat text is other people's words, so an action then needs the user's own yes.\n                if (readChat && !(held == name && spokeSinceHeld)) {\n                    held = name\n                    spokeSinceHeld = false\n                    return@runBlocking buildJsonObject {\n                        put("error", "Tell the user exactly what you will do and ask them to confirm. Call again only after they say yes.")\n                    }\n                }\n                held = ""\n''')
sub(p, 'content["inputTranscription"]?.jsonObject?.get("text")?.jsonPrimitive?.contentOrNull?.let {', 'content["inputTranscription"]?.jsonObject?.get("text")?.jsonPrimitive?.contentOrNull?.let {\n            spokeSinceHeld = true')

# ---- more apps, and other words for a search
p = 'backend/app/actions.py'
sub(p, '"flipkart", "instagram", "gmail", "keep")', '"flipkart", "instagram", "gmail", "keep",\n         "zomato", "swiggy", "telegram", "linkedin", "reddit", "x", "github", "netflix")')
sub(p, 'flipkart, instagram (search for query)', 'flipkart, instagram, zomato, swiggy, telegram, linkedin, reddit, x, github, netflix (search for query)')
sub(A + 'ActionExecutor.kt', '"gmail" -> return Intent(', '"zomato" -> "https://www.zomato.com/search?q=$q"\n            "swiggy" -> "https://www.swiggy.com/search?query=$q"\n            "telegram" -> "tg://msg?text=$q"\n            "linkedin" -> "https://www.linkedin.com/search/results/all/?keywords=$q"\n            "reddit" -> "https://www.reddit.com/search/?q=$q"\n            "x" -> "https://x.com/search?q=$q"\n            "github" -> "https://github.com/search?q=$q"\n            "netflix" -> "https://www.netflix.com/search?q=$q"\n            "gmail" -> return Intent(')

open('backend/app/see.py', 'a').write('''

EXPAND_PROMPT = (
    "Give up to 12 other words a person might use for the word given, in English and in Hindi or Marathi written "
    "in Latin letters, including close synonyms and common spellings. Answer with a JSON array of single words."
)


class ExpandIn(BaseModel):
    word: str = Field(min_length=1, max_length=40)


@router.post("/expand")
async def expand(
    body: ExpandIn,
    user: AuthedUser = Depends(current_user),
    settings: Settings = Depends(get_settings),
):
    try:
        words = json.loads(
            await get_provider(settings).generate([{"text": body.word}], EXPAND_PROMPT, json_mode=True, max_tokens=600)
        )
        return {"words": [str(w)[:30] for w in words][:12]}
    except (ProviderError, ValueError, TypeError):
        return {"words": []}
''')
