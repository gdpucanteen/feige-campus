# Agent B — V2 门禁复验证据（gates-final）

- 执行角色：只读验证代理（本会话禁止修改仓库文件、禁止 git commit、禁止运行 Maven）
- 仓库根：`C:\Users\Admin\Desktop\feige-campus`
- 执行时间：2026-09-22 23:44–23:49（本机 UTC+8；命令 8 两次运行的时间戳见其小节）
- 基准 HEAD：`44922e048700e5a13e352f554dee13bbb15f53ae`（`44922e04`，2026-09-22 07:24:10 +0800 "test(v2): Agent E 终验……"）
  - 注意：工作树与编码代理共享，HEAD 之后的工作树内容以当时实际执行为准，本文只锚定读取时点。
- 输出保真说明：所有输出为终端原始捕获（/tmp/gate-logs/），仅做了两处处理——① 去除 ANSI 颜色转义序列（如 `[0;32m`）；② 除此之外逐字未改。命令 5、8 各重跑了一次，两次输出均留档。

## 0. Maven 处置声明（影响命令 7）

本会话约束：不得运行 Maven（另一代理占用同一棵树）。`scripts/security-gate.sh` 共 11 条规则，其中**规则 11 为 `cd server && mvn compile -B -q -Dmaven.test.skip=true`**（脚本第 226 行）。处置方式：

- 在仓库外的 `/tmp/mvn-shim/mvn` 放置拦截 shim（PATH 前置），内容：
  ```bash
  #!/usr/bin/env bash
  echo "[mvn-shim] SKIP: Maven 禁止在本验证会话中运行（另一代理占用同一棵树）。未执行真实编译。 args=$*" >> /tmp/mvn-shim/invocations.log
  echo "[mvn-shim] SKIP: Maven 禁止在本验证会话中运行（另一代理占用同一棵树）。" >&2
  exit 99
  ```
- shim 对规则 11 确切命令形状的拦截验证（规则 11 未执行、Maven 未触发的直接证据）：
  ```
  $ PATH="/tmp/mvn-shim:$PATH" bash -c 'cd server && mvn compile -B -q -Dmaven.test.skip=true'
  [mvn-shim] SKIP: Maven 禁止在本验证会话中运行（另一代理占用同一棵树）。
  real    0m0.055s
  rule11-command-exit=99
  $ cat /tmp/mvn-shim/invocations.log
  [mvn-shim] SKIP: Maven 禁止在本验证会话中运行（另一代理占用同一棵树）。未执行真实编译。 args=compile -B -q -Dmaven.test.skip=true
  ```
- 因此命令 7 的**规则 1–10 为真实执行**，**规则 11 未执行**（脚本将其计入 FAIL，导致整体 exit 1 = "2 个错误"，其中 1 个是拦截所致、非编译失败）。

---

## 1. node scripts/v2/check-contract-sync.mjs --require-backend

- **命令**：`node scripts/v2/check-contract-sync.mjs --require-backend`
- **退出码**：0
- **输出（完整）**：
  ```
  [check-contract-sync] 契约 116 个操作 / 88 条路径
  [check-contract-sync] A 前端：31 个文件、198 个调用点、绑定 110 条契约路由、登记未调用 6 条
  [check-contract-sync] B 后端：OK —— 31 个 Controller 文件，116 个 @*Mapping 已比对
  [check-contract-sync] B2 后端存在性：分母=契约 116 个操作（不看前端调不调）、无处理器 0 条、棘轮上限 0
  [check-contract-sync] D 请求体字段：55/57 条有请求体的路由已完成分量对账
  [check-contract-sync] E 响应体字段：104 条完成对账，4 条返回类型不是本层记录（未判分）
  [check-contract-sync] F 管理端筛选值域：20 项对账（契约枚举 ⇄ 前端下拉 ⇄ 行 schema），分母派生自契约：8 条带 state 参数的管理端列表路由 / 9 枚 Admin*State 枚举，链条是 领域常量 → AdminStateVocabulary → 契约 → format.ts 的 DOMAIN 数组
  [check-contract-sync] G 查询参数绑定：18/20 枚（12 条管理端 GET 路由）处理器真读了、2 枚已登记为 filter 缺口（登记表在册 2 条 filter），反向扫 14 个处理器共 44 枚 @RequestParam 声明（契约外参数 0 条），分母派生自契约并排除 cursor/limit 两根分页参数；反向还扫了 5 个带路径变量的管理端处理器（模板与绑定不合 0 处），处理器解析面 115 个（GET/POST/PUT/PATCH/DELETE）
  [check-contract-sync] H 出参值域闸：契约派生 28 枚管理端响应枚举格（全部 2xx 动词、含写回执与行内一层 $ref）、登记 26 枚、有调用点 40 枚、过闸 26 枚（必发⇒域外 500 / 可选⇒域外省略，出口由契约 required 决定）、登记"根本不发" 2 枚（前端 field 缺口在册 13 条）
  [check-contract-sync]   逐发射点：契约行 20 张 ⇄ Java 视图形状 55 条（分量集⊆行属性集）⇒ 格×构造点 35 项判定，裸发 0 项
  [check-contract-sync]   必发格到场：接闸 15 处、原生类型 5 处（不可能发 null）、自承可空而必发 0 处、判不了 63 处（判不了不算通过）、定位不到构造点 0 枚（这一枚今天没人判）
  [check-contract-sync]   按声明体认可空的 helper 16 枚：boolField, decisionReason, domainOf, emitOrOmit, field, instant, integer, longField, mapState, parseCursor, requireAmount, requireBizType, requireKeyword, requireState, requireVerification, toView（必发格里由它们供值 0 处）
  [check-contract-sync]   折算口径：服务端比对成功 2 处、页面 formatBps 认出 3 处其中比上契约 3 处、视图里内联折算 0 处（必须 0）、名字带倍率后缀而契约未声明 ×N 5 枚（判不了不算通过）
  [check-contract-sync]   （另有 63 条"判不了"提示、0 条"登记不发但形状在场"提示、1 条折算提示，--list-emit 展开；三条都不计入通过）
  [check-contract-sync] 通过：A 侧无断链，未登记差异 0；backend=OK、B2 无处理器 0 条（上限 0）
  ```
