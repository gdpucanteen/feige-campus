# Bug 归因分析与系统性预防方案

> **编制**: Engineer A  
> **日期**: 2026-08-28  
> **范围**: Role A（认证/拦截器/安全工具类）45 个 Bug + 编译历史遗留  
> **目标**: 找到每个 Bug 的根本原因，制定工程级预防措施，杜绝同类问题再次发生

---

## 一、Bug 根因分类总览

### 根因统计

| 根因类别 | Bug 数量 | 占比 | 典型 Bug |
|---------|---------|------|---------|
| A. 密钥/凭证硬编码 | 8 | 18% | #197, #204, #207, #46, #101 |
| B. 安全配置缺失（白名单/暴露面） | 6 | 13% | #47, #195, #208, #210 |
| C. 加密算法选择不当 | 4 | 9% | #193, #206, #46, #101 |
| D. 认证/鉴权逻辑缺失 | 7 | 16% | #43, #44, #48, #49, #50, #188, #189 |
| E. 并发/原子性缺陷 | 5 | 11% | #199, 编译遗留(int!=null, last()参数) |
| F. 输入校验/输出净化缺失 | 5 | 11% | #51, #52, #198, #205 |
| G. 线程安全/资源泄漏 | 3 | 7% | #215, #211, #212 |
| H. 调试代码/依赖兼容遗留 | 5 | 11% | #196, ShedLockConfig, AITokenService |
| I. Token 类型隔离/2FA 缺失 | 3 | 7% | #102, #45, #44 |

### 优先级分布

```
P0 (致命): 6 个 — 必须在 CI 中硬性拦截
P1 (高危): 11 个 — 需要代码审查 + 自动化检测
P2 (中危): 15 个 — 需要代码规范约束
P3 (低危): 13 个 — 需要工具链检测
```

---

## 二、逐类归因分析与预防措施

### A. 密钥/凭证硬编码（#197, #204, #207, #46, #101）

#### 根因

| Bug | 问题 | 深层原因 |
|-----|------|---------|
| #197 | HMAC密钥直接写在Java源码中 | 开发者知道 `@Value` 方案但注释掉了，图方便走捷径 |
| #204 | 8组微信APPID/SECRET硬编码 | 多租户配置未抽象，多个学校密钥直接写在Controller中 |
| #207 | 所有生产密钥明文 | 环境分离缺失，开发配置直接带入生产 |
| #46/#101 | JWT密钥过短(< 32字节) | 密码学知识不足，不知道HMAC-SHA256要求密钥至少256位 |

#### 预防措施

1. **CI 密钥扫描**: 集成 GitLeaks/TruffleHog 扫描所有 PR
2. **启动时密钥校验**: `ProductionSecurityValidator` 在 prod profile 下校验密钥非空、非默认值，不通过则**抛异常阻止启动**
3. **密钥长度运行时校验**: `JwtUtils` 构造函数校验 HMAC 密钥 ≥ 32 bytes
4. **PR 模板安全检查项**: 修改密钥相关代码时必须说明密钥来源

### B. 安全配置缺失（#47, #195, #208, #210）

#### 根因

| Bug | 问题 | 深层原因 |
|-----|------|---------|
| #195 | 26个路径排除拦截器 | **白名单膨胀**: 开发时遇到401就加白名单，只增不减 |
| #47 | 内部API无鉴权 | **信任边界缺失**: 认为内网就是安全的 |
| #208 | Swagger生产暴露 | **开发工具未隔离**: Swagger是开发工具，不应在生产暴露 |
| #210 | TestController生产暴露 | **测试代码遗留**: 测试Controller忘记删除或加 @Profile |

#### 预防措施

1. **白名单数量门禁**: CI 脚本统计 `permitAll()` 数量，超过 10 个报错
2. **生产环境启动校验**: `ProductionSecurityValidator` 检查 Swagger 是否暴露
3. **`@Profile` 强制**: 所有开发工具类必须标注 `@Profile("dev")` 或 `@ConditionalOnProperty`
4. **内部API denyAll**: `/api/internal/**` 在 SecurityConfig 中配置为 `denyAll()`，仅靠网络隔离

### C. 加密算法选择不当（#193, #206, #46, #101）

#### 根因

| Bug | 问题 | 深层原因 |
|-----|------|---------|
| #193 | RSA使用ECB模式(无OAEP) | 直接用 `Cipher.getInstance("RSA")` 使用默认不安全模式 |
| #206 | RSA签名和加密算法混用 | 不理解签名和加密的区别 |
| #46/#101 | JWT密钥强度不足 | 不知道HMAC密钥长度要求 |

