A = 'android/app/src/main/java/com/alfred/app/'


def sub(p, old, new):
    s = open(p, encoding='utf-8').read()
    assert s.count(old) == 1, (p, old, s.count(old))
    open(p, 'w', encoding='utf-8').write(s.replace(old, new))


sub(A + 'Voice.kt', 'AccurateListener(context, onText, onListeningChanged, onProblem)',
    'AccurateListener(context, onText, onListeningChanged, onProblem, onPartialText)')
sub(A + 'Data.kt', '''        val response = try {
            Http.streamClient.newCall(request).also { streaming = it }.execute()
        } catch (e: IOException) {
            throw ApiException(0, "Network problem. Check your connection and try again.")
        }
''', '''        // Switching between mobile networks leaves a few seconds with none: wait and send then.
        var opened: okhttp3.Response? = null
        var attempt = 0
        while (opened == null) {
            try {
                opened = Http.streamClient.newCall(request).also { streaming = it }.execute()
            } catch (e: IOException) {
                // Only retried when it never left the phone, so nothing is ever done twice.
                val neverSent = e is java.net.UnknownHostException || e is java.net.ConnectException
                if (!neverSent) throw ApiException(0, "Network problem. Check your connection and try again.")
                if (++attempt > 10) throw ApiException(-1, "No network. Your message was not sent.")
                kotlinx.coroutines.delay(1500)
            }
        }
        val response = opened!!
''')
sub(A + 'ChatExtras.kt', 'takeLast(3)', 'takeLast(8)')
sub('backend/app/ai/gemini.py', 'yield Status("Searching the web...")', '''query = str(args.get("query", "")).strip()[:80]
                        yield Status(f"Searching the web for: {query}" if query else "Searching the web...")''')
sub('backend/tests/test_gemini.py', '[Status("Searching the web..."), TextDelta("It is 28', '[Status(events[0].text), TextDelta("It is 28')
sub('backend/app/main.py', '        search_on = bool(settings.tavily_api_key)\n        system_prompt', '''        if file:\n            yield sse("status", {"text": f"Reading {file.name}"})\n        search_on = bool(settings.tavily_api_key)\n        system_prompt''')
