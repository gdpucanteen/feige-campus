import json, sys
d = json.load(open(r'packages/i18n/src/locales/zh-CN/mini.json', encoding='utf-8'))
print('TOP KEYS:', list(d.keys())[:30])
def find(obj, path=''):
    if isinstance(obj, dict):
        for k, v in obj.items():
            np = f'{path}.{k}' if path else k
            if k in ('errandUrge', 'errandRating'):
                print(np, '=', json.dumps(v, ensure_ascii=False))
            find(v, np)
find(d)
