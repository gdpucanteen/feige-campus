# 肥哥校园 — Code Review Checklist

> PR 提交前必须逐项检查。任何一项标记为 ❌ 时，必须修复后才能合并。

---

## 一、安全审查

### 1.1 敏感数据处理
- [ ] 密码、密钥、Token 等敏感字段不在 API 响应中明文返回（必须脱敏）
- [ ] 数据库中存储的敏感字段必须加密（AES-256-CBC 或更强）
- [ ] 加密使用 CBC/GCM 模式（禁止 ECB），每次加密使用随机 IV
- [ ] 加解密方法有降级策略（密钥未配置或解密失败时返回原文/null，不抛异常）
- [ ] 环境变量中引用的密钥没有硬编码默认值（`:` 后为空或必填 `:?`）

### 1.2 注入防护
- [ ] SQL 查询使用参数化方式（MyBatis-Plus LambdaQueryWrapper 或 `#{}` 占位符）
- [ ] 用户输入在拼接 SQL 前经过校验
- [ ] XSS 过滤已启用（`Jsoup.clean` 或等效方案）
- [ ] 用户上传文件类型/大小已限制

### 1.3 权限控制
- [ ] 敏感操作有权限注解（`@PreAuthorize`）
- [ ] 跨校数据隔离（schoolId 过滤）
- [ ] 限流注解已配置（`@RateLimit`）

---

## 二、K8s / Docker 审查

### 2.1 Pod 安全上下文
- [ ] Pod 内所有容器（含 init/sidecar）都配置了 `securityContext`
- [ ] `runAsNonRoot: true`
- [ ] `runAsUser` / `runAsGroup` 为非 0 值
- [ ] `readOnlyRootFilesystem: true`（且需要写入的目录已挂载 emptyDir）
- [ ] `allowPrivilegeEscalation: false`
- [ ] `capabilities.drop: [ALL]`（需要额外权限时仅添加 `NET_BIND_SERVICE`）

### 2.2 资源限制
- [ ] 所有容器配置了 `resources.requests` 和 `resources.limits`
- [ ] JVM `-Xmx` ≤ 容器 memory limit 的 75%
- [ ] ResourceQuota 已配置

### 2.3 镜像安全
- [ ] 镜像使用具体版本 tag（非 `latest`）
- [ ] 生产环境建议使用 `@sha256:<digest>` 固定
- [ ] Dockerfile 使用多阶段构建
- [ ] 非 root 用户运行

### 2.4 高可用
- [ ] Deployment `replicas` ≥ 2
- [ ] PodDisruptionBudget 已配置
- [ ] 健康探针（readiness/liveness/startup）已配置
- [ ] 优雅关闭已配置（`SIGTERM` 处理）

---

## 三、CI/CD 审查

### 3.1 Action 版本
- [ ] 所有 `uses:` 使用 `@<version-tag>` 而非 `@master`/`@main`
- [ ] Action 版本定期通过 Dependabot 更新

### 3.2 安全扫描
- [ ] Trivy 文件系统扫描已启用
- [ ] Trivy 镜像扫描已启用
- [ ] OWASP Dependency-Check 已启用
- [ ] SpotBugs 静态分析已启用

### 3.3 环境变量闭合
- [ ] ⚠️ 无机审：V1 的 `scripts/check-env-consistency.sh` 已随 V1 下线删除（它硬编码读根目录 `docker-compose.yml`，那个文件也已不在），V2 版按 `docs/architecture-v2/CONFIGURATION.md` 的登记仍需新建。在此之前这一项只能人工过下面两条
- [ ] application.yml 中所有 `${VAR}` 在 .env.example 中有定义
- [ ] K8s Secret/ConfigMap 覆盖所有必需变量

---

## 四、代码质量

### 4.1 测试覆盖
- [ ] 加解密功能有往返测试（encrypt→decrypt 一致性）
- [ ] 加密有随机性测试（相同明文→不同密文）
- [ ] CRUD 有"写入后读回"测试
- [ ] 敏感字段不在 API 响应中有断言验证

### 4.2 异常处理
- [ ] Redis 返回 null 时有降级处理（不绕过限流/关键逻辑）
- [ ] 外部 API 调用有超时配置
- [ ] try-catch 块的降级逻辑合理（不吞异常、不抛不当异常）

### 4.3 API 请求安全 (BUG-C/E/H/L 防御)
- [ ] **401 重试策略**: 写请求(POST/PUT/DELETE)遇到401不重试，直接引导重新登录（防止重复支付/发帖/下单）
- [ ] **废弃 API 禁用**: 不使用 `escape()`/`unescape()`，改用 `TextEncoder`/`TextDecoder` 或 `encodeURIComponent`/`decodeURIComponent`
- [ ] **API 泛型参数**: 所有 `request()` 调用必须显式指定泛型类型，禁止 `request<unknown>()` 或无泛型调用 (**CI 强制阻断**)
- [ ] **监听器生命周期**: `addEventListener`/`authEvents.on()` 等事件监听器在组件卸载或 HMR 时正确取消注册（`removeEventListener`/返回的取消函数），避免内存泄漏和重复回调
- [ ] **缓存写后失效**: POST/PUT/DELETE 请求成功后清空 GET 请求缓存，防止读到旧数据
- [ ] **@PublicApi 一致性**: 新增公开接口同时标注 `@PublicApi` 并在 `SecurityConfig` 中配置 `permitAll()`

### 4.4 代码规范
- [ ] 无重复日志输出
- [ ] 无未使用的 import
- [ ] 无全限定类名（使用 import）
- [ ] ESLint / SpotBugs / PMD 检查通过
- [ ] CI 门禁脚本全部通过:
  - `node scripts/check-api-types.mjs` (API 泛型检查)
  - `node scripts/check-public-api.mjs` (@PublicApi 一致性检查)

> 注：`scripts/check-deprecated-api.mjs`、`scripts/check-html-sanitizer.mjs`、`scripts/regression-guard.mjs`
> 已删除——三者均无任何执行者（CI / husky / turbo / package.json scripts / 源码 import 皆不调用），
> 属 V1 时代遗留的"空转门禁"。废弃 API 禁用改为人工评审项（见上一节）。

---

## 五、K8s YAML 特定检查

### 5.1 Namespace 与 Pod Security
- [ ] Namespace 定义不重复（不在多个 YAML 文件中定义同一 Namespace）
- [ ] Pod Security Standards 标签已配置
- [ ] NetworkPolicy 已配置

### 5.2 配置一致性
- [ ] canary deployment 与主 deployment 使用相同的安全上下文
- [ ] canary 的 init container 算法与主 deployment 一致
- [ ] Staging/Production overlay 的 replicas 合理
- [ ] Kustomize `namespace` 字段设置正确