- **结论行**：`通过：A 侧无断链，未登记差异 0；backend=OK、B2 无处理器 0 条（上限 0）` → **通过**

## 2. node scripts/v2/check-schema-catalog.mjs

- **命令**：`node scripts/v2/check-schema-catalog.mjs`
- **退出码**：0
- **输出（完整）**：
  ```
  [check-schema-catalog] {"migrations":28,"tables":90,"catalogRows":89,"orphanTables":0,"orphanCeiling":0,"mainJavaFiles":610,"scanRoot":"server-v2","tenantOwned":64,"global":21,"userOwned":3,"readModel":1,"appendOnly":10,"problems":0}
  [check-schema-catalog] 孤儿表 0/0（分母：迁移建表 90 张 × 主代码 610 个 .java，扫描根 server-v2，已排除 target 与 src/test）
  [check-schema-catalog] 通过：全部表分类登记且租户约束成立
  ```
- **结论行**：`通过：全部表分类登记且租户约束成立` → **通过**

## 3. node scripts/v2/check-v2-migrations.mjs

- **命令**：`node scripts/v2/check-v2-migrations.mjs`
- **退出码**：0
- **输出（完整）**：
  ```
  [check-v2-migrations] {"migrations":28,"rollbacks":28,"latest":"V28","ignoredMigrations":0,"ignoredRollbacks":0,"problems":0}
  [check-v2-migrations] 通过：V1..V28 连续、回滚一对一、无游离散文行
  ```
- **结论行**：`通过：V1..V28 连续、回滚一对一、无游离散文行` → **通过**

## 4. node scripts/v2/check-ledger-intact.mjs

- **命令**：`node scripts/v2/check-ledger-intact.mjs`
- **退出码**：0
- **输出（完整，已去 ANSI 颜色）**：
  ```
  [check-ledger-intact] 判据：追加式台账不得被写坏（R0 基线非空 / R1 行数 / R2 节 / R3 小节，只判"少了"）· 基线 git HEAD · 下限 90%
    ✓ HANDOFF-2026-09-19.md R1 行数：基线 8102 → 工作树 8102（100.0%，下限 90%）
    ✓ HANDOFF-2026-09-19.md R2 节：基线 74 条（74 种标题）/ 工作树 74 条 → 基线有 0 条认领不上
    ✓ HANDOFF-2026-09-19.md R3 小节：基线 347 条（319 种标题）/ 工作树 347 条 → 基线有 0 条认领不上
    ✓ EXECUTION-STATUS.md R1 行数：基线 384 → 工作树 429（111.7%，下限 90%）
    ✓ EXECUTION-STATUS.md R2 节：基线 20 条（20 种标题）/ 工作树 21 条 → 基线有 0 条认领不上
    ✓ EXECUTION-STATUS.md R3 小节：基线 0 条（0 种标题）/ 工作树 0 条 → 基线有 0 条认领不上
    本轮未生效：EXECUTION-STATUS.md 的 R3（基线 HEAD 里一个 "### N.M" 都没有）
             ——别把这句读成"那几条也绿了"；它只是说明基线里没有可对账的形状。
    ✓ 判据成立：判了 2 个文件，上膛的 R0/R1/R2 都没说"少了"（内容改动它不管，那是 review 的事）
  ```
- **结论行**：`✓ 判据成立：判了 2 个文件，上膛的 R0/R1/R2 都没说"少了"` → **通过**

