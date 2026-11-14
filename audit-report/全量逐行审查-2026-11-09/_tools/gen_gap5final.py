# -*- coding: utf-8 -*-
import csv, os, io

ROOT = r"C:\Users\Admin\Desktop\feige-campus"
SRC = os.path.join(ROOT, "audit-report", "全量逐行审查-2026-11-09", "_tools", "A类缺口清单.csv")
OUT = os.path.join(ROOT, "audit-report", "全量逐行审查-2026-11-09", "parts")

# verdicts: path -> (verdict, finding_ids, extra_note)
V = {
 "scripts/v2/check-ui-tokens.mjs": ("有问题", "GAP5-P3-001", "门禁已接 ci-v2.yml:124/126 且 --selftest 真断言；但 lowcode 文本色硬编码被 isText 豁免，与头注释禁色清单不一致"),
 "scripts/v2/repair/locked-refunded-listings.sql": ("有问题", "GAP5-P2-001", "默认 ROLLBACK+两段只读核对收窄到位；残余误伤向量=因审核/投诉被 LOCKED 且历史有终态单的商品会被回放 ON_SALE"),
 "server-v2/feige-commerce/src/main/java/com/feige/v2/commerce/application/SecondhandErrandPricingService.java": ("有问题", "GAP5-P3-002", "类 javadoc 称没填重量返回空，实现 resolveFee 在 weight<=0 时按 3000g 默认档返回 defaultedWeight=true 估价"),
 "apps/mini-program/src/v2/shared/page-skin.spec.ts": ("有问题", "GAP5-P3-003", "头注释写 60s 缓存，实际 CACHE_TTL_MILLIS=10s"),
 "apps/admin/src/v2/views/content-review/index.vue": ("有问题", "GAP5-P3-004", "1324 行批处理条背景硬编码 #f5f7fa（admin 侧不在 mini token 门禁扫描范围）"),
}

rows = []
with io.open(SRC, encoding="utf-8") as f:
    for r in csv.DictReader(f):
        p = r["path"]
        disk = len(open(os.path.join(ROOT, p), encoding="utf-8", errors="replace").read().splitlines())
        assert disk == int(r["actual_lines"]), p
        unreg = r["unregistered"].strip().lower() == "true"
        prev_read = int(r["read_to_line"])
        verdict, fids, extra = V.get(p, ("无问题", "", "已读 1-%d，无问题" % disk))
        if unreg:
            note = "首次登记；" + extra
        else:
            if prev_read > 0:
                note = "此前已读 1-%d，本批补读 %d-%d；%s" % (prev_read, prev_read + 1, disk, extra)
            else:
                note = "已读 1-%d；%s" % (disk, extra)
        rows.append({
            "slice": "GAP5-FINAL",
            "module": r["module"],
            "file": p,
            "lines": disk,
            "status": "完整读",
            "read_to_line": disk,
            "verdict": verdict,
            "finding_ids": fids,
            "note": note,
            "reviewer": "GAP5@wave1",
        })

cols = ["slice","module","file","lines","status","read_to_line","verdict","finding_ids","note","reviewer"]
with io.open(os.path.join(OUT, "GAP5-FINAL-ledger.csv"), "w", encoding="utf-8", newline="") as f:
    w = csv.DictWriter(f, fieldnames=cols)
    w.writeheader()
    for r in rows:
        w.writerow(r)

total_lines = sum(r["lines"] for r in rows)
unreg_n = sum(1 for r in rows if r["note"].startswith("首次登记"))
print("ledger rows:", len(rows), "total lines:", total_lines, "unregistered:", unreg_n)
