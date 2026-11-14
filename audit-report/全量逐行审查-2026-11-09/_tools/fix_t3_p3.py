# -*- coding: utf-8 -*-
"""修正 T3-W-P3-001：原判据（web 层 grep errandFee|weightGrams 0 命中）经磁盘实测不成立。
T3 同批给 V2SecondhandOrderControllerTest 增 +101 行，已含合票跑腿费断言。
收窄为真实缺口：建单侧（ErrandLifecycleService.placeOrder）无任何断言 order.fee == snapshot.errandFee。
同时给 W2-CROSS-P1-003 补一条"收款侧有测试"的边界说明，避免后续误读为"整条链路无测试"。"""
import csv
from collections import Counter

P = r"C:\Users\Admin\Desktop\feige-campus\audit-report\全量逐行审查-2026-11-09\findings.csv"
rows = list(csv.DictReader(open(P, encoding="utf-8-sig")))
fields = list(rows[0].keys())

for r in rows:
    if r["id"] == "T3-W-P3-001":
        r["title"] = "合票建单侧无断言：跑腿单金额与已收快照 errandFee 的一致性没有任何测试"
        r["file"] = ("server-v2/feige-commerce/src/main/java/com/feige/v2/commerce/application/ErrandLifecycleService.java;"
                     "server-v2/feige-web/src/test/java/com/feige/v2/web/rest/commerce/V2SecondhandOrderControllerTest.java")
        r["line_range"] = ("ErrandLifecycleService.java:88-93,192（取 command.fee()，全文件无 snapshot 读取）;"
                           "V2SecondhandOrderControllerTest.java:131-209（收款侧已有断言，缺的是建单侧）")
        r["problem"] = ("**本条经磁盘实测收窄**：原判据「`feige-web` 测试目录 grep `errandFee|weightGrams` 0 命中」不成立——"
                        "T3 同批给 `V2SecondhandOrderControllerTest.java` 增了 +101 行，`:131-171` `errandFeeForMergedTicket` 已断言 "
                        "`command.getValue().errandFee()` 于 2.5kg 买家承担档等于 ¥500（`Money.ofCnyMinor(500)`），"
                        "`:173-209` `sellerBearerAddsNoErrandFee` 已断言卖家包邮时 `errandFee().isZero()`；"
                        "另有 `V2SecondhandErrandFeeControllerTest`（估价端点）与 `SecondhandFeeSnapshotApplicationTest:116`（快照 300 分）。"
                        "**真实缺口只剩建单侧**：`ErrandLifecycleService.placeOrder`（`:88-93` 只校验正数与 min/max 窗口、`:192` 进 `ErrandOrder.open(command.fee())`）"
                        "全程不读 `SecondhandFeeSnapshot.errandFee()`，因此全仓也没有任何测试能断言 `order.fee() == snapshot.errandFee()`——"
                        "缺的不是测试数量，而是「收款金额 = 建单金额」这条一致性的断言对象根本不存在（与 `W2-CROSS-P1-003` 同源）。")
        r["impact"] = ("一致性缺口无测试护栏：W2-CROSS-P1-003 修复后若只改实现不补断言，两端再次漂移不会被测试拦住；"
                       "现有测试只保证「收款侧按档位算对了」，不保证「建单侧和收款侧一致」。")
        r["recommendation"] = ("随 `W2-CROSS-P1-003` 一并落地：`placeOrder` 注入快照读取端口后，加一条集成级断言 "
                               "`order.fee() == snapshot.errandFee()`（含快照缺失回落 `resolveFee(weightGrams)` 分支），"
                               "并在 `V2SecondhandOrderControllerTest` 里补 1kg/3kg 两档与超重档的档位边界。")
        r["evidence"] = ("反证（原判据不成立）：`V2SecondhandOrderControllerTest.java:133,168-170`（断言 ¥500）、`:175,206-208`（断言 0）、"
                         "`V2SecondhandErrandFeeControllerTest.java:27-36`、`SecondhandFeeSnapshotApplicationTest.java:116`。"
                         "真缺口：`ErrandLifecycleService.java:88-93,155,192`（只取 `command.fee()`，无快照读取）；"
                         "全仓 grep `errandFee` 47 处，测试侧仅上述 4 处，均为收款侧/快照侧，无建单侧一致性断言。")
        r["note"] = ("T3 增量发现（已收窄）。原判据为「web 层 grep `errandFee|weightGrams` 0 命中 ⇒ 无测试」，"
                     "经 T3 基线文件级实测推翻：该测试文件在 T3 间 +101 行且已含两条合票断言。"
                     "按「已证伪不删只改」原则保留本行，改为记录真实缺口（建单侧一致性无断言）。"
                     "原 P3 定档不变：仍属测试缺口而非功能错误，但落在资金链路上，修复优先级应随 P1-003 一起走。")
        break

for r in rows:
    if r["id"] == "W2-CROSS-P1-003":
        if "收款侧已有测试" not in r["note"]:
            r["note"] = (r["note"] + "｜边界说明：收款侧并非无测试——"
                         "`V2SecondhandOrderControllerTest.java:133-209` 已断言 2.5kg 买家档 ¥500 与卖家包邮 0；"
                         "缺的是建单侧读快照与一致性断言（见 T3-W-P3-001）。")

with open(P, "w", encoding="utf-8", newline="") as f:
    w = csv.DictWriter(f, fieldnames=fields, lineterminator="\n")
    w.writeheader()
    w.writerows(rows)

print("rows", len(rows), "cols", len(fields))
print(Counter(r["severity"] for r in rows))
print(Counter(r["disposition"] for r in rows))
print(Counter(r["status"] for r in rows))