## 5. node scripts/v2/assert-v2-only.mjs —— **失败**

- **命令**：`node scripts/v2/assert-v2-only.mjs`
- **退出码**：1（两次运行均 1）
- **第 1 次输出（完整）**：
  ```
  [assert-v2-only] mode=v2-tree files_scanned=1117 hits=1 exempted=7
    V1_ROUTE: 1
    ✗ V1_ROUTE server-v2/feige-infrastructure/src/test/java/com/feige/v2/infrastructure/ai/HttpAiGatewayAdapterTest.java:35  server.createContext("/v1/chat/completions", exchange -> {
  [assert-v2-only] 失败：V2 交付面被污染，禁止合并
  ```
- **第 2 次输出（复跑排除偶发）**：与第 1 次**逐字节一致**（`diff` 为空），退出码 1。该检查是对源码的静态扫描，结果确定。
- **失败原始错误行**：
  ```
  ✗ V1_ROUTE server-v2/feige-infrastructure/src/test/java/com/feige/v2/infrastructure/ai/HttpAiGatewayAdapterTest.java:35  server.createContext("/v1/chat/completions", exchange -> {
  [assert-v2-only] 失败：V2 交付面被污染，禁止合并
  ```
- **定位备注（只读核查）**：该行为测试内嵌 SSE stub 服务器（`com.sun.net.httpserver.HttpServer`，`@BeforeEach startSseServer()`）模拟 AI 网关补全端点的路径字面量 `/v1/chat/completions`，被检查器按 V1 路由模式命中。是检查器误伤测试桩还是应改写/登记豁免，属修复决策，本报告仅记录事实。**结论：失败（V1_ROUTE ×1，`exempted=7`，命中 1 条未豁免）**

## 6. node scripts/check-pii-masking.mjs

- **命令**：`node scripts/check-pii-masking.mjs`（注意：非 --strict；门禁脚本内跑的是 `--strict`，见命令 7 规则 10）
- **退出码**：0
- **输出（完整）**：
  ```
  [S-07] ❌ 发现 6 个潜在 PII 脱敏问题:
    [WARN] C:\Users\Admin\Desktop\feige-campus\server\feige-web\src\main\java\com\feige\web\controller\AuthController.java:215
      Controller 响应中可能泄露 密码 字段: @PostMapping("/admin/forgot-password/verify")
    [WARN] C:\Users\Admin\Desktop\feige-campus\server\feige-web\src\main\java\com\feige\web\controller\AuthController.java:218
      Controller 响应中可能泄露 密码 字段: public CommonResult<ForgotPasswordVerifyResponse> verifyForgotPassword(@Valid @RequestBody ForgotPasswordSendRequest req) {
    [WARN] C:\Users\Admin\Desktop\feige-campus\server\feige-web\src\main\java\com\feige\web\controller\AuthController.java:229
      Controller 响应中可能泄露 密码 字段: return CommonResult.ok(new ForgotPasswordVerifyResponse(user.getSecQuestion1(), user.getSecQuestion2()));
    [WARN] C:\Users\Admin\Desktop\feige-campus\server\feige-web\src\main\java\com\feige\web\controller\AuthController.java:232
      Controller 响应中可能泄露 密码 字段: return CommonResult.ok(new ForgotPasswordVerifyResponse("", ""));
    [WARN] C:\Users\Admin\Desktop\feige-campus\server\feige-web\src\main\java\com\feige\web\controller\AuthController.java:251
      Controller 响应中可能泄露 密码 字段: String attemptKey = "forgot-pwd:attempt:" + user.getUserId();
    [WARN] C:\Users\Admin\Desktop\feige-campus\server\feige-web\src\main\java\com\feige\web\controller\UserController.java:63
      Controller 响应中可能泄露 密码 字段: private final org.springframework.security.crypto.password.PasswordEncoder passwordEncoder;
  [S-07] 报告模式: 输出告警但不阻断
  ```
- **结论行**：`[S-07] 报告模式: 输出告警但不阻断` → **通过（6 条 WARN 不阻断）**

## 7. bash scripts/security-gate.sh —— **失败（2 个错误：1 真实 + 1 拦截所致）**

- **命令**：`PATH="/tmp/mvn-shim:$PATH" bash scripts/security-gate.sh`（shim 见第 0 节）
- **退出码**：1
- **脚本内部 11 条规则（读脚本确认）**：[1] 硬编码密钥 grep、[2] System.out/printStackTrace grep、[3] 不安全加密算法 grep、[4] SimpleDateFormat grep、[5] `node scripts/check-primitive-null.mjs`、[6] SecurityConfig permitAll 计数、[7] `node scripts/check-public-api.mjs`、[8] `node scripts/check-api-types.mjs`、[9] @PublicApi POST 端点 @RateLimit awk 检查、[10] `node scripts/check-pii-masking.mjs --strict`（**阻断模式**）、[11] `mvn compile`（**Maven，本会话被 shim 拦截，未执行**）。目标树为 `server/`（V1）。
- **规则结论分解**：
  - 规则 1–9：PASS（规则 6 数量=6；规则 7/8 子脚本全绿）
  - 规则 10：**FAIL —— 真实失败**（`--strict` 阻断模式下，命令 6 的 6 条 WARN 变为阻断，退出码 1）
  - 规则 11：**未执行**（shim 拦截 exit 99 → 脚本判 FAIL；Maven 实际未运行，非编译失败，见第 0 节拦截验证）
  - 汇总：`安全门禁未通过: 2 个错误` → exit 1
