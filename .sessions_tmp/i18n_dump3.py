import json
d = json.load(open(r'packages/i18n/src/locales/zh-CN/mini.json', encoding='utf-8'))
def walk(obj, path=''):
    if isinstance(obj, dict):
        for k, v in obj.items():
            np = f'{path}.{k}' if path else k
            if isinstance(v, str) and ('复制' in v or 'copy' in k.lower()):
                print(np, '=', v)
            walk(v, np)
walk(d)
