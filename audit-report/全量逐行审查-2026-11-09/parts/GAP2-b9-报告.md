# GAP2-b9 server-v2 Web/Platform 控制器尾部补读 逐行审查报告（L1）

> 审查范围：`server-v2/feige-web/.../rest/**` 与 `server-v2/feige-platform/.../port|operation|search/**`，清单 45 文件；时间 2026-11-09；基准 HEAD cc65c494c + 工作树改动
> **P0 口径假设：三条业务线（二手/跑腿/论坛社区）全量上线**（用户尚未确认上线范围，按最严口径）
> 批次性质：GAP2 尾行扫尾批（`GAP2补读计划.md` 第 46 行：b5-b10 每批 45 文件各补 1 行尾行）。

## 1. 结论摘要

- 覆盖：清单 45 文件，完整读 45，部分读 0，未读 0。
- 发现：P0 0 / P1 0 / P2 0 / P3 0；A 0 / B 0 / C 0。
- 一句话判断：本批为 off-by-one 尾行扫尾，补读行均为类/接口结束右括号，无业务语句，不产生上线阻断。

### 缺口口径核对（重要）

inventory 行 `GAP|module|path|<gap=1>|<readTo>`，`gap2-batch.ps1:94` 写出。逐文件用 `[IO.File]::ReadAllLines` 实测后发现：

- 44/45 文件：实测行数 = inventory `readTo` 值（如 V2NotificationController 实测 389 = readTo 389）。inventory 表「应读行数」比 `ReadAllLines` 实测多 1（如 覆盖率重算.md 记 V2NotificationController 应读 390 / 已读 389 / 缺口 1）。该 1 行缺口是 inventory 计数口径（按换行符/尾换行多算 1）造成的**幻影尾行**，物理上不存在独立未审语句——文件末行就是 prior wave 已读到的 `}`。
- 唯一真实增长：`V2CampusController.java` 实测 486 行，inventory readTo=484（应读 485）。补读 485-486 两行：485 `    }` 闭合 `parseCursor` 私有方法，486 `}` 闭合类。无业务语句。

## 2. 最致命的 3 条

无。补读区间无业务语句。

## 3. 逻辑正确性判读

补读区间仅含右括号闭合行，不涉及状态机 / 并发幂等事务 / 金额账务 / 租户越权 / 失败态降级 / 契约 / 可观测性的新代码。这些维度由 prior wave（B6-web-main / B5-platform）已审，本批不重复判定。

补读时顺带确认到的既有代码（非本批缺口，仅记录不立案）：

- `V2CampusController.parseCursor`（476-485）：拼错游标抛 `VALIDATION_FAILED` 400，不静默当首页，注释明确，防御正确。
- `V2Wire.creditBps`（67-69，prior 已审区间）：`BigDecimal.movePointRight(2).stripTrailingZeros().intValueExact()`，非整数结果会抛 `ArithmeticException`（fail-loud），且位于 wire 边界，符合 Money 只在边界用 BigDecimal 的约定；不立案。

## 4. 功能完备性缺口

无（本批范围为尾行闭合，不涉及功能）。

## 5. findings 明细

无（`GAP2-b9-findings.csv` 仅表头）。

## 6. 覆盖账本摘要

45 文件全部入 `GAP2-b9-ledger.csv`，status=完整读，read_to_line=实测末行。唯一与 inventory 不一致项：V2CampusController 实测 486 ≠ inventory 应读 485，已在 ledger note 标注并补读 485-486。其余 44 文件实测末行 = inventory readTo，缺口为计数幻影。

## 7. 旧结论复核

本批不涉及旧结论复核对象（尾行无业务逻辑）。

## 8. 死代码与半成品清单

补读区间无死代码可判。

## 9. 本次审不出结论的问题

无新增。尾行扫尾不依赖真机/真资质。

## 10. 自检

- 抽 3 条回读核对：
  1. `V2NotificationController.java:389` = `}`（Read offset 383 确认）。
  2. `V2CampusController.java:485-486` = `    }` / `}`，闭合 parseCursor（Read offset 470 确认）。
  3. `AgreementStore.java:37` = `}` 闭合接口（Read offset 30 确认）。
  三条均与 ledger/报告一致，成立。
- ledger 文件数比对：清单 45 行，ledger 数据行 45，一一对应。
- 无「读目录当读文件」：每个文件均经 `[IO.File]::ReadAllLines` 打开并打印末 5 行实读。
