import json, io, sys
sys.stdout = io.TextIOWrapper(sys.stdout.buffer, encoding='utf-8')
d = json.load(open(r'packages/i18n/src/locales/zh-CN/mini.json', encoding='utf-8'))
t = d['mini'].get('tpl', {})
for k in ['a-note-is-required-to-repost','reposted-to-your-profile','already-reposted-this-content','repost-failed-please-try-again','for-you','hot','campus']:
    print(k, '=>', t.get(k, 'MISSING'))
