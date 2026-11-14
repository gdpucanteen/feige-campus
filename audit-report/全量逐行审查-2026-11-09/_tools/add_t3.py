# -*- coding: utf-8 -*-
"""T3 归档：追加 W2-CROSS-P1-003 / T3-W-P3-001；W2-CROSS-P2-001 改 PARTIAL@T3；
给两条"注释与实现相反"追加 T3 复核结论。不删任何行。"""
import csv
from collections import Counter

P = r"C:\Users\Admin\Desktop\feige-campus\audit-report\全量逐行审查-2026-11-09\findings.csv"
rows = list(csv.DictReader(open(P, encoding="utf-8-sig")))
fields = list(rows[0].keys())
existing = {r["id"] for r in rows}

T3_NOTE_BUG = ("截至 T3（2026-11-09 17:10）：`ErrandLifecycleService.java:139-141` 与 "
               "`V2SecondhandOrderController.java:22-29` 的注释仍与建单实现不符（建单侧仍取客户端 fee）。")

def add(row):
    if row["id"] in existing:
        print("skip existing", row["id"]); return
    base = {k: "" for k in fields}
    base.update(row)
    rows.append(base)

add({
    "id": "W2-CROSS-P1-003",
    "alias": "",
    "src_slice": "T3-delta",
    "merged": "0",
    "slice": "W2-C",
    "module": "跨线-二手与跑腿",
    "severity": "P1",
    "disposition": "A",
    "file": ("server-v2/feige-commerce/src/main/java/com/feige/v2/commerce/application/ErrandLifecycleService.java;"
             "server-v2/feige-web/src/main/java/com/feige/v2/web/rest/commerce/V2SecondhandOrderController.java;"
             "server-v2/feige-commerce/src/main/java/com/feige/v2/commerce/domain/order/SecondhandFeeBreakdown.java;"
             "server-v2/feige-bootstrap/src/main/resources/db/migration/V170__secondhand_errand_fee_merged_payment.sql"),
    "line_range": ("ErrandLifecycleService.java:88-93,155,192;"
                   "V2SecondhandOrderController.java:231,978-985;"
                   "SecondhandFeeBreakdown.java:48;"
                   "V170__secondhand_errand_fee_merged_payment.sql"),
    "title": "同一笔跑腿费两个来源：收款侧按后台重量档取价并入支付金额，建单侧仍取客户端自填 fee",
    "problem": ("T3 引入「跑腿费合票」后，买家下单付款时跑腿费已按后台公斤档位真实并入支付意图金额："
                "`V170__secondhand_errand_fee_merged_payment.sql` 给 `secondhand_fee_snapshot` 增加 `errand_fee_minor`，"
                "注释明写「随商品款一次性收取」；`V2SecondhandOrderController.java:231` `Money errandFee = errandFeeFor(actor.tenantId(), listing);`，"
                "`:978-985` 的 `errandFeeFor` 用 `listing.weightGrams()` + `errandPricing.resolveFee(...)` + `FeeBearer` 取价，客户端拿不到该值（可信）；"
                "`SecondhandFeeBreakdown.java:48` 有守恒断言 `buyerTotal = itemAmount + buyerServiceFee + errandFee`。"
                "但真正创建跑腿单时金额仍取自 `command.fee()`：`ErrandLifecycleService.java:88-93` 只校验正数与本校 min/max 窗口，"
                "`:155` 进幂等指纹、`:192` 进 `ErrandOrder.open(...)`，**全程未读 `SecondhandFeeSnapshot.errandFee()`、未注入 pricing**。"
                "全仓 grep `errandFee|errand_fee_minor` 共 30 处，无一处让建单读取快照里的 errandFee（仅 `SecondhandOrderService:593-597` 的降价结转与两个测试断言）。"),
    "impact": ("收了 ¥5 的运费、跑腿单可能挂 ¥3 或 ¥8 → 骑手到手、平台分成、退款金额三者按不同基数计算，"
               "属同一笔钱的两份真相，构成资损/对账错位。金额幅度受 min/max 窗口约束，但钱是真的在收，"
               "比 T2 时点「只是记录不一致」严重一档。"),
    "recommendation": ("`ErrandLifecycleService.placeOrder` 注入 `SecondhandFeeSnapshot` 读取端口，`SECONDHAND_ORDER` 来源分支强制使用快照 `errandFee`"
                       "（快照缺失才回落 `resolveFee(weightGrams)`），并断言 `order.fee() == snapshot.errandFee()`；同时补端到端断言。"),
    "evidence": ("V2SecondhandOrderController.java:231（服务端取价）；:978-985（errandFeeFor 用 weightGrams + resolveFee + FeeBearer）；"
                 "SecondhandFeeBreakdown.java:48（buyerTotal 守恒断言）；"
                 "ErrandLifecycleService.java:88-93（只校验 command.fee() 正数+窗口）、:155（进指纹）、:192（进建单）；"
                 "V170__secondhand_errand_fee_merged_payment.sql（snapshot 增 errand_fee_minor，注释「随商品款一次性收取」）；"
                 "grep errandFee|errand_fee_minor 全仓 30 处，建单侧 0 命中。"),
    "note": ("T3 增量发现。判 P1 依据：同一笔钱存在两个权威来源且钱已实际收取，属资金口径错误而非单纯展示问题；"
             "程度受 min/max 窗口约束，但窗口内差额可直接造成骑手/平台/退款三方对账错位。修复为纯代码改动（A 类）。"),
    "status": "OPEN@T3",
})