- **输出（完整，已去 ANSI 颜色）**：
  ```
  ========================================
    肥哥校园 CI 安全门禁检查
  ========================================

  🔒 [1/11] 扫描硬编码密钥... ✅ PASS
  📝 [2/11] 扫描 System.out / printStackTrace... ✅ PASS
  🔐 [3/11] 扫描不安全加密算法... ✅ PASS
  📅 [4/11] 扫描 SimpleDateFormat... ✅ PASS
  🔢 [5/11] 扫描基本类型与null比较...   ✅ 无基本类型与 null 比较（包装类型判空属正常防御，不误报）
  ✅ PASS
  📋 [6/11] 检查 SecurityConfig 白名单数量... ✅ PASS (数量=6)
  📋 [7/11] 检查 @PublicApi 注解一致性...
  📋 @PublicApi 注解与 Security 配置一致性检查

    ✅ @PublicApi 注解已定义: server\feige-web\src\main\java\com\feige\web\security\PublicApi.java

  ── @PublicApi 标注的方法 ──
    ✅ @PublicApi → Mapping /v1/admin/sensitive-words (server\feige-web\src\main\java\com\feige\web\controller\admin\AdminSensitiveWordController.java:85)
    ✅ @PublicApi → GetMapping /v1/announcement/list (server\feige-web\src\main\java\com\feige\web\controller\AnnouncementController.java:40)
    ✅ @PublicApi → Mapping /v1/auth (server\feige-web\src\main\java\com\feige\web\controller\AuthController.java:15)
    ✅ @PublicApi → GetMapping /v1/auth/public-key (server\feige-web\src\main\java\com\feige\web\controller\AuthController.java:95)
    ✅ @PublicApi → PostMapping /v1/auth/wx-login (server\feige-web\src\main\java\com\feige\web\controller\AuthController.java:102)
    ✅ @PublicApi → PostMapping /v1/auth/sms/send (server\feige-web\src\main\java\com\feige\web\controller\AuthController.java:116)
    ✅ @PublicApi → PostMapping /v1/auth/phone-login (server\feige-web\src\main\java\com\feige\web\controller\AuthController.java:129)
    ✅ @PublicApi → PostMapping /v1/auth/refresh (server\feige-web\src\main\java\com\feige\web\controller\AuthController.java:143)
    ✅ @PublicApi → Mapping /v1/auth (server\feige-web\src\main\java\com\feige\web\controller\AuthController.java:154)
    ✅ @PublicApi → GetMapping /v1/auth/admin/captcha (server\feige-web\src\main\java\com\feige\web\controller\AuthController.java:206)
    ✅ @PublicApi → PostMapping /v1/auth/admin/forgot-password/verify (server\feige-web\src\main\java\com\feige\web\controller\AuthController.java:214)
    ✅ @PublicApi → PostMapping /v1/auth/admin/forgot-password/reset (server\feige-web\src\main\java\com\feige\web\controller\AuthController.java:235)
    ✅ @PublicApi → PostMapping /v1/auth/admin/login (server\feige-web\src\main\java\com\feige\web\controller\AuthController.java:336)
    ✅ @PublicApi → PostMapping /v1/auth/admin/2fa/verify (server\feige-web\src\main\java\com\feige\web\controller\AuthController.java:496)
    ✅ @PublicApi → GetMapping /v1/content/home (server\feige-web\src\main\java\com\feige\web\controller\ContentController.java:105)
    ✅ @PublicApi → GetMapping /v1/content/schools (server\feige-web\src\main\java\com\feige\web\controller\ContentController.java:445)
    ✅ @PublicApi → GetMapping /v1/content/plates (server\feige-web\src\main\java\com\feige\web\controller\ContentController.java:466)
    ✅ @PublicApi → Mapping /v1/content (server\feige-web\src\main\java\com\feige\web\controller\ContentController.java:476)
    ✅ @PublicApi → PostMapping /v1/payment/paySuccess (server\feige-web\src\main\java\com\feige\web\controller\PaymentController.java:124)
    ✅ @PublicApi → PostMapping /v1/payment/refundSuccess (server\feige-web\src\main\java\com\feige\web\controller\PaymentController.java:162)
    ✅ @PublicApi → PostMapping /v1/payment/transferSuccess (server\feige-web\src\main\java\com\feige\web\controller\PaymentController.java:201)
    ✅ @PublicApi → PostMapping /v1/payment/virtual/callback (server\feige-web\src\main\java\com\feige\web\controller\PaymentController.java:236)
    ✅ @PublicApi → RequestMapping /v1/sensitive-words/v1/sensitive-words (server\feige-web\src\main\java\com\feige\web\controller\SensitiveWordController.java:20)
    ✅ @PublicApi → GetMapping /v1/sensitive-words/list (server\feige-web\src\main\java\com\feige\web\controller\SensitiveWordController.java:33)
    ✅ @PublicApi → Mapping /v1/wx (server\feige-web\src\main\java\com\feige\web\controller\WeChatController.java:192)

  ── SecurityConfig permitAll() 路径 ──
    📄 server\feige-web\src\main\java\com\feige\web\config\SecurityConfig.java
       permitAll: /doc.html
       permitAll: /swagger-ui/**
       permitAll: /v3/api-docs/**
       permitAll: /webjars/**
       permitAll: /favicon.ico
       permitAll: /actuator/health
       permitAll: /actuator/prometheus
       permitAll: /doc.html
       permitAll: /swagger-ui/**
       permitAll: /v3/api-docs/**
       permitAll: /webjars/**
       permitAll: /favicon.ico
       permitAll: /actuator/health
       permitAll: /actuator/prometheus
       permitAll: /v1/auth/admin/login
       permitAll: /v1/content/home
       permitAll: /v1/content/schools
       permitAll: /v1/content/plates
       permitAll: /v1/announcement/list
       permitAll: /v1/sensitive-words/list
       permitAll: /v1/payment/paySuccess
       permitAll: /v1/payment/refundSuccess
       permitAll: /v1/payment/transferSuccess
       permitAll: /v1/payment/virtual/callback
    📄 server\feige-web\src\test\java\com\feige\web\config\SecurityConfigBeanCoverageTest.java
    📄 server\feige-web\src\test\java\com\feige\web\security\WebSecurityCoverageTest.java

  ── 交叉检查 ──
    ✅ @PublicApi 注解已定义并被使用
    ✅ SecurityConfig 已配置

  ── 正向检查: @PublicApi 路径是否在 permitAll 中放行 ──
    ℹ /v1/admin/sensitive-words (server\feige-web\src\main\java\com\feige\web\controller\admin\AdminSensitiveWordController.java:85) 通过 PublicApiAuthorizationManager 运行时放行
    ℹ /v1/auth (server\feige-web\src\main\java\com\feige\web\controller\AuthController.java:15) 通过 PublicApiAuthorizationManager 运行时放行
    ℹ /v1/auth/public-key (server\feige-web\src\main\java\com\feige\web\controller\AuthController.java:95) 通过 PublicApiAuthorizationManager 运行时放行
    ℹ /v1/auth/wx-login (server\feige-web\src\main\java\com\feige\web\controller\AuthController.java:102) 通过 PublicApiAuthorizationManager 运行时放行
    ℹ /v1/auth/sms/send (server\feige-web\src\main\java\com\feige\web\controller\AuthController.java:116) 通过 PublicApiAuthorizationManager 运行时放行
    ℹ /v1/auth/phone-login (server\feige-web\src\main\java\com\feige\web\controller\AuthController.java:129) 通过 PublicApiAuthorizationManager 运行时放行
    ℹ /v1/auth/refresh (server\feige-web\src\main\java\com\feige\web\controller\AuthController.java:143) 通过 PublicApiAuthorizationManager 运行时放行
    ℹ /v1/auth (server\feige-web\src\main\java\com\feige\web\controller\AuthController.java:154) 通过 PublicApiAuthorizationManager 运行时放行
    ℹ /v1/auth/admin/captcha (server\feige-web\src\main\java\com\feige\web\controller\AuthController.java:206) 通过 PublicApiAuthorizationManager 运行时放行
    ℹ /v1/auth/admin/forgot-password/verify (server\feige-web\src\main\java\com\feige\web\controller\AuthController.java:214) 通过 PublicApiAuthorizationManager 运行时放行
    ℹ /v1/auth/admin/forgot-password/reset (server\feige-web\src\main\java\com\feige\web\controller\AuthController.java:235) 通过 PublicApiAuthorizationManager 运行时放行
    ℹ /v1/auth/admin/2fa/verify (server\feige-web\src\main\java\com\feige\web\controller\AuthController.java:496) 通过 PublicApiAuthorizationManager 运行时放行
    ℹ /v1/content (server\feige-web\src\main\java\com\feige\web\controller\ContentController.java:476) 通过 PublicApiAuthorizationManager 运行时放行
    ℹ /v1/sensitive-words/v1/sensitive-words (server\feige-web\src\main\java\com\feige\web\controller\SensitiveWordController.java:20) 通过 PublicApiAuthorizationManager 运行时放行
    ℹ /v1/wx (server\feige-web\src\main\java\com\feige\web\controller\WeChatController.java:192) 通过 PublicApiAuthorizationManager 运行时放行
    ✅ 所有 @PublicApi 路径均可通过（注解驱动或 permitAll）

  ── 反向检查: SecurityConfig permitAll 路径是否有对应 @PublicApi ──
    ✅ /doc.html — 非 Controller 路径（豁免）
    ✅ /swagger-ui/** — 非 Controller 路径（豁免）
    ✅ /v3/api-docs/** — 非 Controller 路径（豁免）
    ✅ /webjars/** — 非 Controller 路径（豁免）
    ✅ /favicon.ico — 非 Controller 路径（豁免）
    ✅ /actuator/health — 非 Controller 路径（豁免）
    ✅ /actuator/prometheus — 非 Controller 路径（豁免）
    ✅ /doc.html — 非 Controller 路径（豁免）
    ✅ /swagger-ui/** — 非 Controller 路径（豁免）
    ✅ /v3/api-docs/** — 非 Controller 路径（豁免）
    ✅ /webjars/** — 非 Controller 路径（豁免）
    ✅ /favicon.ico — 非 Controller 路径（豁免）
    ✅ /actuator/health — 非 Controller 路径（豁免）
    ✅ /actuator/prometheus — 非 Controller 路径（豁免）
    ✅ /v1/auth/admin/login — 有对应 @PublicApi 注解
    ✅ /v1/content/home — 有对应 @PublicApi 注解
    ✅ /v1/content/schools — 有对应 @PublicApi 注解
    ✅ /v1/content/plates — 有对应 @PublicApi 注解
    ✅ /v1/announcement/list — 有对应 @PublicApi 注解
    ✅ /v1/sensitive-words/list — 有对应 @PublicApi 注解
    ✅ /v1/payment/paySuccess — 有对应 @PublicApi 注解
    ✅ /v1/payment/refundSuccess — 有对应 @PublicApi 注解
    ✅ /v1/payment/transferSuccess — 有对应 @PublicApi 注解
    ✅ /v1/payment/virtual/callback — 有对应 @PublicApi 注解
    ✅ 所有 permitAll 业务路径均有对应 @PublicApi 注解

  ✅ @PublicApi 注解检查通过。
  ✅ PASS
  🔤 [8/11] 检查 API 调用泛型参数...
  📋 API 泛型参数检查 (574 个文件)
  ✅ 所有 API 调用均包含泛型参数。
  ✅ PASS
  ⏱️  [9/11] 检查 @PostMapping 端点是否有 @RateLimit... ✅ PASS
  🔐 [10/11] PII 脱敏门禁... [S-07] ❌ 发现 6 个潜在 PII 脱敏问题:
    [WARN] C:\Users\Admin\Desktop\feige-campus\server\feige-web\src\main\java\com\feige\web\controller\AuthController.java:215
      Controller 响应中可能泄露 密码 字段: @PostMapping("/admin/forgot-password/verify")
    [WARN] C:\Users\Admin\Desktop\feige-campus\server\feige-web\src\main\java\com\feige\web\controller\AuthController.java:218
      Controller 响应中可能泄露 密码 字段: public CommonResult<ForgotPasswordVerifyResponse> verifyForgotPassword(@Valid @RequestBody ForgotPasswordSendRequest req) {
    [WARN] C:\Users\Admin\Desktop\feige-campus\server\feige-web\src\main\java\com\feige\web\controller\AuthController.java:229
      Controller 响应中可能泄露 密码 字段: return CommonResult.ok(new ForgotPasswordVerifyResponse(user.getSecQuestion1(), user.getSecQuestion2()));
    [WARN] C:\Users\Admin\Desktop\feige-campus\server\feige-web\src\main\java\com\feige\web\controller\AuthController.java:232
      Controller 响应中可能泄露 密码 字段: return CommonResult.ok(new ForgotPasswordVerifyResponse("", ""));
    [WARN] C:\Users\Admin\Desktop\feige-campus\server\feige-web\src\main\java\com\feige\web\controller\AuthController.java:251
      Controller 响应中可能泄露 密码 字段: String attemptKey = "forgot-pwd:attempt:" + user.getUserId();
    [WARN] C:\Users\Admin\Desktop\feige-campus\server\feige-web\src\main\java\com\feige\web\controller\UserController.java:63
      Controller 响应中可能泄露 密码 字段: private final org.springframework.security.crypto.password.PasswordEncoder passwordEncoder;
  [S-07] 阻断模式: 存在 PII 脱敏问题，退出码 1
  ❌ FAIL
     发现未脱敏的 PII 敏感字段，请修复后重新提交。
  🔨 [11/11] Maven 编译门禁... ❌ FAIL
     Maven 编译失败！请修复编译错误后重新提交。
     运行 'mvn compile -B' 查看详细错误。

  ========================================
    安全门禁未通过: 2 个错误
    请修复上述问题后重新提交 PR。
  ========================================
  ```
