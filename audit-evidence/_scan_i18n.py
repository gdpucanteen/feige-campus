#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""Scan for unused i18n keys and unused lowcode/runtime exports."""
import json, re
from pathlib import Path

ROOT = Path(r"C:\Users\Admin\Desktop\feige-campus")
def read(p):
    try: return p.read_text(encoding="utf-8", errors="replace")
    except: return ""

# ── i18n keys: flatten zh-CN/*.json, grep each key tail in source ──
i18n_src = ROOT / "packages" / "i18n" / "src" / "locales" / "zh-CN"
all_keys = set()
for jf in i18n_src.glob("*.json"):
    j = json.loads(read(jf))
    # each file is { "<module>": { "<key>": "..." } }
    for module, kv in j.items():
        if isinstance(kv, dict):
            for k in kv.keys():
                all_keys.add(f"{module}.{k}")
print(f"[i18n] zh-CN flattened keys: {len(all_keys)}")

# Build source corpus: all .ts/.tsx/.vue under apps/*/src (excluding node_modules, dist, i18n package)
corpus_files = []
for app in ["mini-program", "admin"]:
    base = ROOT / "apps" / app / "src"
    for ext in ("*.ts", "*.tsx", "*.vue"):
        for f in base.rglob(ext):
            if "node_modules" in f.parts or "dist" in f.parts: continue
            if "__tests__" in f.parts: continue
            corpus_files.append(f)
# also packages/ui
ui_base = ROOT / "packages" / "ui"
if ui_base.exists():
    for ext in ("*.ts", "*.tsx", "*.vue"):
        for f in ui_base.rglob(ext):
            if "node_modules" in f.parts or "dist" in f.parts: continue
            corpus_files.append(f)

corpus_text = "\n".join(read(f) for f in corpus_files)
print(f"[i18n] corpus files: {len(corpus_files)}")

unused = []
for k in sorted(all_keys):
    # search for the leaf key (last segment) or the full dotted key
    leaf = k.split(".")[-1]
    # try full key in quotes (common usage: t('admin.menu.foo'))
    if re.search(rf"['\"]{re.escape(k)}['\"]", corpus_text):
        continue
    # also search for template literal usage: t(`admin.menu.${var}`) - skip
    unused.append(k)

print(f"[i18n] keys NOT found as quoted literals in source: {len(unused)}")
for u in unused[:60]:
    print(f"  - {u}")

# ── Lowcode component registry: list registered component types vs used ──
lowcode_render = ROOT / "apps" / "mini-program" / "src" / "v2" / "lowcode" / "render"
if lowcode_render.exists():
    # look for component registry file
    for f in lowcode_render.glob("*.ts"):
        if f.name.endswith(".spec.ts"): continue
        txt = read(f)
        # find componentType: 'xxx' registrations
        types = re.findall(r"componentType\s*:\s*['\"]([a-z0-9-]+)['\"]", txt)
        if types:
            print(f"\n[lowcode] registered types in {f.name}: {sorted(set(types))}")

# ── Backend: list @Scheduled jobs (unused? scheduled means always used) ──
srv = ROOT / "server-v2"
scheduled = []
for f in srv.rglob("*.java"):
    if "/target/" in f.as_posix() or "/test/" in f.as_posix(): continue
    txt = read(f)
    for m in re.finditer(r"@Scheduled\([^)]*\)", txt):
        ln = txt[:m.start()].count("\n")+1
        scheduled.append({"file": str(f.relative_to(ROOT)), "line": ln, "expr": m.group(0)})
print(f"\n[backend] @Scheduled jobs: {len(scheduled)}")
for s in scheduled:
    print(f"  - {s['file'].split(chr(92))[-1]}:{s['line']}  {s['expr'][:80]}")

# ── Write unused i18n keys to file ──
(ROOT / "audit-evidence" / "_i18n-unused.json").write_text(
    json.dumps({"unused_keys": unused, "total_keys": len(all_keys)}, ensure_ascii=False, indent=2),
    encoding="utf-8")
