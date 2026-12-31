A = 'android/app/src/main/java/com/alfred/app/'


def sub(p, old, new):
    s = open(p, encoding='utf-8').read()
    assert s.count(old) == 1, (p, old, s.count(old))
    open(p, 'w', encoding='utf-8').write(s.replace(old, new))


sub(A + 'PhoneContext.kt', 'return parts.joinToString("\\n\\n").take(MAX_CHARS) to untrusted', '''val phone = parts.joinToString("\\n\\n").take(MAX_CHARS)
        // Imported chats hold other people's words, so a question that uses them may not run actions.
        val memory = ChatMemory.context(context, message)
        return listOf(phone, memory).filter { it.isNotEmpty() }.joinToString("\\n\\n") to (untrusted || memory.isNotEmpty())''')
sub('backend/app/hints.py', 'headers.get("x-alfred-phone", ""))[:2000]', 'headers.get("x-alfred-phone", ""))[:6000]')
p = A + 'ChatScreen.kt'
sub(p, '    var editing by remember(view.activeId)', '    var memory by rememberSaveable { mutableStateOf(false) }\n    if (memory) MemoryScreen { memory = false }\n    var editing by remember(view.activeId)')
sub(p, '                SearchBox(search) { search = it }\n', '                DrawerItem("Memory", Icons24.SEARCH) { close { memory = true } }\n                SearchBox(search) { search = it }\n')
