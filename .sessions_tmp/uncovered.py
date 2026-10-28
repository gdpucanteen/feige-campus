import json, sys, os, collections

path = r'apps\mini-program\coverage\coverage-final.json'
data = json.load(open(path, encoding='utf-8'))

want = [
    'pages-trade/secondhand-order/index.vue',
    'pages/chat/index.vue',
    'pages-trade/errand-order/index.vue',
    'pages/feed/index.vue',
    'pages/publish/index.vue',
]

def load_src(p):
    pp = os.path.join(r'C:\Users\Admin\Desktop\feige-campus\apps\mini-program', p)
    return open(pp, encoding='utf-8').read().splitlines()

for file, v in data.items():
    low = file.replace('\\','/')
    if '/src/v2/' not in low: continue
    rel = low.split('/src/v2/')[-1]
    if not any(rel == w or rel.endswith('/'+w) for w in want): continue
    # uncovered statements
    sm = v['statementMap']; s = v['s']
    unc_lines = collections.OrderedDict()
    for sid, cnt in s.items():
        if cnt == 0:
            ln = sm[sid]['start']['line']
            unc_lines.setdefault(ln, 0)
            unc_lines[ln] += 1
    # uncovered branches
    b = v['b']; bm = v['branchMap']
    unc_br = collections.OrderedDict()
    for bid, counts in b.items():
        for i,c in enumerate(counts):
            if c == 0:
                loc = bm[bid]['locations'][i]['start']
                ln = loc.get('line') or bm[bid].get('line') or bm[bid]['loc']['start']['line']
                unc_br.setdefault(ln, []).append(bm[bid].get('type','?'))
    src = load_src('src/v2/'+rel)
    print(f'\n===== {rel} =====')
    all_lines = sorted(set(list(unc_lines.keys()) + list(unc_br.keys())))
    for ln in all_lines:
        code = src[ln-1].strip() if ln-1 < len(src) else '?'
        marks = []
        if ln in unc_lines: marks.append(f"S{unc_lines[ln]}")
        if ln in unc_br: marks.append("B")
        print(f'  L{ln:4d} [{"+".join(marks)}] {code[:110]}')
