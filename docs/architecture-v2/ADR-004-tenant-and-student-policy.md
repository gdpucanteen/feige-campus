# ADR-004 租户上下文与学生认证访问策略

- 状态：Accepted
- 日期：2026-09-18
- 决策者：架构负责人、安全/合规负责人、PM、后端负责人
- 关联：主执行文档 §1.3 条件 4/5、§5.2、附录 B Task 4 / Task 9；审计复核仍成立的 P0"主页/搜索出口不做匿名掩码"

## 背景

V1 同时存在三个互相混淆的"学校"概念：JWT 里的 `schoolId`、小程序本地 `auth.setSchoolId(...)`（切校不刷新
JWT）、请求参数里的 `schoolId`。租户收窄靠静态表名清单推断。结果是"客户端字段能影响数据租户"。

内容可见性也没有统一入口：认证判断散落在详情、列表、搜索、ES、Redis、分享、评论、通知、WebSocket 各处，
`alumniOnly` 与学生认证语义混用。清点确认匿名内容在用户主页与搜索出口不做掩码（真实 userId 外泄）。

## 决策

1. 四个概念在类型层面分离：`AccountHomeSchool`（归属）、`ActiveTenant`（服务端签发的安全租户）、
   `AuthorizedViewScope`（显式授权的跨校读取集合）、`ContentSchool`（内容事实归属，不由请求覆盖）。
   实现为 `contracts.tenant.ActiveTenant` + `ActorRole`，任何写路径只认 `tenantId()`。
2. 普通请求体/查询参数**不接受** `schoolId` 参与安全判定（契约门禁
   `packages/api-contract/tests/contract.spec.ts` 断言 requestBody 不含 `schoolId`；
   ArchUnit 阻断 Controller 读原始学校参数决定权限）。跨校读取只有显式命名的读接口，且必须过
   `viewScopeAllowed(...)` 并落 `operation_audit`。
3. 切校是服务端动作：校验 `tenant_membership` 授权 → 签发新 `ActiveTenant` 并递增 `tenantVersion`；
   旧 token 因版本不匹配失效（`TENANT_SWITCH_NOT_ALLOWED` / `AUTH_TOKEN_REVOKED`）。
4. `ContentAccessPolicy` 是唯一判定入口：`canRead` / `canList` / `canInteract` / `mask`，
   输入只有服务端组装的 `ViewerAccess` + `ContentVisibilitySnapshot` + `SchoolAccessPolicyMode`。
   八个出口（详情、列表/主页、搜索与 ES、分享、评论与楼中楼、通知正文、WebSocket 正文、AI 摘要/RAG）
   必须调用同一实现；`AccessDecision.excerpt` 在被拒时只允许占位文案，不得泄漏任何正文字节。
5. 学校策略三档：`OFF` / `VERIFIED_ONLY` / `VERIFIED_SAME_SCHOOL`；认证状态
   `UNVERIFIED/PENDING/VERIFIED/REJECTED/EXPIRED/REVOKED`。内容与评论写入时固化
   immutable visibility snapshot + 当时的 `policy_version`；策略变更走事件驱动缓存失效与 ES 重索引，
   不追溯改写历史事实。
6. 缓存 key 必含 `tenantId + policyVersion + viewerVerificationClass`
   （`ContentCacheKeyFactory`，纯字符串域，无 Redis 依赖，可单测）。ES 文档只存允许检索的脱敏字段，
   查询前施加 policy filter，而不是取回后再过滤；ES 不可用时 MySQL 降级路径执行同一策略。
7. 学号只存密文 + HMAC 索引；证明材料走签名 URL 与独立 ACL。`alumniOnly` 与年龄/未成年人字段
   只允许出现在一次性 ETL 映射里，V2 表、DTO、缓存、前端与策略均不保留。
8. 匿名内容在所有出口返回稳定 `authorPseudonymId`，任何响应/事件/缓存 key 不得出现真实 `authorId`。

## 后果

- 正面：越权与可见性旁路变成可用矩阵穷举测试的东西（`StudentContentVisibilityTest` 三档策略 ×
  六种认证状态 × 同校/异校 × 八个出口）；缓存与索引的正确性可由 key 结构证明。
- 负面：所有读路径都必须携带 `ViewerAccess`，改造面覆盖搜索、通知、WS、AI；策略判定成为性能热点，
  需要快照与缓存配合。
- 风险：新增出口忘记接入策略 = 直接 P0。约束是新增 REST/WS/SSE/AI 出口时必须复用同一
  `ContentAccessPolicy`，否则契约与代码评审不予通过。

## 拒绝的替代方案

- 继续用拦截器 + 表名黑名单：正确性依赖"有人记得改清单"，不可证明。
- 在 SQL/ES 查询里各自加过滤条件：与现状同构，旁路问题会重演。
- 保留 `schoolId` 字段做"过渡兼容"：违背 0A 节，等于承认客户端可以影响安全租户。
