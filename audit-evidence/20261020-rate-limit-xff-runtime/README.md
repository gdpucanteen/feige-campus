# 限流运行态 429 + XFF 伪造换桶防护（真进程 E2E，2026-10-20）

目的：关闭 10-18 第二轮复验矩阵里两个 B 类证据缺口——
① 新写路由限流"声明在、运行态 429 未逐条实测"；② XFF 修复"只有配置/代码、无端到端伪造请求测试"。

## 做法

在既有真进程 E2E `V2RateLimitE2EIT`（`@SpringBootTest(webEnvironment=RANDOM_PORT)` + Testcontainers）
上补一条用例，并修正测试台的两个盲区：

1. **新增 `spoofedForwardedForCannotEscapeTheBucket`**：先用同源请求把 `login=5/min` 桶打满，
   再用原始 `java.net.http.HttpClient` 对 `/api/v2/auth/login` 发请求，**伪造
   `X-Forwarded-For: 203.0.113.250` / `X-Real-IP: 203.0.113.250`**，断言仍为 **429 RATE_LIMITED**。
   - native（Tomcat RemoteIpValve）下：直连公网来源的伪造 XFF 被忽略 → 仍落同一个桶 → 429；
   - 旧 framework 策略下：ForwardedHeaderFilter 会把伪造值当客户端地址 → 新桶 → 不会被 429，
     用例即红。这条是"旧缺陷可复现、修复后必须绿"的端到端判据。
2. **测试台修正 1**：Tomcat `RemoteIpValve` 默认把 `127.0.0.0/8` 也算可信代理——测试客户端来自 loopback，
   不覆写就只会证明"loopback 的 XFF 被信"。用
   `server.tomcat.remoteip.internal-proxies=10\.0\.0\.0` 把可信代理收窄到不命中测试客户端，模拟"直连公网来源"。
3. **测试台修正 2**：两条用例共用同一来源 IP 与 login 档位，新增 `@BeforeEach DELETE FROM rate_limit_bucket`
   让每条用例从空桶开始（否则后跑的用例首笔就被前一条打满的桶 429）。

## 结果（attempt2，最终）

```text
cd server-v2
pwsh -File ../scripts/v2/mvn-lock.ps1 -B -ntp -Pintegration -pl feige-bootstrap test \
  -Dtest=V2RateLimitE2EIT -Dsurefire.failIfNoSpecifiedTests=false -Dv2.coverage.module.skip=true
→ BUILD SUCCESS（43.9s）
→ Tests run: 2, Failures: 0, Errors: 0, Skipped: 0
```

- `mvn-rate-limit-it-attempt2.log`、`exit-code-attempt2.txt`、`surefire-V2RateLimitE2EIT-attempt2.txt/.xml`。
- `-Dv2.coverage.module.skip=true` 是本条定向 IT 刻意关闭 R-16 覆盖率闸（单类运行会把 bootstrap 覆盖率
  拉到阈值以下，属于"定向运行"而非全量泳道；全量集成泳道另有 61 IT/284 tests 证据）。

## attempt1 的失败与根因（如实保留）

首次运行 2 条用例都失败（`mvn-rate-limit-it-attempt1.log`、`exit-code.txt`）：

- 新增用例得到 **401 AUTH_INVALID_CREDENTIALS** 而非 429：因为 Tomcat 默认信任 loopback 代理，
  **loopback 发出的伪造 XFF 确实会被 native 采信**（这是正确的可信代理语义，不是修复回退）；
  测试台没有模拟"不可信公网来源"，所以测不到要测的东西。
- 既有用例首笔 429：新用例先跑，把同一来源 + 同一档位的桶打满，既有用例的"首笔不该被拦"正向对照被破坏。

修正见上文第 1/2/3 点；修正后两条用例均绿。**attempt1 不是产品缺陷**，是测试台建模错误，
此处保留现场以免下次把"loopback 被当代理"误判成 XFF 回归。

## 边界

- 本证据是**定向 E2E**（Testcontainers MySQL + 真 Spring 进程 + RANDOM_PORT），不是 staging/生产；
- XFF 只覆盖 Tomcat/native 层；**nginx 边缘覆写**（`$remote_addr`）由配置形状测试
  `XffTrustChainConfigTest` 钉住，真实 nginx 链路需部署环境验证；
- 限流只覆盖 `login` 档位；其他新写路由档位的运行态 429 仍按"声明 + 单测"表述（矩阵相应行保持 B-）；
- `internal-proxies` 覆写只发生在测试 classpath，不改变生产配置。
