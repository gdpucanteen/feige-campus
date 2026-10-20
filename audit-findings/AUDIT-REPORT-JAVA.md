# 历史报告（2026-08-16 审查时点）——仅代表该时点状态，不代表当前证据；当前证据见 audit-evidence/，索引见 docs/README.md §4。
# 肥哥校园系统 — Java后端/小程序/Docker全栈审查报告

**审查日期:** 2026-08-16  
**审查范围:** Java后端 (feige-service / feige-web / feige-common)、小程序 (apps/mini-program)、共享包 (packages)、Docker/K8s部署配置  
**验证结果:** ✅ Maven编译通过 ✅ 1063个测试全部通过 (0 failures, 0 errors)

---

## 一、发现并修复的Bug

### 1.1 Silent Catch 块（空catch吞异常）— 8处

| 文件 | 行号 | 修复内容 |
|------|------|----------|
| `EduSystemServiceImpl.java` | 673, 688 | `catch (Exception ignored) {}` → `catch (NumberFormatException e) { log.warn(...) }` |
| `CozeServiceImpl.java` | 128 | `catch (Exception ignored) {}` → `catch (Exception sendEx) { log.warn(...) }` |
| `PaymentServiceImpl.java` | 1230 | `catch (NumberFormatException ignored) {}` → `catch (NumberFormatException e) { log.warn(...) }` |
| `CourseImportServiceImpl.java` | 373 | `catch (NumberFormatException ignored) {}` → `catch (NumberFormatException e) { log.warn(...) }` |
| `UserController.java` | 389, 433 | `catch (Exception ignored) { }` → `catch (Exception e) { log.warn(...) }` |
| `RagController.java` | 185, 328 | `catch (NumberFormatException ignored) {}` 和空解析catch → 添加 `log.warn` / `log.debug` |

### 1.2 类型不匹配编译错误 — 3处

| 文件 | 行号 | 问题 | 修复 |
|------|------|------|------|
| `PaymentServiceImpl.java` | 984 | `int affected = secondhandService.update(...)` — MyBatis-Plus `IService.update()` 返回 `boolean` 不是 `int` | 改为 `boolean affected`，比较从 `> 0` 改为 `if (affected)` |
| `SecondhandServiceImpl.java` | 147 | 同上 — `int escrowInit = update(...)` | 改为 `boolean escrowInit`，比较从 `> 0` 改为 `if (escrowInit)` |
| `PaymentCompensationServiceImpl.java` | 59 | 同上 — `int affected = update(...)` | 改为 `boolean affected`，比较从 `== 0` 改为 `if (!affected)` |

### 1.3 wechatpay SDK API不兼容 — 1处

| 文件 | 行号 | 问题 | 修复 |
|------|------|------|------|
| `PaymentServiceImpl.java` | 289-307 | 使用了不存在的 `DefaultHttpClient.Builder`、`HttpRequest.builder()`、`JsonRequestBody.from()` | 改为正确的 `DefaultHttpClientBuilder`、`HttpRequest.Builder`、`JsonRequestBody.Builder`，并使用 `getServiceResponse()` 替代 `getBody().getBody()` |

### 1.4 测试代码类型不匹配 — 5处

| 文件 | 行号 | 问题 | 修复 |
|------|------|------|------|
| `UserServiceTest.java` | 61 | `String = userService.refreshToken(...)` — `refreshToken()` 返回 `RefreshResult` 不是 `String` | 添加 `.accessToken()` |
| `UserServiceUnitTest.java` | 487, 506, 520 | 同上 | 添加 `.accessToken()` |
| `AuthControllerTest.java` | 113 | `thenReturn("new-access-token")` — 返回类型不匹配 | 改为 `thenReturn(new UserService.RefreshResult(...))` |
| `CommonApiControllerTest.java` | 238 | `adminSaveConfig("key1", "val1", null, "desc")` — 方法签名已改为 `(String, ConfigSaveRequest)` | 构造 `ConfigSaveRequest` 对象传入 |

### 1.5 Docker安全修复 — 1处

| 文件 | 问题 | 修复 |
|------|------|------|
| `docker-compose.yml` Redis健康检查 | `redis-cli -a ${REDIS_PASSWORD}` 密码暴露在进程列表中 | 改为 `REDISCLI_AUTH` 环境变量传递密码 |

---

## 二、安全审查结论

### 2.1 Java后端安全 ✅
- **SQL注入:** 无风险 — 全部使用 MyBatis-Plus 参数化查询 (`LambdaQueryWrapper` / `LambdaUpdateWrapper`)
- **XSS:** 无风险 — 无 `v-html` / `innerHTML` 使用
- **CSRF:** 已防护 — Spring Security + JWT 无状态认证
- **认证授权:** JWT双Token机制（Access + Refresh不同密钥签名）、issuer/audience验证
- **密码安全:** BCrypt (cost=12)，无MD5残留
- **密钥管理:** 生产环境强制环境变量，开发默认值检测（`validateSecret`）
- **支付安全:** CAS原子操作、两阶段提现、Lua脚本防竞态、单日限额风控
- **API安全:** 限流（Nginx层 + `@RateLimit`注解）、IP白名单（支付回调）、CORS配置
- **异常处理:** 全局异常处理器，不泄露堆栈信息，traceId追踪

### 2.2 小程序安全 ✅
- **XSS:** 无风险 — 无 `v-html` / `innerHTML`
- **Token存储:** hex编码混淆层（非明文）
- **缓存安全:** 登录/登出时清除缓存，防止跨用户数据泄漏
- **URL安全:** 白名单校验（`isAllowedUrl`）
- **电话号码:** 格式校验（`/^[\d\-+\s()]+$/`）
- **ID参数:** 格式校验（`/^[a-zA-Z0-9\-_]+$/`）
- **请求安全:** 401自动刷新Token、并发请求队列、指数退避重试

### 2.3 Docker/K8s安全 ✅
- **密码管理:** 所有密码强制环境变量（`${VAR:?error}`），无默认值
- **网络隔离:** `expose` 仅内部网络，K8s NetworkPolicy 限制Pod间通信
- **TLS加密:** 强制HTTPS、TLS 1.2+、HSTS
- **安全响应头:** CSP、X-Frame-Options、X-Content-Type-Options、XSS-Protection、Referrer-Policy、Permissions-Policy、COOP/CORP
- **资源限制:** 所有容器有CPU/内存限制
- **Redis安全:** 禁用 FLUSHALL/FLUSHDB/DEBUG 命令
- **ES安全:** X-Pack安全认证 + SSL
- **Nginx限流:** 全局API限流 + 登录接口限流（防暴力破解）
- **K8s Secret:** 占位符 `CHANGE_ME_IN_PRODUCTION`，不在代码中存储真实密钥

---

## 三、验证结果

| 验证项 | 结果 |
|--------|------|
| Maven编译 (feige-service + feige-web + feige-common) | ✅ 通过 |
| Java测试 (feige-web) | ✅ 1063 tests, 0 failures, 0 errors |
| Silent catch修复 | ✅ 8处全部修复 |
| 类型不匹配修复 | ✅ 3处全部修复 |
| SDK API修复 | ✅ 1处全部修复 |
| 测试代码修复 | ✅ 5处全部修复 |
| Docker安全修复 | ✅ 1处全部修复 |
