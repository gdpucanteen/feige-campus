import json, io, sys
sys.stdout = io.TextIOWrapper(sys.stdout.buffer, encoding='utf-8')
d = json.load(open(r'packages/i18n/src/locales/zh-CN/mini.json', encoding='utf-8'))
t = d['mini'].get('tpl', {})
keys = ['poll-requires-p1-p2-options','poll-options-must-be-unique','party-time-required','party-time-must-be-future','party-location-required','party-location-too-long','party-capacity-range','question','party']
for k in keys:
    print(k, '=>', t.get(k, 'MISSING'))
