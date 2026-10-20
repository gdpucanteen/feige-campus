# R-115 runbook 片段（插入位置：docs/operations/V2-OPERATIONS.md，§2.5 之后、## 3 之前）

### 2.6 死信积压处置（OPEN 滞留 >24h，R-115）

- **症状**：`V2DeadLetterOpenStale`（critical，同批 OPEN 死信超 24h 未归零）或 `V2DeadLetterOpenBacklog`（warning/30m）。
  staging 已知实例：4 条 OPEN 滞留 12-15 天（`chat.messageRouted`×3 + `announcement.published`×1，均 Category.NOTIFY）。
- **两边各查一次**（§2.4：DB 表与 broker DLQ 会分手，单边为空不代表另一侧干净）：

  ```sql
  -- DB 侧：state=OPEN 事实行（指标 feige_v2_dlq_open_count 的读数来源）
  SELECT event_type, COUNT(*) AS open_cnt,
         MIN(create_time) AS oldest, MAX(create_time) AS newest
  FROM dead_letter_event WHERE state='OPEN' GROUP BY event_type;
  ```

  ```bash
  # broker 侧：DLQ 队列深度
  docker exec feige-v2-rabbitmq rabbitmqctl list_queues name messages_ready | findstr dlq
  ```

- **成因定位**：`inbox_event.result_summary` 只存异常类名（台账 §50.5-3），按 event_id 翻应用日志找堆栈；
  quorum 队列 `x-delivery-limit` 到数死信是 broker 行为、表里零行（§2.4 W8-E2E-P0-8）。
- **处置步骤**（按类分流，禁止一刀切）：
  1. NOTIFY 类（chat.messageRouted / announcement.published 等）：非资金。二选一——
     ①登记契约漂移放弃原因（`DeadLetterEntry#abandon`），或 ②授权重放（`DeadLetterReplayService#replay`）。
  2. 资金/交易类：**禁止**人工把 DLQ 消息直接推回业务队列；必须先登记 `event_replay_request`（带 approverId），
     由重放服务执行。
  3. 红线：禁止 `UPDATE dead_letter_event SET state='CLOSED'` 消警、禁止删行。
- **验证**：

  ```sql
  SELECT COUNT(*) FROM dead_letter_event WHERE state='OPEN';   -- 期望 0（或仅剩已登记放弃的）
  ```

  Prometheus `feige_v2_dlq_open_count{event_type="..."}` 回落 0、告警 resolved；
  broker 侧对应 `feige.v2.*.dlq` 的 messages_ready=0。
- **环境备注**：staging 死信数量本地不可直读（无 mysql CLI / 无隧道），处置前读数须在 staging 运维窗口执行并留痕。
