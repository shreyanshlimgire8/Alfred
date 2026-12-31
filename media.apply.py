A = 'android/app/src/main/java/com/alfred/app/'


def sub(p, old, new):
    s = open(p, encoding='utf-8').read()
    assert s.count(old) == 1, (p, old, s.count(old))
    open(p, 'w', encoding='utf-8').write(s.replace(old, new))


sub('android/app/src/main/AndroidManifest.xml', '    </application>', '''        <provider
            android:name="androidx.core.content.FileProvider"
            android:authorities="${applicationId}.files"
            android:exported="false"
            android:grantUriPermissions="true">
            <meta-data
                android:name="android.support.FILE_PROVIDER_PATHS"
                android:resource="@xml/file_paths" />
        </provider>
    </application>''')

p = A + 'Data.kt'
sub(p, 'InstantCommands.reply(message) else null', '''InstantCommands.reply(message) ?: ChatMemory.app?.let { MediaMemory.reply(it, message) }\n        else null''')

p = A + 'Markdown.kt'
sub(p, 'is Block.Table -> Table(block.rows)\n', 'is Block.Table -> Table(block.rows)\n                    is Block.Media -> MediaTile(block.path, block.label)\n')
sub(p, 'data class Table(val rows: List<List<String>>) : Block\n', 'data class Table(val rows: List<List<String>>) : Block\n    data class Media(val path: String, val label: String) : Block\n')
sub(p, '            heading != null -> {', '''            trimmed.startsWith("[[media:") && trimmed.endsWith("]]") -> {\n                flush()\n                val inside = trimmed.removePrefix("[[media:").removeSuffix("]]")\n                out.add(Block.Media(inside.substringBeforeLast('|'), inside.substringAfterLast('|')))\n            }\n            heading != null -> {''')

p = A + 'ChatMemory.kt'
sub(p, '    fun delete(context: Context, name: String) {\n', '    fun delete(context: Context, name: String) {\n        MediaMemory.forget(context, name)\n')
sub(p, '        val db = db(context)\n        val ids', '        val notes = MediaMemory.notes(context, chat.name)\n        val db = db(context)\n        val ids')
sub(p, 'tidy(it.getString(3))', 'tidy(MediaMemory.annotate(it.getString(3), notes))')

p = A + 'MemoryScreen.kt'
sub(p, 'ActivityResultContracts.OpenDocument()) { uri ->', 'ActivityResultContracts.OpenMultipleDocuments()) { uris ->')
sub(p, 'if (uri != null) {', 'if (uris.isNotEmpty()) {')
sub(p, 'ChatMemory.import(context, uri)', 'MediaMemory.importAll(context, uris)')
sub(p, 'color = Manor.Muted, fontSize = 12.sp)\n', 'color = Manor.Muted, fontSize = 12.sp)\n                        MediaButtons(chat.name)\n')
s = open(p, encoding='utf-8').read()
s = s.replace('picker.launch(arrayOf("text/plain", "application/zip", "*/*"))', 'picker.launch(arrayOf("*/*"))')
open(p, 'w', encoding='utf-8').write(s)
