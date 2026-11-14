# GAP5-b6 / GAP5-b7 逐行审查报告

- reviewer: `GAP5@wave1`
- 审查日期: 2026-11-09
- 范围: 90 文件 / 约 4,788 残差行
- 只读、禁 git、禁抽样；每文件从 `start+1` 读到磁盘真实末行

## 一、范围与覆盖

| 批次 | 文件数 | 残差行 | 首文件 | 末文件 |
| --- | --- | --- | --- | --- |
| GAP5-b6 | 45 | 3,882 | `packages/i18n/src/index.ts` | `scripts/v2/fixtures/sql-shape/QualifiedSelfRef.java` |
| GAP5-b7 | 45 | 911 | `server-v2/dependency-check-suppressions.xml` | `server-v2/.../AgreementService.java` |

两批合计 90 文件全部读至磁盘末行，无跳行、无抽样。已被 `GAP3-i18n-admin` 覆盖的 `packages/i18n/src/locales/zh-CN/admin.json`（rt=5655）与 `zh-TW/admin.json`（rt=5655）不在本批清单内，核验一致，不重读。

## 二、关键判读

### 2.1 i18n 回退链（fail-soft 但有静默分支）

`packages/i18n/src/index.ts`：

- `fallbackLocale: 'zh-CN'`（line 118）：缺 key 时显示中文兜底，不显示原始 key。这是 fail-soft（不白屏），不是 fail-closed。
- 模块加载失败时递归加载 zh-CN 模块（lines 148-150）：`if (locale !== 'zh-CN') { await loadLocaleModule('zh-CN', moduleName); }`，确保非中文模块加载失败时用户看到中文而非 raw key。
- **静默分支**：line 140 `if (!loader) return`——未注册的 locale/module 组合直接返回，无日志无 metric。这是 P2：业务侧请求加载未注册模块时，问题不可观测。
- line 145 `console.warn` 仅在模块加载抛异常时触发，loader 缺失分支不经过此 warn。

### 2.2 dependency-check-suppressions.xml（安全门禁干净）

仅压了 2 条 CVE：
- CVE-2020-29582（Kotlin stdlib 1.9.25）
- CVE-2019-3826（Prometheus Java client）

两条均有 `<notes>` 审查理由（Reviewed 2026-09-25）和 `until="2026-12-31Z"` 时间边界，packageUrl regex 精确到版本。无抑制理由缺失条目。安全门禁干净。

### 2.3 服务端通知文案硬编码中文

- `TradeOrderNotificationHandler.java` lines 84/102/118：硬编码中文通知标题作为 override 缺失时的默认值（"您的二手订单已发货""订单已完成，货款待结算""您的退款已处理完成"）。
- `SocialNotificationEventHandler.java` lines 162-178：`titleOf()` 全量硬编码中文通知文案。
- 虽有 `templateOverrides` 端口支持租户级模板覆盖，但默认文案仅中文，非中文 locale 用户收到的推送标题始终为中文。
- 额外问题：`overrideOf()` lines 135-137 `catch (RuntimeException failure) { return null; }` 将模板查询异常静默视为未配置，无日志无堆栈。

### 2.4 资金与租户边界（干净）

- `TradeFundsPolicy.normalize()`（lines 43-51）：null/blank/未知值一律默认 `MATCH_ONLY`，fail-closed，不静默回落到代收模式。
- `MoneyValues.requireColumn()`（lines 46-52）：对 NULL 非空列抛 INTERNAL_ERROR 带描述，不 NPE 冒进 500。
- `JooqLedgerRepositoryTest`（line 308-318）：`findPlatformAccount` 只认本校账户，WHERE 里无 `tenant_id IS NULL` 公共户回退。
- `callback-ip.inc`：默认 `deny all`，fail-closed。
- `LowcodeSchemaPrecheck`（line 752）：扫描 `javascript:`/`vbscript:`/`data:text/html`/`<script`，XSS 防护到位。

### 2.5 Docker / Nginx 配置

- `dependency-check-suppressions.xml` 安全门禁干净（见 2.2）。
- `v2-spotbugs-excludes.xml`：所有 Match 均有日期戳理由注释，逐类点名不通配，无资金/租户/访问策略相关豁免。
- `docker-v2/backend/Dockerfile`：line 38 硬编码 `Asia/Shanghai` 时区；line 46 JAVA_OPTS 硬编码 `-Xms512m -Xmx1g`；line 48 `SERVER_PORT=8082`。这些是 ENV 默认值可被覆盖，但烘焙进镜像。
- `docker-v2/mysql/conf.d/my.cnf` line 6：`default-time-zone = '+08:00'`，与应用 UTC 约定不一致（DATETIME(6) 列不受影响，但 DB 端时间函数返回 +08:00）。
- `docker-v2/nginx/ssl/privkey.pem`：RSA 2048 位私钥明文提交进 VCS（自签证书 feige-v2-local，有效期 2026-09-27 至 2027-09-27）。**P1**。

### 2.6 i18n 脚本不一致

`packages/i18n/scripts/aggregate-locales.cjs` 的 modules 列表含 `common` 和 `mini`，但 `index.ts` 的 MODULE_NAMES（lines 17-20）不含这两个。P3，不影响正确性但增加维护困惑。

### 2.7 其他

- `docker-v2/logs/mysql/slow.log`：开发测试环境 DROP DATABASE 语句进版本控制。P3。
- `design-tokens.scss` line 623：`.feige-price { color: #ef4444; }` 硬编码 hex，未走设计令牌。P3。
- `csp-report-only.inc`：CSP 为 Report-Only 观察期，非强制；well-documented，已知中间状态。

## 三、Finding 汇总

| 级别 | 数量 | ID 列表 |
| --- | --- | --- |
| P0 | 0 | — |
| P1 | 1 | GAP5-b6b7-P1-001 |
| P2 | 3 | GAP5-b6b7-P2-001 / P2-002 / P2-003 |
| P3 | 5 | GAP5-b6b7-P3-001 ~ P3-005 |

完整 finding 明细见 `GAP5-b6b7-findings.csv`（13 列）。

## 四、回读核对（3 条）

1. **GAP5-b6b7-P2-001**（i18n/src/index.ts:140）：回读 lines 110-159，确认 line 140 原文为 `if (!loader) return;`，line 145 为 `console.warn(...)`，line 148-150 为 zh-CN 递归回退。行号准确。
2. **GAP5-b6b7-P2-002**（TradeOrderNotificationHandler.java:135-137）：回读 lines 80-139，确认 line 135-137 原文为 `} catch (RuntimeException failure) { return null; }`，line 127 注释明确写"查询异常视为未配置"。行号准确。
3. **GAP5-b6b7-P1-001**（privkey.pem:1-28）：回读确认文件第 1 行为 `-----BEGIN PRIVATE KEY-----`，第 28 行为 `-----END PRIVATE KEY-----`，共 28 行。fullchain.pem 第 3 行 CN=feige-v2-local。行号准确。

## 五、产物

- `parts/GAP5-b6b7-报告.md`（本文件）
- `parts/GAP5-b6b7-ledger.csv`（10 列，90 行）
- `parts/GAP5-b6b7-findings.csv`（13 列，9 条 finding）
