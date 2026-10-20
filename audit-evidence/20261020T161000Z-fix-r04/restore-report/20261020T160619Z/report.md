# V2 恢复演练报告

- 时间戳（UTC）：20261020T160619Z
- 环境：staging；恢复目标：隔离库 feige_campus_v2_drill@127.0.0.1:3308
- 快照：full-20261020T080230Z.sql.gz（sha256=6c8822c51c261876aaef4fd5820431c4f4e72ceeeccc46ff87fd32bb68b3cfb4，253285 字节，源库=feige_campus_v2）
- 快照位点：full-20261020T080230Z.binlog-pos.txt
- 对象存储：minio:feige-v2-backup-drill（upload_state=ok）
- 导入退出码：0
- 结论：**FAIL**（失败项 2 个，检查项 19 个）

## 对账结果

| 检查项 | 期望 | 实际 | 结果 | 说明 | 指标 |
|---|---|---|---|---|---|
| 快照完整性 | 6c8822c51c261876aaef4fd5820431c4f4e72ceeeccc46ff87fd32bb68b3cfb4 | 6c8822c51c261876aaef4fd5820431c4f4e72ceeeccc46ff87fd32bb68b3cfb4 | PASS | 与 manifest 比对，不一致说明备份损坏或被篡改 | sha256 |
| 快照可导入 | 0 | 0 | PASS | 全量导入耗时见 steps.log | import_exit_code |
| 账本借贷平衡 | 0 | 0 | PASS | 复式记账全局借贷差；非 0 即账本不平，禁止自动抹平。若某类事件确为单侧分录（如积分/AI 额度），须改按 business_event_id 配对校验后再启用本项 | count/diff |
| 分录链断裂数 | 0 | 0 | PASS | balance_after 必须与相邻分录金额衔接，不衔接说明账本被改写过 | count/diff |
| 业务事件重复入账 | 0 | 0 | PASS | 同一 business_event_id 最多借贷各一条；超出说明幂等失效 | count/diff |
| 业务事件重复入账 | 0 | ERR:The process cannot access the file 'C:\Users\Admin\Desktop\feige-campus\audit-evidence\20261020T161000Z-fix-r04\restore-report\20261020T1606 | FAIL | 同一 business_event_id 最多借贷各一条；超出说明幂等失效 | error |
| 未冻结账户负余额数 | 0 | 0 | PASS | 方向语义由 kind 决定，这里只抓未冻结账户的异常负值 | count/diff |
| 钱包视图与账本余额不一致数 | 0 | 0 | PASS | 钱包是派生视图，必须与 ledger_account 物化余额一致 | count/diff |
| 已支付订单与账本金额差(分) | 0 | 0 | PASS | 支付事实与账本对账；差异必须按补偿 runbook 人工处理，不得改数 | count/diff |
| 累计退款超过实付的订单数 | 0 | 0 | PASS | REFUND_EXCEEDS_PAID 在数据层也必须不存在 | count/diff |
| 已结算但无账本分录的结算单数 | 0 | 0 | PASS | 结算状态与分录分离但对账 | count/diff |
| 超期未投递 outbox 事件数 | 0 | 0 | PASS | 核心账务 RPO<=5min：超 5 分钟未投递即破线 | count/diff |
| 死信 OPEN 数 | 0 | 4 | FAIL | 死信不得静默丢弃，重放需人工授权（event_replay_request.money_event） | count/diff |
| 未关闭的导入差异数 | 0 | 0 | PASS | 带差异切换是禁止项（V4 迁移注释） | count/diff |
| 内容策略快照缺失数 | 0 | 0 | PASS | 发布时必须固化 policy_version，否则访问策略不可复现 | count/diff |
| 匿名内容缺少匿名别名数 | 0 | 0 | PASS | 匿名承诺的技术护栏：匿名内容必须走别名，不得暴露真实作者 | count/diff |
| 内容状态非法值数 | 0 | 0 | PASS | 状态机外取值说明写入路径绕过了不变量 | count/diff |
| 账本分录总数(快照规模) | ANY | 0 | INFO | 与源库/上一轮演练比对用；不参与 PASS/FAIL 判定 | count/diff |
| TENANT_OWNED 表 tenant_id 空值 | 0/110 | 0/110 | PASS |  | tables |

## 处置约束

- 恢复目标只能是**经账本校验的 V2 快照**；本演练不产生任何修改业务数据的动作。
- 对账差异**不自动抹平**：资金事实异常走反向分录 + 人工授权重放，禁止 UPDATE 余额。
- 任一 FAIL 都必须在上线检查清单登记根因、负责人与补偿说明后才能继续切换。

## 本报告的证据边界（如实声明）

- binlog/PITR 追平未在本报告内验证：需要另跑"全量 + 位点之后 binlog 回放"一轮才能声称 RPO<=5min 成立。
- Redis / RabbitMQ / ES 的恢复语义不在本脚本范围：Redis 只需重建缓存，MQ 需按 definitions.json 重建队列 + 事件重放，ES 走 search_index_build_run。
- 对象存储侧的生命周期/不可变保留策略需由托管配置证明，本脚本只校验取回后的 sha256。
