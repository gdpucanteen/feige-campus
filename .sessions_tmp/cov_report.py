import json, sys, os, collections

def load(path):
    with open(path, encoding='utf-8') as f:
        data = json.load(f)
    return data

def file_stats(v):
    # statements
    s = v.get('s', {}); stmt_t = len(s); stmt_c = sum(1 for x in s.values() if x > 0)
    f = v.get('f', {}); fn_t = len(f); fn_c = sum(1 for x in f.values() if x > 0)
    b = v.get('b', {}); br_t = sum(len(x) for x in b.values()); br_c = sum(1 for x in b.values() for y in x if y > 0)
    # lines: derive from statementMap
    sm = v.get('statementMap', {})
    line_total = set(); line_cov = set()
    for sid, cnt in s.items():
        ln = sm[sid]['start']['line']
        line_total.add(ln)
        if cnt > 0: line_cov.add(ln)
    return dict(stmt=(stmt_c,stmt_t), fn=(fn_c,fn_t), br=(br_c,br_t), line=(len(line_cov),len(line_total)))

def pct(c,t): return (100.0*c/t) if t else 100.0

for label, path in [
    ('MINI', r'apps\mini-program\coverage\coverage-final.json'),
    ('ADMIN', r'apps\admin\coverage\coverage-final.json'),
]:
    if not os.path.exists(path):
        print(label, 'NO COVERAGE FILE', path); continue
    data = load(path)
    agg = collections.Counter()
    for file, v in data.items():
        st = file_stats(v)
        for k,(c,t) in st.items():
            agg[k+'c'] += c; agg[k+'t'] += t
    print(f'=== {label} OVERALL ===')
    names = dict(line='lines', stmt='stmts', fn='funcs', br='branches')
    for k in ('line','stmt','fn','br'):
        c,t = agg[k+'c'], agg[k+'t']
        print(f'  {names[k]:9s} {pct(c,t):6.2f}%  ({c}/{t})')
    targets = sys.argv[1:] if len(sys.argv)>1 else []
    for file, v in data.items():
        low = file.replace('\\','/').lower()
        if any(t.lower() in low for t in targets):
            st = file_stats(v)
            short = low.split('/src/')[-1]
            print(f"  {short:58s} L{pct(*st['line']):6.1f} S{pct(*st['stmt']):6.1f} F{pct(*st['fn']):6.1f} B{pct(*st['br']):6.1f}")
