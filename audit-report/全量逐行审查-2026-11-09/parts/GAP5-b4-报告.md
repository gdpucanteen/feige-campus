# GAP5-b4 残差补读 逐行审查报告（L1）

> 审查范围：`_inventory/GAP5-b4.txt` 所列 45 文件，按 `start+1` 读到真实末行；时间 2026-11-09；基准 HEAD cc65c494c + 工作树改动
> **P0 口径假设：三条业务线（二手/跑腿/论坛社区）全量上线**（用户尚未确认上线范围，按最严口径）

**45 文件共 11960 行，实读 674 行，缺口 0**（其中 4 个 `coverage/favicon.png` 为二进制构建产物共 48 行，按文件存在性确认、不逐行审；文本实读 626 行）。

## 1. 结论摘要
- 覆盖：清单 45 文件，完整读 45，部分读 0，未读 0
- 发现：P0 0 / P1 0 / P2 0 / P3 1；A 1 / B 0 / C 0
- 一句话判断：本批为残差尾部补读，主体是 SQL 迁移收尾、Java 私有辅助方法、前端 `</style>` 样式结尾与测试用例闭合，未发现阻断上线问题；唯一 P3 是低码 schema 危险内容扫描的黑名单可被混淆绕过。

## 2. 最致命的 3 条
本批无 P0/P1。按严重度排序仅 1 条：
1. [GAP5-P3-001] `server-v2/feige-platform/src/main/java/com/feige/v2/platform/lowcode/LowcodeSchemaPrecheck.java:752` — 危险 URL/内容扫描为黑名单子串匹配，可被空白/实体混淆绕过。

## 3. 逻辑正确性判读
- **状态机**：V162 `banned_until` 仅挂 DISABLED、不引入 `banned TINYINT` 双真源；V166 `outcome` 仅 CLOSED 行有值、历史行不臆造；V161 `settled_at` 仅 SETTLED 行有值；V163 `audience` 封闭枚举（ALL/VERIFIED_ONLY），BOARD_ONLY 因无成员事实源直接拒。均闭合。
- **并发/幂等/事务**：`InMemoryRepositories.requireCas`（604-611）校验期望版本与 nextVersion=expected+1，不符抛 OPTIMISTIC_LOCK_CONFLICT；`PageSkinStore.casUpdate` 与 `NavConfigStore` 同构；`JooqActivityRepositoryTest` 断言结算同语句写 state+settled_at+version，不拆两条 UPDATE。
- **金额账务**：残差尾部无金额计算。`apps/admin/src/v2/views/users/index.spec.ts:626` 断言时间线事实含 `¥8.00`（两位小数），证明管理端金额展示已按两位小数落地。
- **租户越权**：残差尾部无越权读写路径；`StudentVerification.toString`（218）用 `studentNumber.maskedValue()`，PII 不进日志。
- **失败态降级**：`alertbridge` `/ready` 在告警配置缺失或上次投递失败时显式不健康（fail-closed，不误报成功）；`transports.spec` 验证 `track()` 在 reportEvent 缺失时落 console.warn 而非静默丢弃。
- **契约**：`route-registry.validateSchemaRoutes`（269-283）按 actionType 分发校验 navigate/native-business-action/form-submit；`style-spec.SPEC_BY_KEY`（108）未登记键返回 undefined，调用方须显式处理。
- **可观测性**：残差尾部无吞异常点。

## 4. 功能完备性缺口
本批为残差补读，未发现"能不能上线做生意"的功能性缺口。前端四个大页（users/index.vue、chat/index.vue、search/index.vue、dm-list/index.vue）的残差尾部均为 `<style>` 收尾，重复提交锁/失败回滚/二次确认等交互逻辑位于 1..start 区间，已由前序批次覆盖；本批未见这些尾部引入新的提交锁或确认缺口。

## 5. findings 明细
- **[GAP5-P3-001] LowcodeSchemaPrecheck.java:751-753** — 问题：`scanDangerous` 对文本节点用 `value.contains("javascript:")` 等黑名单子串判断（已 toLowerCase），未做 URL scheme 白名单；`java\tscript:`、`&#106;avascript:`、`data:image/svg+xml,...` 不含字面 `javascript:` 的载荷可绕过。影响：低——低码 schema 由管理端运营编辑（可信人员），此为纵深防御预检；运营账号失陷或误粘贴外链时漏过的危险 URL 在端上渲染仍可能触发脚本。建议：对 href/src 类字段改 scheme 白名单（仅 http/https/相对路径，拒 data:/javascript:/blob:），补混淆用例测试。处置 A。证据：`if (value.contains("javascript:") || value.contains("vbscript:") || value.contains("data:text/html") || value.contains("<script")) issues.add("Schema 包含危险内容");`

## 6. 覆盖账本摘要
45 文件全部 `完整读` 至末行，无部分读/未读。`read_to_line` 均等于各文件真实末行（已用 `[IO.File]::ReadAllLines` 复核行数，与清单 `lines` 列完全一致）。异常项：4 个 `coverage/favicon.png` 为测试覆盖率构建产物（二进制），按文件存在性确认，不逐行审。详见 `GAP5-b4-ledger.csv`。

## 7. 旧结论复核
本批未携带需复核的旧结论条目。GAP3-page-editor 已完整覆盖 `page-editor-v3/index.vue`（4434 行）与 `index.spec.ts`（2035 行）；本批清单不含这两个文件，仅含 `fallback-canvas.ts`（残差 172-191），已自读至末行，与 GAP3 无重叠冲突。

## 8. 死代码与半成品清单
- 4 个 `packages/*/coverage/favicon.png`（api-core、api-core/lcov-report、ui、ui/lcov-report，各 12 行）为测试覆盖率 HTML 报告的 favicon，属构建产物被提交进仓库，非源码。建议由仓库卫生切片评估是否 `.gitignore` + 移除，本批不重复出 finding。
- 其余文件均有调用路径（迁移被 Flyway 执行、端口接口被 infrastructure 实现、spec 被 vitest 运行、nginx include 被 conf.d 引用），无死代码。

## 9. 本次审不出结论的问题
- 低码 schema 在端上实际渲染时是否对 href/src 做了输出编码/沙箱属性（`rel="noopener"`、iframe sandbox），需 L3 真机渲染验证；本批仅见服务端预检，未见端上渲染层。
- `fullchain.pem` 为本地自签证书，生产 TLS 是否替换为真证书、私钥是否仅在部署环境注入，需 C 类环境验证。

## 10. 自检
抽 3 条回读核对：
1. GAP5-P3-001 → 重读 LowcodeSchemaPrecheck.java:751-753，原文 `value.contains("javascript:")` 属实，行号正确。
2. 金额两位小数 → 重读 users/index.spec.ts:626，原文 `expect(values).toContain('¥8.00')` 属实。
3. PII 脱敏 → 重读 StudentVerification.java:218，原文 `studentNumber.maskedValue()` 属实。
ledger 行数比对：45 行 ledger 对应清单 45 行，无缺；无"读目录当读文件"。
