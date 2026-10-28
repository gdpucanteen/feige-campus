import json
d = json.load(open(r'packages/i18n/src/locales/zh-CN/mini.json', encoding='utf-8'))
def find(obj, path=''):
    if isinstance(obj, dict):
        for k, v in obj.items():
            np = f'{path}.{k}' if path else k
            if k in ('misc',) and isinstance(v, dict):
                print(np, '=', json.dumps(v, ensure_ascii=False))
            find(v, np)
find(d)
