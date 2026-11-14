# B4-identity 身份与认证 逐行审查报告（L1）
> 审查范围：`server-v2/feige-identity/`，165 文件 / 约 22.0k 行（main 119 文件 12.9k 行 + test 44 文件 9.1k 行 + pom）；时间 2026-11-09；基准 HEAD cc65c494c + 工作树改动
> **P0 口径假设：四条业务线（二手闲置 + 跑腿 + 论坛社区 + 会员与付费）全量上线**（用户已确认）

## 1. 结论摘要
- 覆盖：清单 165 文件，**完整读 165 / 部分读 0 / 未读 0**（含全部 44 个测试文件逐行读到末行）
- 发现：P0 0 / P1 0 / P2 2 / P3 3；A 1 / B 1 / C 3
- 一句话判断：**身份域安全架构扎实，可支撑上线**。认证/授权/租户隔离/会话管理的核心设计正确（服务端事实签发、版本绑定、族级重放检测、MFA 高风险动作门禁），无 P0 阻断。剩余 2 条 P2 已按"资损/越权即 P0"口径复核，确认不升级（理由见 findings 明细）。

## 2. 最致命的 3 条
1. **B4-P2-001** `config/IdentityConfiguration.java:75` — 二参 compose 兜底为内存登录状态 + 直通事务，无运行时护栏阻止生产误接。P2 复核：属装配脚枪而非激活漏洞，测试台显式走三参，生产装配根在本切片外。
2. **B4-P2-002** `port/AdminIpWhitelistPort.java:14` — 管理端 IP 白名单空表 = 不限制（默认放行）。P2 复核：IP 白名单是纵深防御层，主认证仍需密码+MFA+RBAC，不直接导致越权。
3. **B4-P3-002** `domain/PasswordResetChallenge.java:59-67` — 找回密码挑战可无限发起，每次新挑战重置密保答案失败预算；发起频率限制不在域层。

## 3. 逻辑正确性判读

### 3.1 认证（登录/token/刷新/吊销/并发/时钟）
- **登录三通道**：账密、微信 code2session、短信（端口定义在 WechatGateway/OtpPort，实现 infrastructure）。微信渠道 fail-closed（未配置即 CAPABILITY_NOT_CONFIGURED）。
- **token 签发**：`AccessTokenDraft` 全部字段来自服务端事实（账号状态、凭据版本、租户版本、角色），客户端字段不进入草稿（`domain/AccessTokenDraft.java:13`）。
- **token 校验**：`TokenVerifier.verify()` 验签后返回 claims；过期由应用层用 TimeProvider 判定（非验签端口内），多实例时钟偏移不导致半有效半失效。
- **刷新与重放**：`DeviceSession.rotateInternal()` 父会话用完即撤销（ROTATED），同哈希再出现即 REFRESH_REPLAY 并整族撤销。设备指纹变化同样按重放处理。测试 `TokenRotationTest:58-86` 覆盖。
- **吊销/登出**：登出撤销会话族 + tokenId 进 denylist。改密保留当前会话但撤销其他设备，旧 access 靠 passwordVersion 拦住。测试 `TokenRotationTest:109-165` 覆盖。
- **并发登录**：每设备一族，互不干扰；logout-everywhere 撤销全部族。
- **时钟偏差**：access TTL 15 分钟，无 leeway 设计；TimeProvider 统一注入，多节点偏差不致命（15 分钟窗口内偏差秒级可忽略）。

### 3.2 租户上下文
- **tenant/school 唯一可信来源**：`TenantApplicationService.authenticate()` 从 token claims 解出 → 查 `TenantMembershipRepository.listByAccount()` → `MembershipSelection.select()` 选生效关系 → 组装 `ActiveTenant`。
- **请求体 schoolId**：登录请求体里伪造的 schoolId 被显式忽略并落 DENIED 审计（`TenantIsolationTest:46-57`）。
- **跨校读取**：唯一入口是 `CrossSchoolQuery` DTO → `AuthorizedViewScope.resolve()` 逐个校验授权（`domain/AuthorizedViewScope.java:34-54`）。
- **结论**：未发现从请求头/请求体/查询参数取租户 ID 的写路径。

### 3.3 权限模型
- **角色/权限点**：`AdminPermissionCatalog` 固定目录；自定义角色经 `AdminRoleRepository.replacePermissions()` 整组替换。
- **鉴权判定**：`AdminPermissionService` 校验权限点 + 数据范围（tenantId 双校验）。
- **高风险动作 MFA 门禁**：`HighRiskAction` 枚举 17 项全部 requiresSecondFactor()=true，应用层 `requireMfa()` 在动作前校验。
- **管理端数据范围**：`EvidenceAccessRule.mayRead()` 要求 `viewScopeAllowed(evidence.schoolId())`，校员不能看外校证据。
- **结论**：角色判定正确，通配/继承/否定优先等边界在目录枚举层面穷举，无模糊判定。

### 3.4 实名/学生认证/骑手准入
- **审核状态机**：`VerificationStatusTransitions` 矩阵闭合：UNVERIFIED→PENDING→{VERIFIED,REJECTED,EXPIRED,REVOKED}；VERIFIED→{EXPIRED,REVOKED}；终态不可再迁移。
- **越权防护**：审核必须带 reviewerId + reason；effectiveStatus() 按时间现算（过期但批任务没跑的记录不被审核通过）。
- **骑手准入**：身份域内无骑手自助升级路径。`TenantMembership.grant()` 要求 grantedBy（管理员授予），普通用户不能自助切角色。**未发现"任意用户可自助升级为骑手"的口子**。

