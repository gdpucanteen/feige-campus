import json, os, collections
d = json.load(open(r'apps\admin\coverage\coverage-final.json', encoding='utf-8'))
for file, v in d.items():
    low = file.replace('\\','/')
    if not low.endswith('page-editor-v3/index.vue'): continue
    sm = v['statementMap']; s = v['s']
    unc = collections.OrderedDict()
    for sid, cnt in s.items():
        if cnt == 0:
            ln = sm[sid]['start']['line']
            unc[ln] = unc.get(ln,0)+1
    src = open(r'apps\admin\src\v2\views\page-editor-v3\index.vue', encoding='utf-8').read().splitlines()
    print(f'total uncovered stmt lines: {len(unc)}')
    for ln, n in unc.items():
        code = src[ln-1].strip() if ln-1 < len(src) else '?'
        print(f'L{ln:4d} S{n} {code[:100]}')
