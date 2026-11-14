# GAP2-b7 逐行审查报告

- 审查人：GAP2@wave1
- 审查时间：2026-11-09
- 范围：清单 45 个文件，共 8288 行（start+1 至末行，实际全文读取含首行包/模板）
- 模块分布：server-v2 42 个、admin 3 个
- 抽样：无（逐文件真读）

## 结论

本批以 jOOQ 仓储、调度 worker、观测 gauge、通知 handler 和管理后台设置页为主。代码整体纪律性强——CAS 语义、幂等登记、租户隔离、失败降级均有显式实现和注释。无 P0/P1。P2 一条，P3 五条。

## 发现清单

| ID | 严重度 | 文件 | 行 | 问题 |
|---|---|---|---|---|
| GAP2-b7-P2-001 | P2 | RedisChatConnectionLimiter.java | 45-51 | increment 后 expire 失败会留下无 TTL 的幽灵计数键，Redis 抖动恢复后可能误拒合法连接 |
| GAP2-b7-P3-001 | P3 | EventPayloads.java | 49 | asLong() 对非数字字符串静默返回 0，契约漂移不进死信 |
| GAP2-b7-P3-002 | P3 | JooqForumSettingRepository.java | 80 | version 列是 Long 但 fetchOne 用 Integer.class |
| GAP2-b7-P3-003 | P3 | JooqForumSettingRepository / JooqNavConfigRepository / JooqNotificationChannelConfigRepository | 66-101 / 70-101 / 92-114 | 全局单行配置用 UPDATE-then-INSERT 两步 upsert，并发写撞 duplicate key |
| GAP2-b7-P3-004 | P3 | ApprovalReviewNotifier.java | 188 | truncate 按 UTF-16 code unit 截断，emoji 处可能切半代理对 |
| GAP2-b7-P3-005 | P3 | V2SecondhandSocialController.java | 155-159 | wantChat 的 openView+bind 无事务边界，bind 失败留孤儿会话（用户重试自愈） |

## 回读自检（抽 3 条）

1. **GAP2-b7-P2-001** RedisChatConnectionLimiter.java 行 45-51：`Long count = redis.opsForValue().increment(key); ... redis.expire(key, ttl); if (count > MAX) { decrement; return false; }` — 确认 increment 与 expire 非原子，catch 块在行 55-63 捕获 RedisConnectionFailureException 后 return true，此时 counter 已自增但 expire 可能未执行。✓
2. **GAP2-b7-P3-001** EventPayloads.java 行 49：`return value.asLong();` — 确认 JsonNode.asLong() 对文本节点不抛异常，返回 0。✓
3. **GAP2-b7-P3-003** JooqForumSettingRepository.java 行 79-80：`fetchOne(0, Integer.class)` — 确认 VERSION 字段定义为 `Field<Integer>`（行 33），但 DB 列是 BIGINT；当前版本号小无实际影响。✓

## 无问题域

- TOTP 认证（Totp/TotpOtpAdapter）：RFC 6238 漂移窗口 + 步进重放保护完整。
- Inbox 幂等（JooqInboxRepository）：PROCESSED 只进不退，CAS 锚定旧 attempts，语义正确。
- 调度 worker 群（ContentScheduledPublish/ErrandConfigScheduledPublish/ErrandEvidence*Purge 等）：薄壳纪律一致，失败 ERROR 日志后下一轮重试。
- 观测 gauge（EventBacklogGauges/CommerceAnomalyGauges/ContentReviewSlaGauges）：指标名、标签维度、失败降级均显式。
- 管理后台（campuses.vue/feed.vue/payment.vue）：乐观锁 409 恢复、密钥只进不出、权限按钮条件渲染均到位。