- **规则 10 失败原始错误行**：`[S-07] 阻断模式: 存在 PII 脱敏问题，退出码 1`（6 条 WARN 清单同上，集中在 `AuthController.java:215/218/229/232/251` 与 `UserController.java:63`）
- **规则 11 未执行声明**：因会话禁止 Maven，规则 11 由 shim 拦截（exit 99），**未执行真实编译**；上表中"❌ FAIL / Maven 编译失败"两行是脚本对非零退出的固定文案，**不代表存在编译错误**。补跑该规则需待 Maven 解禁后执行 `cd server && mvn compile -B -q -Dmaven.test.skip=true`。
- **结论：失败**（规则 10 真实失败 + 规则 11 未执行所致的计数失败）

## 8. docker compose -f docker-v2/docker-compose.yml config --quiet —— **失败**

- **命令**：`docker compose -f docker-v2/docker-compose.yml config --quiet`
- **退出码**：1（两次运行均 1）
- **第 1 次输出（完整，2026-09-22T23:47:07+08:00）**：
  ```
  time="2026-09-22T23:47:07+08:00" level=warning msg="The \"FEIGE_APP_PASSWORD\" variable is not set. Defaulting to a blank string."
  time="2026-09-22T23:47:07+08:00" level=warning msg="The \"RABBITMQ_PASSWORD\" variable is not set. Defaulting to a blank string."
  time="2026-09-22T23:47:07+08:00" level=warning msg="The \"REDIS_PASSWORD\" variable is not set. Defaulting to a blank string."
  time="2026-09-22T23:47:07+08:00" level=warning msg="The \"MYSQL_ROOT_PASSWORD\" variable is not set. Defaulting to a blank string."
  time="2026-09-22T23:47:07+08:00" level=warning msg="The \"REDIS_PASSWORD\" variable is not set. Defaulting to a blank string."
  time="2026-09-22T23:47:07+08:00" level=warning msg="The \"MYSQL_ROOT_PASSWORD\" variable is not set. Defaulting to a blank string."
  error while interpolating services.backend.environment.JWT_ACCESS_SECRET: required variable JWT_ACCESS_SECRET is missing a value: 必须配置 JWT_ACCESS_SECRET
  error while interpolating services.backend.environment.JWT_REFRESH_SECRET: required variable JWT_REFRESH_SECRET is missing a value: 必须配置 JWT_REFRESH_SECRET
  error while interpolating services.backend.environment.PHONE_HMAC_SECRET: required variable PHONE_HMAC_SECRET is missing a value: 必须配置 PHONE_HMAC_SECRET
  error while interpolating services.backend.environment.RSA_PRIVATE_KEY: required variable RSA_PRIVATE_KEY is missing a value: 必须配置 RSA_PRIVATE_KEY
  error while interpolating services.backend.environment.SCHOOL_ENCRYPT_AES_KEY: required variable SCHOOL_ENCRYPT_AES_KEY is missing a value: 必须配置 SCHOOL_ENCRYPT_AES_KEY
  error while interpolating services.backend.environment.TRUSTED_PROXY_PREFIXES: required variable TRUSTED_PROXY_PREFIXES is missing a value: 必须配置 TRUSTED_PROXY_PREFIXES（nginx 之后的网段，否则限流按代理 IP 计数）
  error while interpolating services.backup.environment.MYSQL_PWD: required variable FEIGE_APP_PASSWORD is missing a value: 必须配置 FEIGE_APP_PASSWORD
  error while interpolating services.elasticsearch.environment.[]: required variable ES_PASSWORD is missing a value: 启用 es profile 必须配置 ES_PASSWORD
  error while interpolating services.grafana.environment.GF_SECURITY_ADMIN_PASSWORD: required variable GRAFANA_ADMIN_PASSWORD is missing a value: 必须配置 GRAFANA_ADMIN_PASSWORD
  error while interpolating services.minio.environment.MINIO_ROOT_PASSWORD: required variable OSS_SECRET_KEY is missing a value: 启用 storage profile 必须配置 OSS_SECRET_KEY
  error while interpolating services.minio.environment.MINIO_ROOT_USER: required variable OSS_ACCESS_KEY is missing a value: 启用 storage profile 必须配置 OSS_ACCESS_KEY
  error while interpolating services.mysql.environment.FEIGE_APP_PASSWORD: required variable FEIGE_APP_PASSWORD is missing a value: 必须配置 FEIGE_APP_PASSWORD
  error while interpolating services.mysql.environment.MYSQL_ROOT_PASSWORD: required variable MYSQL_ROOT_PASSWORD is missing a value: 必须配置 MYSQL_ROOT_PASSWORD
  error while interpolating services.mysql-replica.environment.MYSQL_ROOT_PASSWORD: required variable MYSQL_ROOT_PASSWORD is missing a value: 必须配置 MYSQL_ROOT_PASSWORD
  error while interpolating services.mysql-replica.environment.REPLICATION_PASSWORD: required variable MYSQL_REPLICATION_PASSWORD is missing a value: 启用 mysql-ha profile 必须配置 MYSQL_REPLICATION_PASSWORD
  error while interpolating services.rabbitmq.environment.RABBITMQ_DEFAULT_PASS: required variable RABBITMQ_PASSWORD is missing a value: 必须配置 RABBITMQ_PASSWORD
  error while interpolating services.redis.environment.REDIS_PASSWORD_CLI: required variable REDIS_PASSWORD is missing a value: 必须配置 REDIS_PASSWORD
  ```
