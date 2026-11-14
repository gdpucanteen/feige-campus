# GAPC16 Web 层控制器与安全过滤器逐行审查报告（L1）
> 审查范围：`server-v2/feige-web/src/main/java/com/feige/v2/web/**`（rest/trade、rest/social、rest、security、sse、ws）及对应测试，45 文件；时间 2026-11-09；基准 HEAD cc65c494c + 工作树改动
> **P0 口径假设：三条业务线（二手/跑腿/论坛社区）全量上线**

## 1. 结论摘要
- 覆盖：清单 45 文件，完整读 45，部分读 0，未读 0
- 发现：P0 0 / P1 0 / P2 1 / P3 2；A 1 / B 1 / C 1
- 一句话判断：本切片覆盖的 Web 交付面（控制器、安全过滤器、WS/SSE 通道、错误处理、测试台架）整体工程质量高，租户/越权/幂等键/路径规范化等关键防线均有代码与测试双重闭环；无阻断上线问题。唯一需关注的是限流存储故障时 fail-open 的设计选择需在生产环境验证可接受性。

## 2. 最致命的 3 条（带 file:line）
1. [GAPC16-P2-001] V2RateLimitFilter.java:104-107 — Redis 限流存储不可用时 fail-open，敏感端点暴力破解保护消失
2. [GAPC16-P3-001] V2SecondhandSocialController.java:212-214 — socialContext 中幂等键兜底分支不可达（死代码）
3. [GAPC16-P3-002] V2RiderProfileController.java:112-116 — 骑手收益桶硬编码 CNY，无多币种扩展性

## 3. 逻辑正确性判读
- **状态机**：本切片为交付层，状态机判定全部下沉到应用服务/领域聚合，控制器仅做 DTO 绑定与转发。Offer 的状态机（PENDING/ACCEPTED/REJECTED/CANCELLED/EXPIRED/CONSUMED）在 parseState 中校验，域外值 400。Listing 的 remove/relist/delete 均要求幂等键，CAS 判定在领域侧。
- **并发/幂等/事务**：所有写端点（发布/编辑/下架/重新上架/删除商品、想要/取消想要、留言/删留言、议价/接受/拒绝/撤销、关注/取消关注、举报、骑手档案/资质/培训、会员购买）均强制 Idempotency-Key 头，缺失即 400。幂等键下传到应用服务层做去重（非仅校验存在性）。WS chat.send 的 clientMessageId 即幂等键，断线重发同键返回 replay:true。
- **金额账务**：Listing price 走 Money.ofMinor(amountMinor, currency)，currency 转大写。Offer amount 从领域 offer.amount().minor()/.currency() 透传。无裸 BigDecimal 计算进入账务路径。V2Wire.scoreBps/creditBps 用 longValueExact() 显式拒绝精度丢失。
- **租户越权**：所有控制器通过 V2Requests.tenant(request) 从服务端签发的身份上下文取 tenantId/actorId，不信任请求体中的租户字段。用户橱窗（userListings）在交付层额外做作者存在性（404）与同校校验（403），两种失败分开答。AdminPermissionInterceptor 做细粒度 RBAC，canonicalize() 自实现路径规范化（解码+剥矩阵参数+折叠点段），编码绕过（%72oles、%2F、;段参数）均有测试覆盖。
- **失败态降级**：AdminReviewNotificationHub 扇出走有界队列（256）+ DiscardPolicy，慢客户端不反压发布方。ChatWebSocketHandler 在网关未装配时 fail-closed（1013 关闭）。GatewayGateFilter 在版本号解析失败时拒绝（不按未知协议放行）。AdminIpWhitelistFilter 在 prod（requireConfigured=true）读库失败时 fail-closed 403。
- **契约一致性**：各控制器自带契约 record 形状，fail-on-unknown-properties 防 mass assignment。AdminStateContractVocabularyTest 从 openapi.yaml 逐字对账服务端值域。
- **可观测性**：V2MetricsFilter 记录错误码指标；限流拒绝记 Retry-After；WS 推送失败记 warn 日志。

## 4. 功能完备性缺口
无上线前必须补齐项。本切片为交付层，业务逻辑在应用服务/领域层（其他切片覆盖）。

## 5. findings 明细
### GAPC16-P2-001 限流存储故障时 fail-open（C 类）
- 位置：V2RateLimitFilter.java:104-107
- 问题：RateLimitStore（Redis）抛 RuntimeException 时，过滤器仅记 warn 后放行请求，该请求完全绕过限流。
- 影响：Redis 抖动期间，登录/改密/验证码等敏感端点的暴力破解保护消失。
- 建议：对认证/改密等敏感路径考虑 fail-closed 或本地内存兜底令牌桶；非敏感路径维持 fail-open 可接受。
- 证据：`} catch (RuntimeException ex) { log.warn(...); chain.doFilter(request, response); return; }`
- 处置：C（需生产 Redis 可用性证据与产品决策确认 fail-open 可接受范围）

### GAPC16-P3-001 socialContext 幂等键兜底不可达（A 类）
- 位置：V2SecondhandSocialController.java:212-214
- 问题：wantChat() 在 line 148 已 requireIdempotencyKey() 抛 400，line 155 才调 socialContext()；line 212-214 的随机生成键分支永远走不到。
- 影响：误导读者以为写路径容忍缺键。
- 建议：删除兜底或改为 Objects.requireNonNull。
- 处置：A

### GAPC16-P3-002 骑手收益桶硬编码 CNY（B 类）
- 位置：V2RiderProfileController.java:112-116
- 问题：四个收益桶的 currency 全部硬编码 "CNY"，领域 EarningsView 不携币种。
- 影响：多币种扩展时静默报错。
- 建议：领域层携 currency，或产品侧明确 CNY-only 约束。
- 处置：B

## 6. 覆盖账本摘要
45 文件全部完整读至末行。清单中记录的行数与实际行数有差异（多文件因后续迭代增长），均已按实际末行读完。无异常项。详见 GAPC16-ledger.csv。

## 7. 旧结论复核
本切片为补缺批次，未携带旧结论清单。

## 8. 死代码与半成品清单
- V2SecondhandSocialController.socialContext() line 212-214：幂等键随机生成兜底分支不可达（已记 P3-001）。
- 其余未发现无调用路径的死代码。

## 9. 本次审不出结论的问题
- 限流 fail-open 的真实影响范围：需在生产 Redis 故障注入环境验证哪些路径的规则集、故障期间实际 QPS。
- SSE 多副本广播缺失：AdminReviewNotificationHub 注释明确写了 per-replica only，需 Redis Pub/Sub 补——这是已知限制，本切片不重复登记。
- WS 跨副本路由：ChatSessionGateway 为端口接口，实现方在 infrastructure 层（其他切片）。

## 10. 自检
- 抽 3 条 finding 回读核对：
  1. GAPC16-P2-001 V2RateLimitFilter.java:104-107 — 回读确认 catch (RuntimeException) 块在 line 104-107，含 chain.doFilter()。✓
  2. GAPC16-P3-001 V2SecondhandSocialController.java:212-214 — 回读确认 if (key == null) 块在 line 212-214，且 requireIdempotencyKey 在 line 148。✓
  3. GAPC16-P3-002 V2RiderProfileController.java:112-116 — 回读确认四个 new ErrandRiderEarningsBucket(..., "CNY") 在 line 112-116。✓
- ledger 文件数：45 行数据 = 清单 45 文件。✓
- 无"读目录当读文件"：每个文件均通过 Read 工具打开并读到 [End of file.]。✓
