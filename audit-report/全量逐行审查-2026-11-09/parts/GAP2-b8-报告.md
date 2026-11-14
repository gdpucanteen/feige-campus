# GAP2-b8 平台横切/资金交付面/媒体与搜索补读 逐行审查报告（L1）
> 审查范围：server-v2 平台横切端口、媒体/搜索/课表/评价/推送/资金交付控制器，45 文件；时间 2026-11-09；基准 HEAD cc65c494c + 工作树改动
> **P0 口径假设：三条业务线（二手/跑腿/论坛社区）全量上线**（用户尚未确认上线范围，按最严口径）

## 1. 结论摘要
- 覆盖：清单 45 文件，完整读 45，部分读 0，未读 0（其中 SearchMirrorStore 清单路径写 `platform/search/`，实际文件已迁包至 `platform/port/`，按实际文件读完 1-104）
- 发现：P0 0 / P1 0 / P2 0 / P3 6；A 6 / B 0 / C 0
- 一句话判断：本切片为高内聚的端口、值对象与交付面 plumbing，租户/越权/幂等/金额边界（Money long minor、签名 URL ACL 版本、fail-closed 降级）均已到位，**不构成上线阻断**；6 条 P3 均为整洁度与健壮性加固，上线前不必阻塞。

## 2. 最致命的 3 条（带 file:line）
本切片无 P0/P1。相对最值得修：
1. [GAP2-P3-006] `CommerceSettlementWorker.java:216-217` default 未知命令类型仍按 fundsMoved 标记终态——资金已出账但无订单回执路由，仅靠 ERROR 日志暴露。
2. [GAP2-P3-004] `MediaApplicationService.java:685-698` enforceQuota 读-判并发窗口，软配额可被并发 in-flight 上传短时突破（有界）。
3. [GAP2-P3-003] `AdminPushTaskWorker.java:235-257` 手写 indexOf 解析 scopeJson，结构微变即静默解析为空、推送范围失真。

## 3. 逻辑正确性判读
- **状态机**：AdminPushTask PENDING→RUNNING→DONE/FAILED、崩溃回收 staleAfter 重排（worker:110-122）；CourseRating PUBLISHED↔HIDDEN、DELETED 终态、restored 仅 HIDDEN→PUBLISHED 且显式 CONFLICT；IndexBuildRun RUNNING/SUCCEEDED/FAILED 游标断点续跑——均闭合。
- **并发/幂等/事务**：MediaObject 全链路 CAS version；内容寻址 objectKey 唯一索引兜底并发上传；prepareUpload 幂等键 scopedTo 租户+用户+动作+键、指纹不一致 409；CommerceSettlementWorker 先路由回执后标记崩溃窗口全部可收敛（187-233）；DurableJobRunner 以 heldVersion 乐观写、冲突计 lost；Outbox 端口要求 claimDue+update 同事务 CAS。
- **金额账务**：钱包/支付/提现控制器全程用 `Money.ofMinor(long minor, currency)`，裸 BigDecimal 仅出现在学分与评分（非资金）；提现 POST 按 PM D1 显式 503 fail-closed、capability 同源 false；退款先 findForOwner 预查再事务内复核；渠道回调金额不一致由 PAYMENT_CALLBACK_AMOUNT_MISMATCH（控制器注释声明）兜底。
- **租户与越权**：评价提交/列表/详情均 requireSameTenant；课表/课程/资料读写一律 `tenant.tenantId()` 不信任入参；运营推送校级管理员强制收窄本校、平台管理员逐校 viewScopeAllowed；媒体 issueDownloadUrl 先校租户再查属主/内容策略；IP 白名单启用时 IPv6 直接拒绝、空配才不限。
- **失败态与降级**：病毒扫描 PENDING/不可用一律隔离+复检任务，绝不放行；图片机审 RISKY/ERROR/超限/未配置/开关关全部显式降级人工；ES 不可用降级 MySQL 镜像且携带同一 PolicyFilter；搜索策略判定缺失一律占位拒绝而非放宽；自助提现无出款轨道时先校验幂等键再 503，不留挂起冻结。
- **契约一致性**：领域没有的契约字段一律省略（non_null），不填"看起来合理"的值；WITHDRAWAL/TIP 等无法由分录来源反推的筛选显式 503 而不是退化成不过滤。
- **可观测性**：媒体任务占键未排成功留 WARN；推送单收件人失败留 warn 现场；结算命令失败分预算耗尽/归还两态日志。

## 4. 功能完备性缺口
本切片不含"能不能上线做生意"的阻断缺口。已知产品态（非缺陷）：自助提现首发关闭（PM D1，管理员人工出款）；支付列表不支持按状态筛选（展示派生值）；钱包流水 WITHDRAWAL 类筛选未装配。这些均为显式决策，不计缺口。

## 5. findings 明细（见 findings.csv）
6 条全部 P3/A：死代码 1、N+1 1、手写 JSON 1、配额并发窗口 1、格式瑕疵 1、未知结算 kind 未硬拒 1。

## 6. 覆盖账本摘要
45/45 文件完整读，read_to_line 均达末行。唯一异常：清单第 39 行 `SearchMirrorStore.java` 路径前缀与实际包位置不符（清单写 `platform/search/`，实际 `platform/port/`），已按实际文件读完，无漏读。

## 7. 旧结论复核
本切片未携带需复核的旧结论条目。

## 8. 死代码与半成品清单
- `SearchApplicationService.sanitized(SearchHit, List<SearchHit>)`（269-271，3 行）：私有方法零调用，判定为死代码（GAP2-P3-001）。

## 9. 本次审不出结论的问题
- AdminIpWhitelistProperties.allows() 信任传入 clientIp 字符串本身；过滤器是否正确取 remoteAddr/剥离可伪造 X-Forwarded-For、是否经过反向代理清洗，不在本切片（C，需 web filter 切片核对）。
- 病毒扫描器、微信 imgSecCheck、ES、真实出款渠道的可用性与 fail-closed 行为需运行环境验证（C）。
- DurableJobRunner/Outbox 的多副本租约互斥正确性依赖仓储 SQL 实现，不在本切片。

## 10. 自检
- 抽 3 条 finding 回读核对：
  1. GAP2-P3-001 → SearchApplicationService.java:269-271 确为 `private void sanitized(SearchHit hit, List<SearchHit> sink) { sink.add(hit); }`，且全类无调用 ✓
  2. GAP2-P3-002 → RatingApplicationService.java:406-411 确为 for 循环内逐 stem `questions.findWithAnswer(stem.id())` ✓
  3. GAP2-P3-006 → CommerceSettlementWorker.java:216-217 确为 default 分支仅 log.error，230-232 行按 fundsMoved 调 markApplied/markRejected ✓
- ledger 行数 = 清单行数 45，逐行比对一致 ✓
- 无"读目录当读文件"：45 个文件全部 Read 到末行 ✓
