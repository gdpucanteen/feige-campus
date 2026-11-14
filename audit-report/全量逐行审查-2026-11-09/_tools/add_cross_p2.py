# -*- coding: utf-8 -*-
"""追加 W2-CROSS-P2-001：二手→跑腿「报价按重量档、结算按自填」无强绑定。一次性脚本。"""
import csv, os, sys

BASE = r"C:\Users\Admin\Desktop\feige-campus\audit-report\全量逐行审查-2026-11-09"
CSV = os.path.join(BASE, "findings.csv")

rows = list(csv.DictReader(open(CSV, encoding="utf-8")))
fields = list(rows[0].keys())
if any(r["id"] == "W2-CROSS-P2-001" for r in rows):
    print("already exists, skip")
    sys.exit(0)

new = {k: "" for k in fields}
new.update({
    "id": "W2-CROSS-P2-001",
    "alias": "GAP5-b1-GAP5-P2-002;W2-E-P1-002(关联)",
    "src_slice": "W2-CROSS",
    "merged": "0",
    "slice": "W2-C",
    "module": "跨线-二手与跑腿",
    "severity": "P2",
    "disposition": "A",
    "file": ("apps/mini-program/src/v2/services/api/trade.ts;"
             "apps/mini-program/src/v2/pages-trade/errand-publish/index.vue;"
             "server-v2/feige-commerce/src/main/java/com/feige/v2/commerce/application/ErrandLifecycleService.java;"
             "server-v2/feige-web/src/main/java/com/feige/v2/web/rest/commerce/V2SecondhandErrandFeeController.java"),
    "line_range": "trade.ts:601-606;errand-publish/index.vue:118-121;ErrandLifecycleService.java:88-93,142-143;V2SecondhandErrandFeeController.java:61-84",
    "title": "二手→跑腿「报价按重量档、结算按客户端自填」，两条链无强绑定，且注释声称统一取价与实现不符",
    "problem": ("二手配送存在两套价：①报价链 GET /api/v2/errand/secondhand-fee → SecondhandErrandPricingService.resolveFee(tenantId, weightGrams) "
                "→ 重量档（≤1kg ¥3 / ≤3kg ¥5 / ≤5kg ¥8，超最重档 priceable=false）；"
                "②结算链 跑腿发单 command.fee() 由客户端自填（errand-publish/index.vue:118 feeYuanText），"
                "服务端只校验 isPositive 与本校 min/max 费用窗口（ErrandLifecycleService.java:88-93），"
                "placeOrder 路径全程**没有调用 resolveFee**；二手来源单也不做档位取价。"
                "同时 ErrandLifecycleService.java:142-143 的注释写「金额由后台重量档位价目表统一取价」，与实际实现相反。"
                "另：前端只有 api wrapper（trade.ts:601 getSecondhandErrandFee）与其单测，**无任何页面调用**，"
                "即估价展示位尚未接线（该部分按口径归半成品，不计入本缺陷）。"),
    "impact": ("一旦二手叫跑腿入口接线：发布页/商品页展示「这一趟 ¥3」，实际跑腿单金额由发起方自填（窗口内可为 ¥15），"
               "用户面对的是「估价 ¥3、实付 ¥15」的价格误导，客诉高发；"
               "且错误注释会让后续开发者以为档位取价已生效，继续叠加逻辑。当前无资损，属价格口径与可预期性问题。"),
    "recommendation": ("①二手来源的跑腿单改为服务端按 resolveFee 取价并忽略客户端 fee（或校验 fee 必须等于档位价）；"
                       "②若业务确需自填，则删除/改写 ErrandLifecycleService.java:142-143 的注释，并在 UI 上明确「估价非成交价」；"
                       "③接线展示位前先定口径，二者不可并存。"),
    "evidence": ("ErrandLifecycleService.java:88-93（只校验正数+窗口，无档位取价）；:142-143（注释「金额由后台重量档位价目表统一取价」）；"
                 ":155/:192（command.fee() 直接进入指纹与建单）；"
                 "SecondhandErrandPricing.resolveFee 仅被 V2SecondhandErrandFeeController.java:75 与 admin 配置链调用；"
                 "grep getSecondhandErrandFee 在 apps/mini-program 下仅命中 trade.ts:601 及其 spec，无页面调用；"
                 "listing-publish/index.vue:281-289 二手发布页的运费口径是 F2F/EXPRESS/EXPRESS_PAID（面交/运费自理/包邮），与跑腿档位无关。"),
    "note": ("跨线交叉点（二手↔跑腿计价）。定级 P2 非 P1：不涉及资损，属价格误导与可预期性。"
             "「估价接口前端无调用方」按用户口径归半成品/死代码，不单独计缺陷。"),
})

rows.append(new)
with open(CSV, "w", encoding="utf-8", newline="") as f:
    w = csv.DictWriter(f, fieldnames=fields, quoting=csv.QUOTE_MINIMAL)
    w.writeheader()
    w.writerows(rows)

from collections import Counter
print("rows", len(rows), "cols", len(fields))
print(Counter(r["severity"] for r in rows))
print(Counter(r["disposition"] for r in rows))
