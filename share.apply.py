A = 'android/app/src/main/java/com/alfred/app/'


def sub(p, old, new):
    s = open(p, encoding='utf-8').read()
    assert s.count(old) == 1, (p, old, s.count(old))
    open(p, 'w', encoding='utf-8').write(s.replace(old, new))


filters = ''.join(f'''            <intent-filter>\n                <action android:name="android.intent.action.{action}" />\n                <category android:name="android.intent.category.DEFAULT" />\n                <data android:mimeType="*/*" />\n            </intent-filter>\n''' for action in ('SEND', 'SEND_MULTIPLE'))
sub('android/app/src/main/AndroidManifest.xml', '    </application>', '        <activity\n            android:name=".ImportActivity"\n            android:exported="true"\n            android:label="Alfred memory">\n' + filters + '        </activity>\n    </application>')

p = A + 'Suite.kt'
sub(p, 'return type == "mp4" || (type == "pdf" && file.length() > 3_000_000)', 'return type == "mp4" || ((type == "pdf" || type in SoundParts.TYPES) && file.length() > 3_000_000)')
sub(p, 'val pictures = of(file)\n        val note = if (pictures.isEmpty()) {', '''val audio = file.extension.lowercase() in SoundParts.TYPES\n        val pictures = if (audio) emptyList() else of(file)\n        val note = if (audio) {\n            SoundParts.notes(context, file).ifEmpty { "a recording that could not be read" }\n        } else if (pictures.isEmpty()) {''')
sub(p, 'what + ": " + (0 until notes.length()).joinToString("; ") { notes.getString(it) }', '''val said = if (file.extension.lowercase() == "mp4") SoundParts.notes(context, file) else ""\n            what + ": " + (0 until notes.length()).joinToString("; ") { notes.getString(it) } +\n                if (said.isEmpty()) "" else ". Said: $said"''')