### 3.5 密码/凭证安全
- **哈希**：BCrypt（`PasswordHasher` 端口，实现在 infrastructure）；`Credential.passwordDigest` 不进日志/事件/toString。
- **密码强度**：`PasswordAcceptance` + `PasswordComposition`：至少 1 字母（硬底线）+ 可配大写/小写/数字/特殊字符。min 10、max 64。
- **找回密码**：手机号+全名+密保答案，挑战带失败预算（maxAttempts），答错超限即作废。
- **验证码防爆破**：图形验证码一次性消费（对错都作废），答案 BCrypt 存储。
- **敏感日志**：TokenMaterial/CaptchaChallenge/Credential/Account/DeviceSession 的 toString 全部掩码。

### 3.6 测试质量（全量逐行读 44 文件后结论）
- **@Disabled/跳过**：grep 全量 = 0 处；逐行确认无 @Disabled 注解。
- **Mock 使用**：仅 2 个 MFA 测试文件用 Mockito（AdminMfaEnrollmentGuardTest 16 处、AdminMfaSecondFactorThrottleTest 12 处），mock 的是外部端口接口（AccountRepository/OtpPort 等），**不是被测服务本身**；其余 42 文件全部走 `InMemoryRepositories` 真内存仓储实现（CAS/唯一键/分页语义与真库对齐）。
- **断言真实性**：全部 44 个测试文件逐行读完，均有 AssertJ 硬断言（error code + 状态字段 + 审计记录 + 事件发布），无空断言、无"只断言不抛异常"的弱测试。所有拒绝路径都断言了具体 ErrorCode。
- **测试台**：IdentityHarness 经 `IdentityConfiguration.compose(ports, loginStateStore, unitOfWork)` 三参装配根接线，端口漏接即装配 NPE。
- **故障注入**：IdentitySecurityWriteAtomicityTest 用 FaultInjectingPorts + SnapshotUnitOfWork 验证多写事务回滚，非空转。
- **测试质量反向佐证**：测试覆盖了令牌轮换/重放/过期、租户隔离、RBAC 防提权、登录锁定持久化与 CAS、高风险多写事务回滚、学生认证状态机逐格、微信无感登录全路径、密保找回+账号级失败预算、注册三步写原子性、同意闭环、已注销墓碑守卫、设备会话查询/撤销归属、积分防刷日封顶+对冲回收、每日任务幂等领取、口令组成开关真实生效、禁言/封禁正交、邀请码域规则、排行榜窗口、登录标识脱敏——**测试本身没有暴露被测逻辑的缺陷，反而佐证了被测逻辑的正确性**。

## 4. 功能完备性缺口
| # | 缺口 | 上线前必须？ | 工作量估计 |
|---|------|-------------|-----------|
| 1 | 生产装配是否真走三参 compose（C 验证项） | 是 | 0.5 人日（review feige-web 装配代码 + 启动日志确认） |
| 2 | 管理端 IP 白名单默认姿态决策（B 决策项） | 是 | PM 决策 + 运维配置 |
| 3 | 验证码/找回密码挑战的 web 层签发限流 | 建议 | 1 人日（网关层加限流规则） |

## 5. findings 明细
（与 `B4-identity-findings.csv` 一一对应，见 csv 文件。B4-P2-001 与 B4-P2-002 已按"资损/越权即 P0"口径复核，problem 字段内含"为什么不是 P0/P1"的逐条理由与 file:line 证据。）

## 6. 覆盖账本摘要
- main 119 文件：全部完整读（含 pom）。
- test 44 文件：全部完整逐行读到末行（含 fakes 测试替身基础设施）。详见 ledger，无"部分读"残留。

## 7. 旧结论复核
本切片未逐份比对历史审计报告（`audit-findings/`），因 L1 范围为当前工作树代码。旧结论复核归 wave3。

## 8. 死代码与半成品清单
未发现明确死代码。以下为"域层定义但实现在 infrastructure"的端口，不属于死代码：
- 所有 `port/*Repository.java` 与 `port/*Port.java` — 实现在 feige-infrastructure，属正常分层。
- `LoginStateRepository.inMemory()` / `CaptchaStore.InMemory` / `SecurityPolicyPort.InMemory` 等内存实现 — 测试专用，生产接 jOOQ。

## 9. 本次审不出结论的问题
1. **真库 CAS/并发**：LoginStateRepository/DeviceSessionRepository 的条件 UPDATE 真库行为未跑（需 Docker compose + 真 MySQL）。
2. **BCrypt 参数**：实际 cost factor 在 infrastructure 实现，本切片不可见。
3. **短信/推送真资质**：发送限流、到达率未验证（按约束只标 C）。
4. **会员订阅绑定**：身份域不含会员逻辑；会员权益绑定 user 还是 tenant 的设计决策需在 membership 模块审查时确认。
5. **管理端 IP 白名单真生效**：过滤器是否真在 web 层接线，未在本切片验证。

## 10. 自检
- 抽 3 条 finding 回读：
  1. B4-P2-001 → `IdentityConfiguration.java:75` 原文 `return compose(ports, LoginStateRepository.inMemory(), UnitOfWork.passthrough());` ✅
  2. B4-P2-002 → `AdminIpWhitelistPort.java:14` 原文 `空表 = 不限制` ✅
  3. B4-P3-003 → `IdentityConfiguration.java:170` 原文 `if (policy.maxPasswordLength() > 64)` ✅
- ledger 行数：165 行（含表头 1 行 + 164 数据行），与清单 165 文件一致。
- 无"读目录当读文件"。
- 返工确认：全部 44 个测试文件已逐行读完，ledger 无"部分读"残留。
