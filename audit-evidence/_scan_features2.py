#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""Feature audit v2: fixed paths (.vue), fixed @ alias, fixed backend endpoint extraction."""
import re, json
from pathlib import Path

ROOT = Path(r"C:\Users\Admin\Desktop\feige-campus")
def read(p):
    try: return p.read_text(encoding="utf-8", errors="replace")
    except: return ""

# ───────── Mini-program pages (.vue) vs app.config.ts ─────────
mp_src = ROOT / "apps" / "mini-program" / "src"
disk_pages = []
for sub in ["v2/pages", "v2/pages-trade"]:
    base = mp_src / sub
    if not base.exists(): continue
    for idx in base.rglob("index.vue"):
        rel = idx.relative_to(mp_src).as_posix()  # v2/pages/feed/index.vue
        page_path = rel[:-4]  # v2/pages/feed/index
        disk_pages.append((sub, page_path, idx))

config_txt = read(mp_src / "app.config.ts")
registered = set(re.findall(r"'(v2/pages(?:-trade)?/[^']+)'", config_txt))
print(f"[mini] pages on disk: {len(disk_pages)}, registered: {len(registered)}")

orphan_mp = [pp for _, pp, _ in disk_pages if pp not in registered]
print(f"[mini] orphan pages (on disk, not in app.config.ts): {len(orphan_mp)}")
for o in orphan_mp: print("  -", o)

disk_set = {pp for _, pp, _ in disk_pages}
missing_mp = [r for r in registered if r not in disk_set]
print(f"[mini] registered but missing on disk: {len(missing_mp)}")
for m in missing_mp: print("  -", m)

# ───────── Admin views vs router ─────────
admin_src = ROOT / "apps" / "admin" / "src"
router_txt = read(admin_src / "router" / "index.ts")
# extract @/v2/views/... paths from dynamic imports
route_views = set(re.findall(r"@/(v2/views/[^'\"]+\.vue)", router_txt))
route_views = {"/src/" + v for v in route_views}

admin_views = list((admin_src / "v2" / "views").rglob("*.vue"))
print(f"\n[admin] views on disk: {len(admin_views)}, in router: {len(route_views)}")

orphan_admin = []
sub_components = []
for v in admin_views:
    rel = v.relative_to(admin_src).as_posix()
    fs_key = "/src/" + rel
    if fs_key not in route_views:
        # camelCase filename = likely sub-component
        if v.stem[0].isupper() or v.stem in ("FallbackCanvas","FallbackNode"):
            sub_components.append({"view": fs_key, "file": str(v.relative_to(ROOT))})
        else:
            orphan_admin.append({"view": fs_key, "file": str(v.relative_to(ROOT))})

print(f"[admin] orphan views (not in router, not obvious sub-component): {len(orphan_admin)}")
for o in orphan_admin: print("  -", o["view"])
print(f"[admin] suspected sub-components (camelCase, not routed): {len(sub_components)}")
for s in sub_components: print("  -", s["view"])

# ───────── Sub-component reference check ─────────
# grep each sub-component stem in its parent directory
sub_ref_check = []
for s in sub_components:
    f = ROOT / s["file"]
    parent_dir = f.parent
    stem = f.stem
    # search all .vue/.ts in parent dir (and parent's parent for co-located)
    found = False
    for sib in parent_dir.glob("*.vue"):
        if sib == f: continue
        if re.search(rf"\b{re.escape(stem)}\b", read(sib)):
            found = True; break
    sub_ref_check.append({"view": s["view"], "used_by_sibling": found})
print("\n[admin] sub-component sibling-reference check:")
for r in sub_ref_check: print(f"  - {r['view']}  used_in_sibling={r['used_by_sibling']}")

