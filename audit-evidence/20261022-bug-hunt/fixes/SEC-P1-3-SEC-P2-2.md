# 修复证据：SEC-P1-3（私信租户闸）+ SEC-P2-2（Admin IP 白名单 fail-open / 删最后一条）

- 日期：2026-10-22
- 任务：task-48（来源 `audit-evidence/20261022-bug-hunt/security.md`）
- 基线：`HEAD=776d0ac4` + 当前工作树；未 git commit；未改 money/identity/前端文件。
- 证据日志目录：`audit-evidence/20261022-bug-hunt/fixes/logs/`
- 说明：两个修复是独立改动；除任务列出的两个主文件外，新增了**同模块**的接线改动（`feige-web/src/main/java/.../config/V2WebConfiguration.java`）和一处**同模块**测试适配（`V2AdminSecurityController` 构造器多一个 `require-configured` 参数），范围仍限 feige-web/feige-social。

---

## A. SEC-P1-3（租户闸部分）：`sendIn` 写入前补会话租户校验

### 改动
- `server-v2/feige-social/src/main/java/com/feige/v2/social/application/DirectMessageApplicationService.java:395-405`
  - 在 `conversation.requireParticipant(actorId)` 之后、`send(...)` 之前新增：
    `ctx.tenant().requireSameTenant(conversation.tenantId());`
  - 与同文件 `markRead`（`:425-427`）、`revoke`（`:449-450`）同口径：跨租户按 `TENANT_MISMATCH`（403）拒绝，不新造错误码。
- 测试：`server-v2/feige-social/src/test/java/.../application/DirectMessageApplicationServiceTenantGateTest.java`
  - 新增 `sendInRejectsCrossTenantConversation`：切校用户拿旧校 `conversationId` + 新校令牌 `sendIn` →
    抛 `TENANT_MISMATCH`（消息含“与当前租户”），并 `verify(messages, never()).insertIfNew(any())`、
    `verify(conversations, never()).insert(any())` 证明拒绝发生在任何写入之前。

### 行为对比
| 场景 | 修复前 | 修复后 |
|---|---|---|
| 切校后持新校令牌发送旧校 conversationId | 参与者校验通过，`send()` 按新租户重新 `open`（请求会话与落点脱耦，可能写到别的会话/语义漂移） | 403 `TENANT_MISMATCH`，不产生消息 |
| 同租户正常发送 | 正常 | 正常（既有 send 测试全绿） |

### 本轮不做（残余风险，已登记）
- **WS 帧复验**：`ChatWebSocketHandler` 握手时缓存 `ActiveTenant`，每帧不重查账号状态/封禁/租户/会话吊销；
  帧通道也未接入 `dm-send` 限流与写冻结闸门。属更大改动（需会话状态源与限流/闸门接线），本轮**未做**。
  残余风险：封禁/撤权不能即时切断已建立长连接；WS 可绕过 dm-send 限流与停写窗口。
  建议后续：每帧（或周期）重解析账号/租户/会话状态、吊销即关闭；帧发送接同一限流与写闸门。

---

## B. SEC-P2-2：Admin IP 白名单 require-configured=true 时运行期 fail-closed；禁止删最后一条

### 改动
1. `server-v2/feige-web/src/main/java/com/feige/v2/web/security/CachingAdminIpWhitelistMatcher.java`
   - 新增 `requireConfigured`（构造器重载；旧构造器默认 false 保持兼容）。
   - `require=true` 时：
     - 库为空 → 不再返回 `Matcher.EMPTY`（`:92`）：有上次成功快照继续按旧快照执行，无快照抛 `IllegalStateException`（fail-closed）；
     - 读库失败（`:101`）：有快照用快照（仍在执行白名单），无快照抛异常并置 `failClosedUntilMillis` 节流（`:111`），避免故障期每请求打库；
     - `require=false` 保持旧语义：空表/读失败无快照 → EMPTY 放行（可用性优先，`:107`）。
2. `server-v2/feige-web/src/main/java/com/feige/v2/web/security/AdminIpWhitelistFilter.java`
   - 新增 `requireConfigured` ctor；`:75-95`：matcher 取不到时，`require=true` 记 ERROR + 标准 403 envelope（fail-closed），
     `require=false` 维持旧行为放行；拒绝逻辑抽成 `deny()`（`:103`）。
3. `server-v2/feige-web/src/main/java/com/feige/v2/web/rest/admin/V2AdminSecurityController.java`
   - 构造器新增 `@Value("${feige.v2.admin.require-configured:false}")`（`:63-77`）；
   - 删除接口 `:179-206`：`require=true` 且目标存在且全表仅 1 条 → `CONFLICT`(409) 拒绝，提示“先新增替代 CIDR 再删 / 显式关闭开关”；
     不存在的 id 仍 404；多条/旧语义（false）照常删除。
4. 接线：`server-v2/feige-web/src/main/java/com/feige/v2/web/config/V2WebConfiguration.java:94-120`
   - `adminIpWhitelistFilter` bean 增加 `@Value("${feige.v2.admin.require-configured:false}")`，同时传给 matcher 与 filter。
   - 开关沿用 R-13 已有配置：`application.yml` base 默认 false、prod profile 覆盖 true；**未改 yml**。