- **第 2 次输出（复跑排除偶发，2026-09-22T23:47:45+08:00）**：退出码 1。与第 1 次的 diff 仅为前 6 行告警的**行序与时间戳**（compose 对 map 并行输出顺序不固定）；15 条 `error while interpolating ...` 行两次逐字节相同。失败为确定性。
- **失败原因定位（只读核查）**：`docker-v2/docker-compose.yml` 对 14 个变量使用 `${VAR:?必须配置 …}` 语法（未设置即硬错误，docker 渲染为 "required variable ... is missing a value"），如第 363 行 `JWT_ACCESS_SECRET: ${JWT_ACCESS_SECRET:?必须配置 JWT_ACCESS_SECRET}`；且 `docker-v2/` 下无 `.env` / `.env.example`（仓库根也无 `.env`）。因此"无 .env 时仅变量告警、退出码 0"的预期不成立——该文件设计上无环境文件就无法通过插值。
- **补充诊断（非门禁命令，仅澄清失败面）**：以 /tmp 下 dummy 值 env 提供全部 15 个必需变量后：
  ```
  $ docker compose -f docker-v2/docker-compose.yml --env-file /tmp/gate-logs/dummy.env config --quiet
  （无任何输出）
  退出码 0
  ```
  即 compose 文件 YAML 语法本身合法，失败面仅为缺必需变量值。
