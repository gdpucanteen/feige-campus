# 肥哥校园 — Bug 根因分析与防护规范

> 工程师 G 三轮代码审查共发现 18 个 Bug，本文档对每个 Bug 进行根因归因，制定可落地的防护规范，杜绝同类问题再次发生。

---

## 一、Bug 清单与根因分类

### 分类总表

| 根因类别 | Bug 数 | 占比 | 严重 Bug 数 |
|---------|--------|------|------------|
| A. 测试覆盖缺失 | 3 | 17% | 2 |
| B. 加密/安全方案不完整 | 4 | 22% | 2 |
| C. K8s 安全上下文遗漏 | 5 | 28% | 0 (部署阻断) |
| D. 环境变量配置不闭合 | 2 | 11% | 0 |
| E. 代码冗余/逻辑错误 | 2 | 11% | 0 |
| F. CI 供应链安全 | 1 | 6% | 0 |
| G. 跨平台可移植性 | 1 | 6% | 0 |

---

### A. 测试覆盖缺失（3 个）

#### Bug #1: SchoolServiceImpl 写入时未加密 appSecret
- **现象**: `save()` / `updateById()` 未覆写，管理端创建/更新学校时 appSecret 明文入库
- **根因**: `#179` 修复只覆盖了读取（解密）路径，遗漏了写入（加密）路径。**没有对应的单元测试**验证"写入→读取"的完整往返。
- **防护**: 
  - 要求加解密功能必须有往返测试：`encrypt(plain)` → `decrypt(result)` == `plain`
  - 要求 CRUD 操作必须有"写入后读回验证"测试

#### Bug #2: SchoolEncryptConfig 使用 ECB 模式
- **现象**: 注释声称 AES-256-CBC，实际使用 Hutool `new AES(keyBytes)` 默认 ECB
- **根因**: 开发者依赖第三方库默认行为而非显式指定安全参数。**没有单元测试验证密文随机性**（相同明文加密两次，密文应不同）。
- **防护**:
  - 加密相关代码必须有"随机性测试"：相同明文加密两次，密文必须不同
  - 禁止使用 `new AES(keyBytes)` 无参模式构造器，必须显式指定 Mode/Padding

#### Bug #3: AdminSchoolController 管理端列表泄露 appSecret
- **现象**: `list()` / `all()` 直接返回 School 实体，appSecret 完整暴露
- **根因**: 开发者关注了 API 功能正确性，遗漏了敏感字段脱敏。**没有集成测试验证响应中不包含敏感字段**。
- **防护**:
  - 敏感字段（密钥/密码/Token）在 API 响应中必须脱敏，统一使用 `@JsonSerialize` 或 `@JsonProperty(access = WRITE_ONLY)` 
  - PR Review checklist 增加"敏感字段脱敏"项

---

### B. 加密/安全方案不完整（4 个）

#### Bug #4: SchoolEncryptConfig decryptLegacyEcb 异常处理
- **现象**: 旧 ECB 解密失败时抛 RuntimeException，控制流不清晰
- **根因**: 异常处理设计不足 — 应返回 null/原文降级，而非抛异常
- **防护**: 加解密方法的降级策略必须返回可安全处理的值（null/原文），不抛异常

#### Bug #5: SchoolEncryptConfig ECB→CBC 重写
- **现象**: 已在 Bug #2 中覆盖
- **根因**: 同 Bug #2

#### Bug #6: AdminSchoolController 创建后返回未脱敏
- **现象**: 已在 Bug #3 中覆盖
- **根因**: 同 Bug #3

#### Bug #7: SchoolServiceImpl updateById 重复加密检查
- **现象**: updateById 未检查 `ENC:` 前缀，可能重复加密
- **根因**: 加密方法设计缺少幂等性保证
- **防护**: `encrypt()` 方法入口检查 `ENC:` 前缀（已实现），`updateById` 路径也必须检查

---

### C. K8s 安全上下文遗漏（5 个）

#### Bug #8: backend-deployment.yaml init container 缺少 securityContext
- **现象**: busybox init container 无 securityContext，restricted Pod Security 拒绝
- **根因**: 开发者只关注了主容器安全上下文，遗漏了 init container
- **防护**: K8s YAML 模板要求 Pod 内所有容器（含 init/sidecar）必须配置 securityContext

#### Bug #9: admin-deployment.yaml 缺少 securityContext
- **现象**: admin 容器无 securityContext
- **根因**: 同 Bug #8

#### Bug #10: admin-deployment.yaml nginx 缺少 NET_BIND_SERVICE
- **现象**: `capabilities.drop: [ALL]` 导致 nginx 无法绑定 80 端口
- **根因**: 开发者不了解 nginx 非 root 绑定特权端口需要 `NET_BIND_SERVICE` capability
- **防护**: 非 root 绑定 <1024 端口时必须添加 `NET_BIND_SERVICE` capability

#### Bug #11: backup-cronjob.yaml 缺少 securityContext
- **现象**: MySQL 备份 CronJob 容器无 securityContext
- **根因**: 同 Bug #8