### 测试（新增/扩展）
- `server-v2/feige-web/src/test/java/.../security/CachingAdminIpWhitelistMatcherTest.java`（+4 条）
  1. require=true 读库失败无缓存 → 抛 fail-closed 异常；
  2. require=true 空表无缓存 → 抛 fail-closed（不再解释成“不限制”）；
  3. require=true 有上次快照 → 读库失败后仍按旧快照执行（白名单内 allow、白名单外 deny）；
  4. require=false 旧语义 → 读库失败无缓存仍 EMPTY 放行（不误伤可用性）。
- `server-v2/feige-web/src/test/java/.../security/AdminIpWhitelistFilterTest.java`（+2 条）
  1. require=true + matcher 不可用 → 403 fail-closed、不进链、信封含 ACCESS_DENIED；
  2. require=false + matcher 不可用 → 旧语义放行。
- `server-v2/feige-web/src/test/java/.../rest/admin/V2AdminSecurityControllerTest.java`（+3 条，并适配构造器）
  1. require=true 删除最后一条 → 409 CONFLICT 且 `verify(delete, never())`；
  2. require=true 但有多条 → 允许删除（204，delete 被调用）；
  3. require=false 删除最后一条 → 仍允许（204，旧语义不误伤）。

### 行为对比
| 场景 | 修复前 | 修复后（require=true） |
|---|---|---|
| 运行期库抖动、无缓存 | matcher 返回 EMPTY → 管理端对全网放行 | 403 fail-closed（filter 捕获上抛）；有旧快照则继续执行旧白名单 |
| 运行期表被清空 | 下一轮重载后 EMPTY 放行 | 有旧快照继续执行；无快照 403；API 删除最后一条直接 409 |
| dev/staging（require=false） | 空表/读失败放行 | 不变（可用性优先） |

---

## 验证命令与结果（均在 `server-v2/`，日志见 `logs/`）

| # | 命令 | 结果 |
|---|---|---|
| 1 | `mvn -B -ntp -pl feige-social,feige-web -am -Dmaven.test.skip=true install` | BUILD SUCCESS（10 模块；含本次改动编译）`logs/sec48-install.log` |
| 2 | `mvn -B -ntp -pl feige-social test` | **117 tests / 0 fail / 0 err / 0 skip**；BUILD SUCCESS `logs/sec48-social.log` |
| 3 | `mvn -B -ntp -pl feige-web test -Dtest=AdminIpWhitelistFilterTest,CachingAdminIpWhitelistMatcherTest,V2AdminSecurityControllerTest -Dsurefire.failIfNoSpecifiedTests=false` | **20 tests / 0 / 0 / 0**；BUILD SUCCESS `logs/sec48-web.log` |
| 4 | `mvn -B -ntp -pl feige-social,feige-web test`（两模块全量） | **921 tests / 0 / 0 / 0**；BUILD SUCCESS `logs/sec48-social-web-full.log` |
| 5 | `mvn -B -ntp -Pci verify -DskipTests -pl feige-social,feige-web -am` | BUILD SUCCESS（SpotBugs 全模块 Error size 0 / No errors/warnings）`logs/sec48-ci-verify.log` |
| 6 | `mvn -B -ntp -pl feige-bootstrap -am test -Dtest=V2ModuleArchitectureTest -Dsurefire.failIfNoSpecifiedTests=false` | **9 tests / 0 / 0 / 0**；BUILD SUCCESS `logs/sec48-archunit.log` |
| 7 | `node scripts/v2/assert-v2-only.mjs` | 通过（files_scanned=2225, hits=0）`logs/sec48-gate-assert.log` |
| 8 | `node scripts/v2/check-contract-sync.mjs` | 通过：A 侧无断链、未登记差异 0 `logs/sec48-gate-contract.log` |
| 9 | `node scripts/v2/check-gate-runtime.mjs --json` | exit 0 `logs/sec48-gate-runtime.log` |

注：运行前 `Get-Process java` 复核无并发 mvn，避免 R-22 并发互踩；测试期间未触碰并行 WIP 的 `JooqSecondhand*Repository*` 修改。

## 残余风险 / 未验证
1. **SEC-P1-3 的 WS 部分未修**（见 A 节）：WS 帧不做账号/租户/封禁复验，也未接 dm-send 限流与写冻结——需后续任务。
2. **运行期行为只做了单测验证**：`require=true` 的真实部署（prod profile）需在 staging 验证“库断 → 管理端 403 / 库恢复 → 自动恢复”的实际表现；
   多副本下各副本各自缓存，故障期间可能短暂不一致（与既有 5s 缓存模型一致，未新增一致性机制）。
3. **删除最后一条的并发窗口**：两个并发 DELETE 各自读到“2 条”时都可能通过检查（先检查后删），
   最坏结果仍是空表；缓存的旧快照 + 无快照 fail-closed 能阻止“空表=放行”，但若两请求分别删掉各自目标且都看到 size=2，
   下一次重载将进入 fail-closed（管理面需要 SQL 恢复）。如需强一致可改为仓储侧条件删除（`DELETE ... WHERE (SELECT COUNT(*)) > 1`）。
4. `require=false` 的旧语义保留，故 dev/staging 的 fail-open 依旧存在——这是刻意兼容；prod 启动校验 + `require=true` 覆盖。