# ───────── Backend endpoints ─────────
srv = ROOT / "server-v2"
endpoints = []
for f in srv.rglob("*.java"):
    if "/target/" in f.as_posix() or "/test/" in f.as_posix(): continue
    txt = read(f)
    if "@RestController" not in txt: continue
    # class-level @RequestMapping
    cm = re.search(r"@RequestMapping\(\s*[\"']([^\"']+)[\"']", txt)
    base = cm.group(1) if cm else ""
    # method-level mappings: @GetMapping/@PostMapping/etc.
    for m in re.finditer(r"@(Get|Post|Put|Delete|Patch)Mapping\(\s*(?:value\s*=\s*)?[\"']([^\"']*)[\"']", txt):
        method = m.group(1).upper()
        path = m.group(2)
        full = (base.rstrip("/") + "/" + path.lstrip("/")).replace("//", "/")
        endpoints.append({"method": method, "path": full, "file": str(f.relative_to(ROOT))})
    # method-level @RequestMapping(method=RequestMethod.GET, value="...")
    for m in re.finditer(r"@RequestMapping\(\s*(?:method\s*=\s*RequestMethod\.(\w+)\s*,?\s*value\s*=\s*|[\"']([^\"']+)[\"']\s*[,)]\s*method\s*=\s*RequestMethod\.(\w+))", txt):
        # complex; skip for now
        pass

print(f"\n[backend] endpoints found: {len(endpoints)}")

# openapi paths
openapi = ROOT / "packages" / "api-contract" / "openapi.yaml"
oa_txt = read(openapi)
oa_paths = set(re.findall(r"^\s{2}(/[^\s:]+):", oa_txt, re.M))
print(f"[backend] openapi paths: {len(oa_paths)}")

def norm(p): return re.sub(r"\{[^}]+\}", "{}", p).rstrip("/")
oa_norm = {norm(p): p for p in oa_paths}

unmatched = []
for e in endpoints:
    if norm(e["path"]) not in oa_norm:
        unmatched.append(e)
print(f"[backend] endpoints NOT in openapi.yaml: {len(unmatched)}")
for u in unmatched[:50]:
    print(f"  - {u['method']:6} {u['path']}   ({u['file'].split(chr(92))[-1]})")

# ───────── Backend: service/repo classes with zero production callers ─────────
java_files = [f for f in srv.rglob("*.java") if "/target/" not in f.as_posix()]
java_txt = {f: read(f) for f in java_files}

service_files = [f for f in java_files if f.name.endswith(("Service.java","Repository.java","Gateway.java","Client.java","Provider.java","Policy.java","Factory.java")) and "/test/" not in f.as_posix()]

zero_call = []
for f in service_files:
    cls = f.stem
    hits = 0
    for cf, txt in java_txt.items():
        if cf == f: continue
        if "/test/" in cf.as_posix(): continue
        if re.search(rf"\b{re.escape(cls)}\b", txt):
            hits += 1
            if hits >= 2: break
    if hits == 0:
        zero_call.append({"class": cls, "file": str(f.relative_to(ROOT))})

print(f"\n[backend] service/repo/gateway classes with zero production callers: {len(zero_call)}")
for z in zero_call:
    print(f"  - {z['class']}   ({z['file'].split(chr(92))[-1]})")

# ───────── i18n keys: check usage ─────────
i18n_dir = ROOT / "packages" / "i18n"
print(f"\n[i18n] dir: {i18n_dir.exists()}")
if i18n_dir.exists():
    for f in i18n_dir.rglob("*.json"):
        print(f"  - {f.relative_to(ROOT)}")
    for f in i18n_dir.rglob("*.ts"):
        print(f"  - {f.relative_to(ROOT)}")

out = {
    "mini_orphan_pages": orphan_mp,
    "mini_missing_pages": missing_mp,
    "admin_orphan_views": orphan_admin,
    "admin_sub_components": sub_ref_check,
    "backend_endpoints": endpoints,
    "backend_unmatched": unmatched,
    "backend_zero_call_services": zero_call,
}
(ROOT / "audit-evidence" / "_feature-audit-raw.json").write_text(json.dumps(out, ensure_ascii=False, indent=2), encoding="utf-8")
print("\nWrote _feature-audit-raw.json")