#### Bug #12: canary-deployment.yaml 缺少 securityContext + init container 算法不一致
- **现象**: 灰度 deployment 与主 deployment 安全基线不一致
- **根因**: canary 配置是从主 deployment 复制但未完整同步安全加固
- **防护**: canary deployment 必须与主 deployment 使用相同的安全上下文模板

---

### D. 环境变量配置不闭合（2 个）

#### Bug #13: .env.example 缺少 PAYMENT_CALLBACK_IP_WHITELIST
- **现象**: application.yml 引用了该变量但 .env.example 未定义
- **根因**: 环境变量在 application.yml 中添加后，未同步更新 .env.example
- **防护**: CI 增加"环境变量闭合检查"脚本，比对 application.yml 和 .env.example

#### Bug #14: K8s backend-secret.yaml 缺少 INTERNAL_API_TOKEN
- **现象**: .env.example 有但 K8s Secret 缺失
- **根因**: 环境变量在 Docker 部署和 K8s 部署之间未同步
- **防护**: 同 Bug #13 的闭合检查脚本覆盖 K8s ConfigMap/Secret

---

### E. 代码冗余/逻辑错误（2 个）

#### Bug #15: ContentServiceImpl 重复日志
- **现象**: syncLikeRecordsToDb 中两条完全相同的 log.info
- **根因**: 代码合并/重构时遗留重复代码
- **防护**: SpotBugs / PMD 规则检测连续相同的日志调用

#### Bug #16: ContentServiceImpl 未使用 import
- **现象**: HashSet/HashMap import 在审查过程中差点被误移除
- **根因**: import 管理不规范，部分类使用全限定名（`java.util.HashSet`），部分使用 import
- **防护**: 统一使用 import 而非全限定名，IDE 自动优化 import

---

### F. CI 供应链安全（1 个）

#### Bug #17: Trivy Action 使用 @master
- **现象**: `aquasecurity/trivy-action@master` 浮动版本
- **根因**: 供应链安全意识不足，使用浮动引用而非固定版本
- **防护**: CI 中所有 GitHub Actions 必须使用 `@<version-tag>` 而非 `@master`/`@main`

---

### G. 跨平台可移植性（1 个）

#### Bug #18: init container `tr "." "\n"` 可移植性
- **现象**: busybox 中 `tr` 对 `\n` 的解释可能不一致
- **根因**: 使用了多个外部命令（tr/head/sed）组合，而非更健壮的 shell 内置语法
- **防护**: K8s init container 脚本优先使用 shell 内置语法（IFS 分割），减少外部命令依赖

---

## 二、防护规范

### 规范 1: 加解密往返测试要求

**适用场景**: 任何涉及数据加密/解密的代码

**要求**:
1. 必须有往返测试: `decrypt(encrypt(plain))` == `plain`
2. 必须有随机性测试: `encrypt(plain)` != `encrypt(plain)`（CBC/GCM 模式）
3. 必须有降级测试: 密钥未配置时返回原文
4. 必须有兼容性测试: 旧格式数据能被正确解密

### 规范 2: 敏感字段脱敏要求

**适用场景**: API 响应中包含密码、密钥、Token 等敏感字段

**要求**:
1. 实体类的敏感字段必须使用 `@JsonProperty(access = Access.WRITE_ONLY)` 或在 Controller 层脱敏
2. 列表/详情接口返回前必须对敏感字段执行 `mask()` 处理
3. 集成测试断言响应 JSON 中不包含完整的敏感值

### 规范 3: K8s 安全上下文模板

**适用场景**: 所有 K8s Deployment/StatefulSet/CronJob/Job

**要求**: Pod 内的每个容器（含 init/sidecar）必须配置:
```yaml
securityContext:
  runAsNonRoot: true
  runAsUser: <non-zero-uid>
  runAsGroup: <non-zero-gid>
  readOnlyRootFilesystem: true
  allowPrivilegeEscalation: false
  capabilities:
    drop:
      - ALL
    add:
      - <only-if-needed>  # e.g. NET_BIND_SERVICE
```

### 规范 4: 环境变量闭合检查

**适用场景**: application.yml / .env.example / K8s ConfigMap / K8s Secret

**要求**: CI 中增加检查脚本，确保:
1. `application.yml` 中所有 `${VAR_NAME:...}` 引用在 `.env.example` 中有定义
2. `.env.example` 中所有变量在 `docker-compose.yml` 的 `environment` 中有对应传递
3. K8s `backend-secret.yaml` / `backend-configmap.yaml` 覆盖 `.env.example` 中所有必需变量

### 规范 5: CI Action 版本固定

**适用场景**: `.github/workflows/*.yml`

**要求**:
1. 所有 `uses:` 引用必须使用 `@<version-tag>` 格式（如 `@v4`, `@0.28.0`）
2. 禁止使用 `@master`, `@main`, `@HEAD` 等浮动引用
3. 建议使用 Dependabot 自动管理 Action 版本更新

### 规范 6: K8s YAML 一致性检查

**适用场景**: 主 deployment 与 canary/staging overlay

**要求**:
1. canary deployment 必须与主 deployment 使用相同的 securityContext、resources、volumeMounts
2. CI 中增加 `kubeval` 或 `kube-linter` 校验
3. 使用 Kustomize 的 `commonLabels` / `patches` 确保配置一致性
