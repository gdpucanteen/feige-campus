# GAP2-b10 补读批次（公告/审批/审核/通知/媒体/端口类）逐行审查报告（L1）
> 审查范围：`server-v2/feige-platform/...` 与 `server-v2/feige-web/...`，45 文件；其中仅 Announcement.java 存在真实补读尾部（行 85-110，26 行），其余 44 文件 start==EOF 尾部为空；时间 2026-11-09；基准 HEAD cc65c494c + 工作树改动
> **P0 口径假设：三条业务线（二手/跑腿/论坛社区）全量上线**（用户尚未确认上线范围，按最严口径）

## 1. 结论摘要
- 覆盖：清单 45 文件；完整读 1（Announcement.java 全文件 1-110），空尾补登 44（start==EOF，前序批次已覆盖全文件），未读 0
- 发现：P0 0 / P1 0 / P2 0 / P3 1；A 1 / B 0 / C 0
- 一句话判断：本补读批次仅 Announcement.java 尾部新增 26 行（edited/withdrawn/expired/visibleTo 方法），领域状态机与服务层守卫闭合，无上线阻断问题。

## 2. 最致命的 3 条
本批次无 P0/P1 级问题。唯一 finding 见下。

## 3. 逻辑正确性判读
- **状态机**：`edited()`（Announcement.java:88）内部守卫 DRAFT/WITHDRAWN；`withdrawn()`/`expired()` 无内部守卫，但服务层 OperationApplicationService.java:134 守卫 PUBLISHED→WITHDRAWN、:163-166 仅对 findExpired 且 !liveAt 的候选调 expired()，状态迁移闭合。测试 AnnouncementTest.java:32,48 覆盖 published→withdrawn/expired。
- **并发/幂等**：服务层调用均带乐观锁 `announcements.update(edited, current.version())`（:123, :138），冲突抛 OPTIMISTIC_LOCK_CONFLICT。
- **金额账务**：本切片无金额字段。
- **租户越权**：`withdrawAnnouncement`/`updateAnnouncement` 均先 `requireAdmin(tenant, ...)`（:118,:132），再 `loadAnnouncement(tenant, id)` 按 tenant scope 加载。
- **失败态**：乐观锁冲突显式抛错；无外部 IO。
- **契约**：本切片为领域 record 与服务内部方法，不直接对外暴露 DTO。
- **可观测性**：编辑/撤回均写 audit 日志（:126,:141）。

## 4. 功能完备性缺口
无。公告生命周期（草稿→发布→撤回/过期→编辑再发布）闭环。

## 5. findings 明细
### GAP2-P3-001 公告 body 无长度上限（领域模型与服务层均未校验）
- 位置：`server-v2/feige-platform/src/main/java/com/feige/v2/platform/operation/Announcement.java:46-59`（canonical constructor）
- 问题：canonical constructor 对 title 做了 `length() > 200` 校验（:53-55），但对 `body` 仅做了非 null 透传，无长度上限。`edited()`（:87-94）与 `draft()`（:61-70）均不约束 body 长度。服务层 `updateAnnouncement`（OperationApplicationService.java:120）仅校验 `!body.isBlank()`，不校验长度。
- 影响：管理员误粘贴超长文本可导致加密后体过大、存储膨胀；admin-only 故风险低，但与 title 的防御性校验不对称。
- 建议：在 canonical constructor 增加 `if (body != null && body.length() > 4000) throw ...`（具体阈值需 PM 拍板）。
- 证据：`if (title == null || title.isBlank() || title.length() > 200) { throw ... }` —— 仅校验 title，未校验 body。
- 处置：A（可直接加校验阈值）

## 6. 覆盖账本摘要
异常项：无。44 个文件 start==EOF（如 ApprovalApplicationService.java start=247=real_lines），尾部为空，前序批次已覆盖全文件，本批次仅补登 ledger。详见 csv。

## 7. 旧结论复核
本切片为补读批次，未涉及旧结论复核。

## 8. 死代码与半成品清单
本切片尾部代码均被 OperationApplicationService 调用（withdrawn:137, expired:167, edited:122, visibleTo 经 listLive SQL 谓词间接使用），无死代码。

## 9. 本次审不出结论的问题
- DB 列 `announcement.body_ciphertext` 的实际长度上限未能确认（需查 Flyway 迁移 DDL），若 DB 列本身是 TEXT/LONGTEXT 则应用层不限也可接受。
- 加密后体积与明文长度的对应关系未能确认（取决于加密实现）。

## 10. 自检
- 抽 3 条核对：
  1. GAP2-P3-001 → 回读 Announcement.java:53-55 确认仅有 title 长度校验、无 body 校验 = 成立。
  2. withdrawn() 服务层守卫 → 回读 OperationApplicationService.java:134 确认 `if (!PUBLISHED.equals(current.state())) throw` = 成立。
  3. expired() 服务层守卫 → 回读 OperationApplicationService.java:163-166 确认 findExpired + !liveAt 双重判断 = 成立。
- ledger 与清单文件数比对：45 行 = 清单 45 行。
- 确认无"读目录当读文件"：Announcement.java 逐行读了 1-110。
