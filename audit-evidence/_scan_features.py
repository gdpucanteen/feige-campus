#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""Feature audit: orphan pages/views/components, unreferenced backend endpoints."""
import os, re, json
from pathlib import Path

ROOT = Path(r"C:\Users\Admin\Desktop\feige-campus")

def read(p):
    try: return p.read_text(encoding="utf-8", errors="replace")
    except: return ""

# ─────────────────────────────────────────────────────────────
# 1. Mini-program: pages on disk vs pages in app.config.ts
# ─────────────────────────────────────────────────────────────
mp_src = ROOT / "apps" / "mini-program" / "src"
disk_pages = []
for sub in ["v2/pages", "v2/pages-trade"]:
    base = mp_src / sub
    if not base.exists(): continue
    for idx in base.rglob("index.tsx"):
        rel = idx.relative_to(mp_src).as_posix()  # v2/pages/feed/index.tsx
        # strip .tsx
        page_path = rel[:-4]  # v2/pages/feed/index
        disk_pages.append((sub, page_path, idx))

config_txt = read(mp_src / "app.config.ts")
registered = set(re.findall(r"'(v2/pages(?:-trade)?/[^']+)'", config_txt))
print(f"[mini] pages on disk: {len(disk_pages)}, registered: {len(registered)}")

orphan_mp = []
for sub, pp, idx in disk_pages:
    if pp not in registered:
        orphan_mp.append({"page": pp, "file": str(idx.relative_to(ROOT))})
print(f"[mini] orphan pages (on disk but not in app.config.ts): {len(orphan_mp)}")
for o in orphan_mp:
    print("  -", o["page"])

# pages registered but missing on disk?
missing_mp = []
disk_set = {pp for _, pp, _ in disk_pages}
for r in registered:
    if r not in disk_set:
        missing_mp.append(r)
print(f"[mini] registered but missing on disk: {len(missing_mp)}")
for m in missing_mp:
    print("  -", m)

# ─────────────────────────────────────────────────────────────
# 2. Admin: views on disk vs routes in router/index.ts
# ─────────────────────────────────────────────────────────────
admin_src = ROOT / "apps" / "admin" / "src"
router_txt = read(admin_src / "router" / "index.ts")

# extract component paths from router (dynamic imports)
route_components = re.findall(r"import\s*\(\s*['\"]([^'\"]+)['\"]\s*\)", router_txt)
# also static imports
route_components += re.findall(r"import\s+\w+\s+from\s+['\"]([^'\"]+)['\"]", router_txt)
# normalize: router uses /src/v2/views/...
route_view_set = set()
for c in route_components:
    if "v2/views" in c:
        route_view_set.add(c)

admin_views = list((admin_src / "v2" / "views").rglob("*.vue")) if (admin_src / "v2" / "views").exists() else []
print(f"\n[admin] views on disk: {len(admin_views)}, route components: {len(route_view_set)}")

# normalize disk paths to /src/v2/views/...
disk_view_set = set()
for v in admin_views:
    rel = v.relative_to(admin_src).as_posix()  # v2/views/foo.vue
    disk_view_set.add(f"/src/{rel}")

orphan_admin = []
for v in admin_views:
    rel = v.relative_to(admin_src).as_posix()
    fs_key = f"/src/{rel}"
    # also check if referenced anywhere else (e.g., lowcode config, dynamic import)
    if fs_key not in route_view_set:
        # check other files for reference
        orphan_admin.append({"view": fs_key, "file": str(v.relative_to(ROOT))})

print(f"[admin] views NOT directly in router/index.ts: {len(orphan_admin)}")
for o in orphan_admin:
    print("  -", o["view"])

# ─────────────────────────────────────────────────────────────
# 3. Components / utils: grep for zero references
# ─────────────────────────────────────────────────────────────
# Gather all candidate component/util files (non-test, non-index) under apps/*/src/v2/{components,shared,services,stores,utils}
candidates = []
for app in ["mini-program", "admin"]:
    base = ROOT / "apps" / app / "src" / "v2"
    if not base.exists(): continue
    for sub in ["components", "shared", "services", "stores", "utils", "lowcode"]:
        d = base / sub
        if not d.exists(): continue
        for f in d.rglob("*.ts*"):
            if "__tests__" in f.parts or f.name.endswith(".spec.ts") or f.name.endswith(".test.ts"):
                continue
            if f.name == "index.ts" or f.name == "index.tsx":
                continue
            candidates.append((app, f))

print(f"\n[refs] candidate component/util files: {len(candidates)}")

# Build a search corpus: all .ts/.tsx/.vue/.js source files under apps/*/src (excluding node_modules, dist, __tests__)
corpus_files = []
for app in ["mini-program", "admin"]:
    base = ROOT / "apps" / app / "src"
    if not base.exists(): continue
    for ext in ("*.ts", "*.tsx", "*.vue", "*.js"):
        for f in base.rglob(ext):
            if "node_modules" in f.parts or "dist" in f.parts: continue
            if "__tests__" in f.parts: continue
            corpus_files.append(f)
# also packages
for pkg in ["api-core", "i18n", "ui"]:
    base = ROOT / "packages" / pkg
    if not base.exists(): continue
    for ext in ("*.ts", "*.tsx", "*.vue"):
        for f in base.rglob(ext):
            if "node_modules" in f.parts or "dist" in f.parts: continue
            if "__tests__" in f.parts: continue
            corpus_files.append(f)

