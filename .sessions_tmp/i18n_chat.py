import json, io, sys
sys.stdout = io.TextIOWrapper(sys.stdout.buffer, encoding='utf-8')
d = json.load(open(r'packages/i18n/src/locales/zh-CN/mini.json', encoding='utf-8'))
ch = d['mini'].get('chat', {})
print(json.dumps(ch, ensure_ascii=False, indent=1))
