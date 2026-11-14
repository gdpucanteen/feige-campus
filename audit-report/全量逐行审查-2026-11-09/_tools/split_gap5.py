# -*- coding: utf-8 -*-
"""读 MainAgent 独立复核的缺口 CSV，按"主干优先 + 缺口降序"切成 GAP5 批次。
输出 _inventory/GAP5-b*.txt （unit|module|path|lines|start）
以及 _tools/GAP5批次计划.md
"""
import csv, os, re

ROOT = r"C:\Users\Admin\Desktop\feige-campus"
OUT  = os.path.join(ROOT, "audit-report", "全量逐行审查-2026-11-09")
TOOLS= os.path.join(OUT, "_tools")
INV  = os.path.join(OUT, "_inventory")
SRC  = os.path.join(TOOLS, "MainAgent独立复核-覆盖缺口.csv")

# 主干优先关键词（用户点名 / 跨线 / 合规 / 支付 / 会员 / 状态机 / 配置）
PRIORITY = [
    "SecondhandErrandPricing", "verification", "payments", "board/index.vue",
    "PageSkin", "page-skin", "pom.xml", "check-ui-tokens", "locked-refunded-listings",
    "docker-v2/README", "scripts/v2/README", "FeigeTopbar",
    "Member", "Vip", "Vip", "Wallet", "Refund", "Settlement", "Payment",
    "Errand", "Secondhand", "Forum", "Admin", "Security", "Auth", "Identity",
]

def prio_rank(path):
    p = path.replace("\\","/")
    for i,k in enumerate(PRIORITY):
        if k.lower() in p.lower():
            return i
    return len(PRIORITY)

rows = []
with open(SRC, "r", encoding="utf-8-sig", newline="") as f:
    head = None
    for r in csv.reader(f):
        if not r: continue
        if head is None:
            head = [c.strip() for c in r]; continue
        # 字段: 类型/文件/实际行数/已读至/缺口/账本状态
        if len(r) < 6: continue
        try:
            actual = int(float(str(r[2]).strip() or 0))
            readto = int(float(str(r[3]).strip() or 0))
        except Exception:
            continue
        path = r[1].strip().strip('"')
        if not path: continue
        abspath = path if os.path.isabs(path) else os.path.join(ROOT, path)
        if not os.path.isfile(abspath):
            # 尝试后缀修正：在常见根下找 basename
            base = os.path.basename(path.replace("\\","/"))
            hit = None
            for d in ("server-v2","apps","packages","scripts","docker-v2","k8s-v2",".github"):
                for dp,dn,fn in os.walk(os.path.join(ROOT,d)):
                    dn[:] = [x for x in dn if x not in ("node_modules","dist","target","coverage",".mimosa",".git")]
                    if base in fn:
                        hit = os.path.join(dp,base); break
                if hit: break
            if not hit:
                print("MISSING:", path); continue
            abspath = hit
        # 以磁盘实际行为准
        try:
            with open(abspath,"r",encoding="utf-8",errors="replace") as fh:
                al = len(fh.read().splitlines())
        except Exception:
            al = actual
        gap = max(al - readto, 0)
        if gap <= 0: continue
        rows.append({
            "path": os.path.relpath(abspath, ROOT).replace("\\","/"),
            "actual": al, "readto": min(readto, al), "gap": gap,
            "status": r[5].strip() if len(r) > 5 else "",
            "kind": r[0].strip(),
            "prio": prio_rank(path),
        })

rows.sort(key=lambda x: (x["prio"], -x["gap"]))

# 切批：<=45 文件 / <=12000 行
batches = []; cur = []; cur_lines = 0
for r in rows:
    need = r["gap"]
    if cur and (len(cur) >= 45 or cur_lines + need > 12000):
        batches.append(cur); cur = []; cur_lines = 0
    cur.append(r); cur_lines += need
if cur: batches.append(cur)

for f in os.listdir(INV):
    if f.startswith("GAP5-b"):
        os.remove(os.path.join(INV, f))
for i, b in enumerate(batches, 1):
    fn = os.path.join(INV, "GAP5-b%d.txt" % i)
    with open(fn, "w", encoding="utf-8") as f:
        for r in b:
            mod = r["path"].split("/")[0] if "/" in r["path"] else "root"
            f.write("GAP5|%s|%s|%d|%d\n" % (mod, r["path"], r["gap"], r["readto"]))

with open(os.path.join(TOOLS, "GAP5批次计划.md"), "w", encoding="utf-8") as f:
    f.write("# GAP5 补读批次计划（分母=磁盘实际行数）\n\n")
    f.write("来源：`_tools/MainAgent独立复核-覆盖缺口.csv`（300 行），按磁盘实际行数复校。\n\n")
    f.write("| 批次 | 文件数 | 缺口行数 | 备注 |\n|---|---|---|---|\n")
    for i, b in enumerate(batches, 1):
        first = b[0]["path"].split("/")[-1]
        f.write("| GAP5-b%d | %d | %d | 起始：%s |\n" % (i, len(b), sum(x["gap"] for x in b), first))

print("total files:", len(rows))
print("total gap lines:", sum(x["gap"] for x in rows))
print("batches:", len(batches))
for i,b in enumerate(batches,1):
    print("  b%d: %d files / %d lines | first=%s" % (i, len(b), sum(x["gap"] for x in b), b[0]["path"]))