#### 预防措施

1. **加密算法白名单**: CI 脚本扫描 `Cipher.getInstance(...)` 调用，禁止裸 `RSA` 或 `PKCS1Padding`
2. **密钥长度运行时校验**: 构造函数中校验，不足则抛异常

### D. 认证/鉴权逻辑缺失（#43, #44, #48~#50, #188, #189）

#### 根因

| Bug | 问题 | 深层原因 |
|-----|------|---------|
| #188 | WebSocket完全无认证 | **新协议盲区**: WebSocket不走HTTP拦截器，被遗漏 |
| #189 | 共享Session Map覆盖 | **并发设计缺陷**: 多Endpoint共享Map，Key碰撞 |
| #48 | IDOR防护不完整 | **信任前端传参**: userId从前端获取而非从JWT提取 |
| #49 | 鉴权注解混用 | **技术栈迁移残留**: 旧拦截器和新Spring Security共存 |
| #50 | schoolId从前端获取 | **多租户隔离缺失**: schoolId应从JWT提取 |
| #43 | RefreshToken无Rate Limit | **限流盲区**: 只限流了登录，忘了刷新Token |
| #44 | Token黑名单不完整 | **注销闭环缺失**: JWT无状态但没有主动吊销 |

#### 预防措施

1. **所有协议统一认证**: HTTP(JwtAuthenticationFilter) + WebSocket(JwtHandshakeInterceptor)都校验JWT
2. **userId只从JWT提取**: `SecurityUtils.getCurrentUserId()` 从request attribute获取，禁止前端传userId
3. **RateLimit全覆盖**: CI脚本检查所有`@PostMapping`端点是否有`@RateLimit`
4. **Token黑名单**: 注销/封禁时加入Redis黑名单

### E. 并发/原子性缺陷（#199, +编译遗留）

#### 根因

| Bug | 问题 | 深层原因 |
|-----|------|---------|
| #199 | 积分操作读取-修改-写回非原子 | 先SELECT再UPDATE在并发下会Lost Update |
| 编译遗留 | `int != null` 比较 | Java基本类型int不能为null，类型系统理解不足 |
| 编译遗留 | `wrapper.last("LIMIT {0}", safeSize)` | MyBatis-Plus的`last()`只接受String，API理解不足 |
| 编译遗留 | 重复方法声明 | 手工合并冲突，接口中重复声明同一方法 |
| 编译遗留 | 接口方法缺少实现 | 接口先行，实现遗漏 |

#### 预防措施

1. **原子SQL强制**: 代码规范要求所有 `+1/-1` 操作必须用 `setSql("col = col + ?")`，禁止SELECT-then-UPDATE
2. **编译门禁**: CI中 `mvn compile` 作为第一步，编译失败立即拒绝PR
3. **`@Override` 强制**: 使用`@Override`注解，编译器会检查接口方法是否都有实现

### F. 输入校验/输出净化缺失（#51, #52, #198, #205）

#### 根因

| Bug | 问题 | 深层原因 |
|-----|------|---------|
| #51 | XSS防护不完整 | 净化层级不足，只在拦截器层做XSS |
| #52 | 路径遍历未校验编码 | 只检查`..`不检查`%2e%2e`，编码绕过 |
| #198 | X-Forwarded-For可伪造 | 直接信任X-Forwarded-For而不验证来源 |
| #205 | 登录返回phone未清除 | 直接返回Entity对象，暴露敏感字段 |

#### 预防措施

1. **DTO强制**: Controller返回值必须是DTO/Record，禁止直接返回Entity
2. **XSS全局过滤**: `XssProtectionUtil` + Jsoup处理所有String输入
3. **IP来源校验**: `ClientIpUtils`可信代理白名单，仅可信代理时解析X-Forwarded-For

### G. 线程安全/资源泄漏（#215, #211, #212）

#### 根因

| Bug | 问题 | 深层原因 |
|-----|------|---------|
| #215 | SimpleDateFormat非线程安全 | SimpleDateFormat是非线程安全的，多线程共享会出问题 |
| #211 | 临时文件未删除 | 未使用try-with-resources |
| #212 | 冗余@Autowired | 构造函数注入不需要@Autowired |

#### 预防措施

1. **SpotBugs/FindSecBugs**: CI集成静态分析工具，检测线程安全和资源泄漏
2. **DateTimeFormatter替代**: 代码规范禁止使用SimpleDateFormat
3. **构造函数注入**: 统一使用`@RequiredArgsConstructor`，移除字段上的`@Autowired`