- **结论：失败**（14 个必需变量缺值；语法诊断通过；如需无 env 校验语法，门禁应加 `--env-file` 模板或文件改用 `:-` 缺省——属修复决策，本报告仅记录事实）

---

## 汇总表

| # | 命令 | 退出码 | 通过/失败 |
|---|------|--------|-----------|
| 1 | `node scripts/v2/check-contract-sync.mjs --require-backend` | 0 | 通过 |
| 2 | `node scripts/v2/check-schema-catalog.mjs` | 0 | 通过 |
| 3 | `node scripts/v2/check-v2-migrations.mjs` | 0 | 通过 |
| 4 | `node scripts/v2/check-ledger-intact.mjs` | 0 | 通过 |
| 5 | `node scripts/v2/assert-v2-only.mjs` | 1 | **失败**（V1_ROUTE ×1，复跑逐字节一致） |
| 6 | `node scripts/check-pii-masking.mjs` | 0 | 通过（报告模式 6 WARN 不阻断） |
| 7 | `bash scripts/security-gate.sh`（规则 11 的 Maven 被 shim 拦截未执行） | 1 | **失败**（规则 10 PII `--strict` 真实失败；规则 11 未执行计入错误） |
| 8 | `docker compose -f docker-v2/docker-compose.yml config --quiet` | 1 | **失败**（14 个 `${VAR:?}` 必需变量缺值；dummy env 诊断 exit 0，语法合法） |

**失败项原始错误行速览**：

- 命令 5：`✗ V1_ROUTE server-v2/feige-infrastructure/src/test/java/com/feige/v2/infrastructure/ai/HttpAiGatewayAdapterTest.java:35  server.createContext("/v1/chat/completions", exchange -> {` / `[assert-v2-only] 失败：V2 交付面被污染，禁止合并`
- 命令 7（规则 10，真实失败）：`[S-07] 阻断模式: 存在 PII 脱敏问题，退出码 1`（6 条 WARN：AuthController.java:215/218/229/232/251、UserController.java:63）
- 命令 7（规则 11）：未执行——shim 拦截 `[mvn-shim] SKIP: Maven 禁止在本验证会话中运行（另一代理占用同一棵树）。` exit 99，Maven 未运行，非编译失败
- 命令 8（示例，共 15 行 error）：`error while interpolating services.backend.environment.JWT_ACCESS_SECRET: required variable JWT_ACCESS_SECRET is missing a value: 必须配置 JWT_ACCESS_SECRET`
