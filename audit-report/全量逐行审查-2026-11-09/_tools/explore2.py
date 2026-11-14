# -*- coding: utf-8 -*-
"""终裁探查 2：GAPq4 行、W1-17q1/W1-07bp2 行、磁盘真实 page-editor-v3 文件。只读。"""
import csv, os, glob, collections

ROOT = r"C:\Users\Admin\Desktop\feige-campus"
OUT  = os.path.join(ROOT, "audit-report", "全量逐行审查-2026-11-09")
MASTER = os.path.join(OUT, "01-覆盖账本.csv")
PARTS = os.path.join(OUT, "parts")

rows = []
with open(MASTER, "r", encoding="utf-8-sig", newline="") as f:
    rd = csv.DictReader(f)
    for r in rd:
        rows.append(r)

def show_slice(name):
    sub = [r for r in rows if r["slice"] == name]
    print(f"=== slice {name}: {len(sub)} rows ===")
    for r in sub:
        print("   ", r["file"], "| lines=", r["lines"], "| rt=", r["read_to_line"], "| status=", r["status"])

show_slice("GAPq4")
show_slice("W1-17q1")
show_slice("W1-07bp2")

# disk reality: page-editor-v3 tree
print("\n=== disk files under apps/admin/src/v2/views/page-editor-v3 (recursive) ===")
base = os.path.join(ROOT, "apps", "admin", "src", "v2", "views", "page-editor-v3")
if os.path.isdir(base):
    for dp, dn, fn in os.walk(base):
        for x in fn:
            rel = os.path.relpath(os.path.join(dp, x), ROOT).replace("\\", "/")
            print("   ", rel)
else:
    print("   DIR NOT FOUND:", base)

# also search anywhere for constants.ts / block-schema.ts that GAPq4 mentions
print("\n=== search candidate renamed files (by basename) ===")
for base_name in ["constants.ts", "block-schema.ts", "AdBannerBlock.vue", "editor.vue", "editor.spec.ts",
                  "editor-dsl.ts", "editor-preview.vue", "editor-serializer.ts", "TextBlock.vue"]:
    hits = []
    for dp, dn, fn in os.walk(os.path.join(ROOT, "apps", "admin", "src")):
        dn[:] = [d for d in dn if d not in ("node_modules", "dist")]
        if base_name in fn:
            hits.append(os.path.relpath(os.path.join(dp, base_name), ROOT).replace("\\", "/"))
    print(f"   {base_name}: {hits}")