### H. 调试代码/依赖兼容遗留（#196, ShedLockConfig, AITokenService）

#### 根因

| Bug | 问题 | 深层原因 |
|-----|------|---------|
| #196 | 安全事件使用System.out.println | 调试时用System.out比配日志快 |
| ShedLockConfig | API变更未适配 | 依赖升级未测试，5.x移除了ReentrantRedisLockProvider |
| AITokenService | 重复方法声明 | 手工合并冲突 |

#### 预防措施

1. **CI System.out扫描**: grep `System.out.print`和`printStackTrace`，有结果则拒绝
2. **依赖升级流程**: 升级依赖后必须运行`mvn clean compile`+全量测试
3. **编译门禁**: CI第一步编译，编译失败立即拒绝

### I. Token 类型隔离/2FA 缺失（#102, #45, #44）

#### 根因

| Bug | 问题 | 深层原因 |
|-----|------|---------|
| #102 | JWT未检查Token类型 | AccessToken可被当作RefreshToken使用 |
| #45 | 管理员2FA缺失 | 高权限账号只需密码即可登录 |
| #44 | Token黑名单不完整 | 用户注销后Token仍有效 |

#### 预防措施

1. **Token subject校验**: AccessToken subject="access"，RefreshToken subject="refresh"
2. **2FA强制**: 管理员账号必须启用TOTP 2FA
3. **Token黑名单**: 注销/封禁时加入Redis黑名单

---

## 三、CI 安全门禁规则

以下规则应集成到 `.github/workflows/ci.yml`，作为编译步骤之后的**安全门禁**：

### 规则 1: 硬编码密钥扫描
```bash
# 扫描 Java/YML/Properties 文件中的硬编码密钥
# 排除 target/ 和 node_modules/
grep -rE "(secret|password|apikey|app_?secret)\s*=\s*['\"][a-zA-Z0-9]{16,}['\"]" \
  --include="*.java" --include="*.yml" --include="*.properties" \
  --exclude-dir=target --exclude-dir=node_modules .
# 有结果则 exit 1
```

### 规则 2: System.out / printStackTrace 扫描
```bash
grep -rn "System\.out\.print\|System\.err\.print\|\.printStackTrace()" \
  --include="*.java" --exclude-dir=target .
# 有结果则 exit 1
```

### 规则 3: 不安全加密算法扫描
```bash
# 禁止裸 RSA 或 PKCS1Padding
grep -rn 'Cipher\.getInstance("RSA"\)' --include="*.java" --exclude-dir=target .
grep -rn 'PKCS1Padding' --include="*.java" --exclude-dir=target .
# 有结果则 exit 1
```

### 规则 4: 白名单数量门禁
```bash
# 统计 SecurityConfig 中 permitAll() 数量
count=$(grep -c "permitAll()" SecurityConfig.java)
if [ "$count" -gt 10 ]; then
  echo "❌ 白名单数量 $count 超过 10 个上限"
  exit 1
fi
```

### 规则 5: SimpleDateFormat 扫描
```bash
grep -rn "SimpleDateFormat" --include="*.java" --exclude-dir=target .
# 有结果则 exit 1
```

### 规则 6: 编译门禁
```bash
mvn clean compile -B --file pom.xml
# 编译失败则 exit 1
```

### 规则 7: 接口实现完整性
```bash
# 所有 @Override 方法必须能编译通过（编译器自动检查）
# 额外检查：接口中不能有重复方法声明
grep -rn "boolean.*\(.*String.*int.*String\)" --include="*.java" --exclude-dir=target . | sort | uniq -d
# 有重复则 exit 1
```

---

## 四、PR 安全审查 Checklist

每个 PR 必须在合并前确认以下检查项：

### 安全维度

- [ ] 无硬编码密钥/密码/Token（密钥通过 `@Value` + 环境变量注入）
- [ ] 无 `System.out` / `System.err` / `printStackTrace`（使用 SLF4J 日志）
- [ ] 无不安全加密算法（RSA 必须用 OAEP，禁止 PKCS1Padding）
- [ ] 无 `SimpleDateFormat`（使用 `DateTimeFormatter`）
- [ ] Controller 返回值是 DTO/Record，非 Entity
- [ ] userId 从 JWT 提取，不从前端参数获取
- [ ] 积分/余额操作使用原子 SQL（`setSql("col = col + ?")`）
- [ ] 新增端点有 `@RateLimit` 注解
- [ ] 开发工具类有 `@Profile("dev")` 或 `@ConditionalOnProperty`

### 编译维度

