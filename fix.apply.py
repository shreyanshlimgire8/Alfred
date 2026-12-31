p = 'android/app/src/main/java/com/alfred/app/voice/HandsFree.kt'
s = open(p, encoding='utf-8').read()
old = '                        is ChatEvent.Action -> actions.add(ev.item)\n'
assert s.count(old) == 1
open(p, 'w', encoding='utf-8').write(s.replace(old, '                        is ChatEvent.Thought -> Unit\n' + old))
