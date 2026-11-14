# GAPB24 server-v2 REST 测试类补缺段 逐行审查报告（L1）
> 审查范围：server-v2/feige-web/src/test/java/com/feige/v2/web/rest/ 下 42 个测试类 / 约 11,728 行；时间 2026-11-09；基准 HEAD cc65c494c + 工作树改动
> **P0 口径假设：三条业务线（二手/跑腿/论坛社区）全量上线**

## 1. 结论摘要
- 覆盖：清单 42 文件，完整读 42，部分读 0，未读 0
- 发现：P0 0 / P1 0 / P2 0 / P3 5；A 5 / B 0 / C 0
- 一句话判断：本切片全部是交付层（REST 控制器）MockMvc 测试，测试质量整体高（ArgumentCaptor、fail-closed、幂等键、租户隔离、跨校拒绝均有钉住），无阻断上线问题；5 条 P3 均为测试文档/桩代码整洁度问题，不影响测试有效性。

## 2. 最致命的 3 条
本切片无 P0/P1/P2。最严重 3 条均为 P3：
1. [GAPB24-P3-001] server-v2/feige-web/src/test/java/com/feige/v2/web/rest/messaging/V2NotificationControllerTest.java:235 — @DisplayName 写"→ 503，不塞进 SYSTEM 蒙过去"，但同测试 244-245 行断言 200 OK + category=SYSTEM，文档与断言相反。
2. [GAPB24-P3-002] server-v2/feige-web/src/test/java/com/feige/v2/web/rest/media/V2MediaControllerTest.java:46 — 类级 @DisplayName 写"直传登记诚实 503"，但 142 行起的 createMediaReturnsUploadSlot() 实际断言 201 Created + 真实 uploadUrl，类级文案停留在直传登记尚为 503 的旧版本。
3. [GAPB24-P3-003] server-v2/feige-web/src/test/java/com/feige/v2/web/rest/identity/V2IdentityEndpointTest.java:268-270 — `.thenThrow(...).thenReturn(CursorPage.empty())` 链式打桩，方法仅被调用一次，thenReturn 分支不可达。

## 3. 逻辑正确性判读
本切片为测试代码，按 3.1.8（测试质量）判读：
- **是否真断言**：所有用例均有 jsonPath 值断言 + ArgumentCaptor 断言服务层入参，无空断言。
- **是否 mock 掉被测逻辑**：mock 全部打在应用服务/领域服务边界，控制器本身为 standalone 真实实例（含真认证过滤器 + 真 RestErrorHandler），未 mock 控制器。
- **是否有 @Disabled/假设跳过**：未发现 @Disabled 或 assumeTrue 跳过。
- **状态机/金额/租户越权**：测试本身覆盖了租户隔离（TENANT_MISMATCH 403）、跨校拒绝、幂等键必填（缺键 400）、fail-closed 503、CAS 冲突 409、金额 Money 透传、状态词表翻译，这些断言方向正确。
- **失败态**：CAPABILITY_NOT_CONFIGURED → 503、RESOURCE_NOT_FOUND → 404、ACCESS_DENIED → 403、CONFLICT → 409 均有对应用例，未发现把异常吞掉当成功的测试。

## 4. 功能完备性缺口
本切片只审测试代码，不审生产功能。测试覆盖面上：
- 每条路由均有 happy path + 未认证 401 + 错误码路径，覆盖充分。
- 未发现"只测 happy path 不测异常"的盲区。
- 工作量：无（P3 整洁度，可随手修）。

## 5. findings 明细
- GAPB24-P3-001（A）：V2NotificationControllerTest.java:235。@DisplayName 与断言相反。影响：后续维护者读 DisplayName 会误以为未知类目动作应返回 503。建议：把 DisplayName 改为"契约里没有归属类目的动作 → 归 SYSTEM，不 503"。
- GAPB24-P3-002（A）：V2MediaControllerTest.java:46。类级 DisplayName 停留在旧版本。建议：类级文案改为"签名下载已接线，直传登记 201 发预签名位"。
- GAPB24-P3-003（A）：V2IdentityEndpointTest.java:268-270。不可达 thenReturn 桩。建议：删掉 `.thenReturn(CursorPage.empty())`。
- GAPB24-P3-004（A）：V2ErrandOrderControllerTest.java:847-848。@ParameterizedTest 跑 6 次，其中 GET /orders 和 GET /open 的 401 断言在每次迭代都重复执行 6 次。建议：把这两条 GET 401 断言拆到单独的 @Test 方法。
- GAPB24-P3-005（A）：V2DirectMessageControllerTest.java:249。@DisplayName "historical secondhand conversation remains writable after listing is unavailable" 为英文，本类其他 DisplayName 均为中文。建议：翻译为中文。

## 6. 覆盖账本摘要
- 42 文件全部完整读到末行。
- 两个补缺段文件实际行数远超清单标注（MyPermissionsEndpointTest 清单标 59 行实际 139 行；PaymentCallbackControllerTest 清单标 87 行实际 266 行），start=80/180 段已读完，实际末行分别为 139/266。
- 其余 40 文件从第 1 行读到末行。
- 无部分读、无未读。

## 7. 旧结论复核
本切片为补缺段（GAP），未携带旧结论标记，不涉及旧结论推翻。

## 8. 死代码与半成品清单
- 无独立死代码文件。V2IdentityEndpointTest.java:270 的 thenReturn 桩为不可达代码（见 P3-003）。

## 9. 本次审不出结论的问题
- 测试为 standalone MockMvc，不起真容器、不连真库。控制器与应用服务之间的真实接线（如 Spring Security 过滤器链顺序、JSON 序列化器与 application.yml 是否一致）需 L3 运行时验证。
- V2CommerceEndpointHarness / V2TradeEndpointHarness 等共享台架不在本切片清单内，其正确性由其他切片覆盖。

## 10. 自检
- 抽 3 条回读：
  1. P3-001：回读 V2NotificationControllerTest.java:235-247，DisplayName=235 行，断言 isOk=244 行，category=SYSTEM=245 行，成立。
  2. P3-002：回读 V2MediaControllerTest.java:46，类 DisplayName="直传登记诚实 503"，成立。
  3. P3-003：回读 V2IdentityEndpointTest.java:268-270，链式 thenThrow→thenReturn，方法仅在 271 行调用一次，成立。
- ledger 42 行 = 清单 42 行，无遗漏。
- 确认无"读目录当读文件"：每个文件均用 Read 工具逐行打开。
