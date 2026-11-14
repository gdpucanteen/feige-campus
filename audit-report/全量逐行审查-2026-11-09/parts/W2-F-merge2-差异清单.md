# W2-F-merge2 全量并集重建差异清单

## 重建口径

- 旧根 `findings.csv`：374 行（P0=0 / P1=8 / P2=130 / P3=236）。
- `parts\*findings*.csv`：127 个文件、755 行、632 个唯一 id。
- 去重键：`file + line_range + 规范化 title`；id 跨切片撞号时按 id/alias 归并。
- 最终根 `findings.csv`：**671 行**（374 原根 + 297 新并入）。
- `_tools\assert_findings_union.py`：parts 755 / root 671 / 豁免 46 / **差集 0**。

## 最终分布

| severity | 行数 |
|----------|------|
| P0 | 0 |
| P1 | 16 |
| P2 | 223 |
| P3 | 410 |
| P4 | 22 |

| disposition | 行数 |
|-------------|------|
| A | 339 |
| B | 158 |
| C | 174 |

## ① 本次新并入的 P1（8 条）

| id | file:line | 一句话 |
|----|-----------|--------|
| W2-I-P1-001 | ContentOutletService.java:648-655 | 浏览事实 scope 带秒级 epochSecond，自己刷新详情即可刷高热榜分 |
| W2-I-P1-002 | appeal/index.vue:1-195 | 被折叠/下架作者无自助申诉入口，只能联系客服 |
| W2-P-P1-001 | JooqCrossTenantReadGateway.java:33; V6__search_and_read_models.sql:90 | cross_tenant_analytics_view 全仓无写入方，平台跨校报表恒空 |
| W2-S-P1-001 | announcements/index.vue:230-278 | 发布全员公告无 ElMessageBox 二次确认，点按钮即投递 ALL |
| W2-S-P1-002 | withdrawals.vue:224-237;291-304 | 提现资金确认框 prompt 标题只带 action+id，不展示金额 |
| W2-S-P1-003 | compensation-cases.vue:311;325 | 补偿案件重试退款/释放预留金确认框不展示案件金额 |
| W2-T-P1-001 | V2AdminForumSettingsController.java:53-62 | forum_setting 单行覆盖写无历史表、无 adminAudit.record，误关提现不可追溯 |
| W2-T-P1-002 | ForumSettingRegistry.java:178-201 | 12 个业务开关（注册/登录/发帖/评论/私信/二手/跑腿/提现…）缺省值全为 1 |

## ② 判定为重复已存在（关键项）

| parts id | 对应根 id | 理由 |
|----------|-----------|------|
| W2-T-P0-001 | W3-F-P1-001 | 同一 forum_setting 跨校越权，旧 id 已并入 alias |
| GAP5-P1-001; GAP5-b6b7-P1-001; W2-SEC-privkey-001 | W2-SEC-privkey-001 | 三条私钥误报合并为 1 条 P3/C（已证伪，见下文） |
| W113-001; W113-002 | W1-13-money | AdminTimelineItem.fee/price decimal 金额，同一契约缺陷 |
| W1-12-P1-002 | CLOSED-check-contract-sync | 已闭环孤儿门禁 |
| W1-12-P1-003 | CLOSED-check-ui-tokens | 已闭环孤儿门禁 |
| F09; F10 | W1-14p1-F09;F10 | i18n key 截断/碰撞，根 CSV 已合并为 P2 |
| W1-14p5-P1-001 | W1-14p5-P1-001 | ja-JP 未翻译，根 CSV 已降级为 P2 |
| W2-E-P1-001/002/003（重复切片） | W2-E-P1-001/002/003 | 同一问题跨切片重复报，id alias 归并 |
| W2-G-P1-002（重复行号） | W2-G-P1-002 | AdminStateVocabulary 行号 221 vs 229，同一文件同一问题 |

## ③ 未并入（已闭环 / 已证伪 / 观察项）

| id | 理由 |
|----|------|
| W3-B-001 ~ W3-B-042（42 条） | 旧结论复验结果（已修），不进 findings.csv，改建 `7-旧结论复验表.csv` |
| GAP5-P1-001 / GAP5-b6b7-P1-001 / W2-SEC-privkey-001 | 私钥误报：git ls-files / git log --all 均空，.gitignore:50 显式忽略，自签 dev 证书非生产 TLS；合并为 1 条 P3/C 留痕 |
| GAPC6-P1-001 | 原标 P1，经 MainAgent 读码复核改判 **P2/A**：money/trade/job 三个 SAC 队列故意保留 nack(requeue=true)，maxAttempts=5 有死信兜底，非热循环 |
| GAP-1（W1-09 P1） | 会员付费无 VIP 用户端 E2E 测试，属测试覆盖缺口，改判 P2/C |
| B2-010 / B2-012（B3） | 正面观察（收货码防枚举、订单读带 tenantId），非缺陷 |
| W1-07-007 ~ 014（中/正面） | 全部为正面确认（金额精度/并发/幂等/失败态正确），非缺陷 |
| W1-19p1-F01 | 公告无二次确认，与 W2-S-P1-001 同问题，alias 归并 |

## 6 条 P1 行号回读核对结果

| id | 申报行号 | 回读结果 |
|----|----------|----------|
| GAPC6-P1-001（现 P2） | RabbitAckProtocol.java:39 | ✅ line 39 `case RETRY -> channel.basicNack(deliveryTag, false, true);` |
| W2-I-P1-001 | ContentOutletService.java:648-655 | ✅ line 648-649 scope 含 `time.nowEpochSecond()` |
| W2-I-P1-002 | appeal/index.vue:1-195 | ✅ 文件存在，为账号封禁申诉页，无内容申诉入口 |
| W2-P-P1-001 | JooqCrossTenantReadGateway.java:33; V6:90 | ✅ line 33 CROSS_VIEW 常量，无写入方 |
| W2-S-P1-002 | withdrawals.vue:224-237;291-304 | ✅ line 224-237 ElMessageBox.prompt 标题无金额 |
| W2-S-P1-003 | compensation-cases.vue:311;325 | ✅ line 311 confirm / 325 prompt 均无 amountMinor |
| W2-T-P1-001 | V2AdminForumSettingsController.java:53-62 | ✅ line 53-62 PUT 无 adminAudit.record |
| W2-T-P1-002 | ForumSettingRegistry.java:178-201 | ✅ line 178-201 共 12 个 Entry 默认值=1 |