- [ ] `mvn clean compile` 通过
- [ ] `mvn test` 通过
- [ ] 无重复方法声明
- [ ] `int`/`long`/`boolean` 等基本类型未与 `null` 比较
- [ ] 接口中声明的所有方法都有实现类

### 配置维度

- [ ] SecurityConfig 白名单 `permitAll()` 不超过 10 个
- [ ] `/api/internal/**` 配置为 `denyAll()`
- [ ] WebSocket 端点配置为 `authenticated()`
- [ ] 生产环境 Swagger 关闭（`springdoc.api-docs.enabled=false`）

---

## 五、总结

### Bug 发生的 3 个根本原因

1. **安全意识不足** — 开发者图方便走捷径（硬编码密钥、System.out、白名单膨胀）
2. **自动化检查缺失** — CI 没有安全门禁，不安全的代码能轻松合入
3. **知识盲区** — 密码学、并发、线程安全、类型系统的知识不足

### 杜绝再发的 3 个关键措施

1. **CI 安全门禁** — 7 条自动化扫描规则，编译+安全检查不过则拒绝 PR
2. **PR 安全 Checklist** — 每次代码审查必须过 18 项安全检查
3. **运行时校验** — `ProductionSecurityValidator` + `JwtUtils` 构造函数校验，不安全配置在启动时就阻断

---

## 六、第二轮修复记录（前端 Bug + TOTP）

### BUG-A: rawRequest 刷新失败不触发 401 事件
- **状态**: ✅ 已修复（确认 `refreshAccessToken` catch 块正确触发 `authEvents.emit`）
- **文件**: `apps/admin/src/api/core.ts`
- **说明**: `rawRequest` 在 HTTP 401 时抛出 `ApiError(401)`，`refreshAccessToken` 的 catch 块正确触发 `authEvents.emit({ reason: 'token_refresh_failed' })`，authStore 监听此事件执行完整 logout 清理

### BUG-C: 废弃 escape()/unescape() 函数
- **状态**: ✅ 已修复
- **文件**: `apps/admin/src/stores/auth.ts`, `apps/admin/src/api/core.ts`, `apps/mini-program/src/utils/rsa.ts`, `packages/api-core/src/index.ts`
- **说明**: 统一使用 `TextEncoder`/`TextDecoder` 替代废弃的 `escape()`/`unescape()`

### BUG-E: 写请求 401 后重试导致重复操作
- **状态**: ✅ 已修复
- **文件**: `apps/mini-program/src/services/api/core.ts`, `apps/admin/src/api/core.ts`, `packages/api-core/src/index.ts`
- **说明**: 引入 `canRetryOn401(method, url)` 判断，POST/PUT/DELETE 请求遇到 401 不重试，直接引导重新登录

### BUG-F: TOTP 验证无时钟容差
- **状态**: ✅ 已修复
- **文件**: `server/feige-common/src/main/java/com/feige/common/security/TotpUtils.java`
- **说明**: 按 RFC 6238 Section 5.2 建议，允许 ±1 时间窗口（±30秒）容差，遍历前一个/当前/后一个窗口进行验证。防重放黑名单 TTL 从 30 秒调整为 60 秒，覆盖前后窗口有效期

### BUG-H: API 调用缺少泛型参数导致返回 unknown
- **状态**: ✅ 已修复（从渐进式升级为 CI 强制阻断）
- **文件**: `apps/admin/src/api/modules.ts`（48处）、`apps/mini-program/src/services/api/*.ts`（15处）、`apps/mini-program/src/package_misc/pages/feedback/index.vue`（1处）
- **说明**: 所有 `request({...})` 无泛型调用替换为 `request<void>`（写操作）或 `request<Record<string, unknown>>`（读操作），`request<unknown>` 全部替换为 `request<Record<string, unknown>>`。CI 门禁从 WARN 升级为 FAIL（exit 1）

### BUG-J: @PublicApi 注解与 SecurityConfig 不一致
- **状态**: ✅ 已修复
- **文件**: `server/feige-web/src/main/java/com/feige/web/controller/AuthController.java`, `PaymentController.java`, `scripts/check-public-api.mjs`
- **说明**: 补全 `@PublicApi` 注解，增强 CI 脚本反向检查 SecurityConfig 中 `permitAll()` 路径是否有对应注解

### BUG-L: 事件监听器在 HMR 时泄漏
- **状态**: ✅ 已修复
- **文件**: `apps/admin/src/stores/auth.ts`
- **说明**: 保存 `authEvents.on()` 返回的取消注册函数，HMR 时正确清理旧监听器