corpus = {}
for f in corpus_files:
    corpus[f] = read(f)

zero_ref = []
for app, f in candidates:
    # module basename without extension
    stem = f.stem  # e.g. "FooButton"
    if len(stem) < 4: continue  # skip tiny names
    # search corpus for the stem as a word, excluding the file itself
    hits = 0
    for cf, txt in corpus.items():
        if cf == f: continue
        # match import { X } from '...' or import X from '...' or <X
        if re.search(rf"\b{re.escape(stem)}\b", txt):
            hits += 1
            if hits >= 2: break
    if hits == 0:
        zero_ref.append({"app": app, "file": str(f.relative_to(ROOT)), "stem": stem})

print(f"[refs] zero-reference candidate files: {len(zero_ref)}")
for z in zero_ref[:80]:
    print(f"  - [{z['app']}] {z['file']}")

# ─────────────────────────────────────────────────────────────
# 4. Backend: list all @*Mapping endpoints; check if referenced in api-contract openapi.yaml
# ─────────────────────────────────────────────────────────────
srv = ROOT / "server-v2"
controllers = []
for f in srv.rglob("*.java"):
    if "/target/" in f.as_posix() or "/test/" in f.as_posix(): continue
    txt = read(f)
    if "@RestController" not in txt and "@Controller" not in txt: continue
    # find class-level @RequestMapping
    class_mapping = re.search(r"@RequestMapping\(\s*[\"']([^\"']+)[\"']", txt)
    base = class_mapping.group(1) if class_mapping else ""
    # method-level mappings
    for m in re.finditer(r"@(Get|Post|Put|Delete|Patch|Request)Mapping\(\s*(?:value\s*=\s*)?[\"']([^\"']*)[\"']", txt):
        method = m.group(1).upper() if m.group(1) != "Request" else "REQUEST"
        path = m.group(2)
        full = (base.rstrip("/") + "/" + path.lstrip("/")).replace("//", "/")
        controllers.append({"method": method, "path": full, "file": str(f.relative_to(ROOT))})

print(f"\n[backend] endpoints found: {len(controllers)}")

# Load openapi.yaml paths
openapi = ROOT / "packages" / "api-contract" / "openapi.yaml"
oa_txt = read(openapi)
oa_paths = set(re.findall(r"^\s{2}(/[^\s:]+):", oa_txt, re.M))
print(f"[backend] openapi paths: {len(oa_paths)}")

# Match endpoints to openapi paths (normalize {var} -> {var})
def norm(p):
    return re.sub(r"\{[^}]+\}", "{}", p).rstrip("/")

oa_norm = {norm(p): p for p in oa_paths}
unmatched = []
for c in controllers:
    n = norm(c["path"])
    if n not in oa_norm:
        unmatched.append(c)
print(f"[backend] endpoints NOT in openapi.yaml: {len(unmatched)}")
for u in unmatched[:60]:
    print(f"  - {u['method']:6} {u['path']}   ({u['file']})")

# ─────────────────────────────────────────────────────────────
# 5. Backend: service/repo classes with zero callers (heuristic)
# ─────────────────────────────────────────────────────────────
# Find all *Service.java / *Repository.java / *Gateway.java in main
service_files = []
for f in srv.rglob("*.java"):
    if "/target/" in f.as_posix() or "/test/" in f.as_posix(): continue
    name = f.name
    if name.endswith(("Service.java", "Repository.java", "Gateway.java", "Client.java", "Provider.java")):
        service_files.append(f)

# Build corpus of main java files
java_corpus = []
for f in srv.rglob("*.java"):
    if "/target/" in f.as_posix(): continue
    java_corpus.append(f)
java_corpus_txt = {f: read(f) for f in java_corpus}

zero_call_services = []
for f in service_files:
    cls = f.stem  # e.g. OrderService
    # count references in other files
    hits = 0
    for cf, txt in java_corpus_txt.items():
        if cf == f: continue
        # skip test files referencing it (those don't count as production callers)
        if "/test/" in cf.as_posix(): continue
        if re.search(rf"\b{re.escape(cls)}\b", txt):
            hits += 1
            if hits >= 2: break
    if hits == 0:
        zero_call_services.append({"class": cls, "file": str(f.relative_to(ROOT))})

print(f"\n[backend] service/repo/gateway classes with zero production callers: {len(zero_call_services)}")
for z in zero_call_services[:80]:
    print(f"  - {z['class']}   ({z['file']})")

# ─────────────────────────────────────────────────────────────
# Write JSON result
# ─────────────────────────────────────────────────────────────
out = {
    "mini_orphan_pages": orphan_mp,
    "mini_missing_pages": missing_mp,
    "admin_orphan_views": orphan_admin,
    "zero_ref_components": zero_ref,
    "backend_endpoints": controllers,
    "backend_unmatched_endpoints": unmatched,
    "backend_zero_call_services": zero_call_services,
}
outpath = ROOT / "audit-evidence" / "_feature-audit-raw.json"
outpath.write_text(json.dumps(out, ensure_ascii=False, indent=2), encoding="utf-8")
print(f"\nWrote {outpath}")