add({
    "id": "T3-W-P3-001",
    "alias": "",
    "src_slice": "T3-delta",
    "merged": "0",
    "slice": "T3-W",
    "module": "跨线-二手与跑腿",
    "severity": "P3",
    "disposition": "A",
    "file": "server-v2/feige-web/src/test/java/com/feige/v2/web/rest/commerce",
    "line_range": "grep errandFee|weightGrams 0 命中",
    "title": "合票运费取价无 web 层测试：控制器算出 300 分并进买家实付这一段没有断言",
    "problem": ("新增的合票取价是真钱逻辑，但 `server-v2/feige-web/src/test/.../commerce/*.java` 里 grep `errandFee|weightGrams` **0 命中**——"
                "web 层没有任何测试断言「下单金额包含几档运费」。快照层有断言（`SecondhandFeeSnapshotApplicationTest:116`、`PayoutTest:91` 均为 300 分），"
                "但「控制器算出 300 并进买家实付」这一跳没测。"),
    "impact": "取价改动无回归保护，档位/承担方调整后金额错漏只能靠线上发现。",
    "recommendation": "在 `V2SecondhandOrderControllerTest` 补 3 档（1kg/3kg/5kg）+ 超重档 + FeeBearer 两种的组合断言，断言买家人均实付与拆解金额。",
    "evidence": "web 层测试目录 grep `errandFee|weightGrams` 0 命中；快照层 `SecondhandFeeSnapshotApplicationTest:116`、`PayoutTest:91` 各断言 300 分。",
    "note": "T3 增量发现。测试缺口按口径记 P3（不是功能错误），但落在资金链路上，修复优先级应高于普通 P3。",
    "status": "OPEN@T3",
})

for r in rows:
    if r["id"] == "W2-CROSS-P2-001":
        r["status"] = "PARTIAL@T3"
        r["note"] = (r["note"] + "｜T3 复核：**部分修复**——合票收款侧已改服务端取价"
                     "（`V2SecondhandOrderController.java:231` + `:978-985` errandFeeFor(weightGrams, resolveFee, FeeBearer)，"
                     "`SecondhandFeeBreakdown.java:48` 有 buyerTotal 守恒断言）；"
                     "但由二手单发起跑腿的**建单侧仍取客户端 fee**（`ErrandLifecycleService.java:88-93,155,192`），两端不一致未消除。")
    elif r["id"] in ("T2-B-P2-001", "W2-CROSS-P2-002"):
        if "截至 T3" not in r["note"]:
            r["note"] = r["note"] + "｜" + T3_NOTE_BUG

with open(P, "w", encoding="utf-8", newline="") as f:
    w = csv.DictWriter(f, fieldnames=fields, lineterminator="\n")
    w.writeheader()
    w.writerows(rows)

print("rows", len(rows), "cols", len(fields))
print(Counter(r["severity"] for r in rows))
print(Counter(r["disposition"] for r in rows))
print(Counter(r["status"] for r in rows))
print("P1:", [r["id"] for r in rows if r["severity"] == "P1"])
