p = 'backend/tests/test_api.py'
s = open(p, encoding='utf-8').read()
old = '''    assert "web_search" not in tool_names()
    assert FakeProvider.last_handler is None
'''
assert s.count(old) == 1
new = '''    assert "web_search" not in tool_names()
    assert FakeProvider.last_handler is not None  # past chats are still searchable
'''
open(p, 'w', encoding='utf-8').write(s.replace(old, new))
