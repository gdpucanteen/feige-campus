# Mimosa 深度安全扫描证据（2026-11-14）

- 生成时间：2026-11-14 06:33–06:34（本地 UTC+8）；时点 HEAD：ea1212702c3ec3d50f52e0df00f2184b4c0d9543（ea1212702，工作树含并行流 WIP）
- 命令：MCP security_scan_start（depth=deep）→ jobId scan-job-mwfjzg7m-90eab2c0fcf4d89c → completed
- scanId：scan-2026-11-13T22-34-15.817Z-6606d5751f28；seal：sha256:758cf59f6dded6d04d0e1eac5e8378822d5e8f69ff4682dcccb26f7713eef133
- 原始密封产物：~/.mimosa/security-scans/project-1c1140784aceba557a00286f/scan-2026-11-13T22-34-15.817Z-6606d5751f28/
- 以下为封印 report.md 原文拷贝：

# Mimosa Security Scan

- Scan: `scan-2026-11-13T22-34-15.817Z-6606d5751f28`
- Created: 2026-11-13T22:34:15.817Z
- Depth: deep
- Run status: **inconclusive**
- Findings: 52 (1 business-logic candidate)
- 覆盖缺口:
  - 部分分析阶段未能完整覆盖
  - 调用图部分不完整:部分调用为动态派发或超出分析规模,跨文件可达性可能不完整
- Verdict effect: `none`

## Findings

### MEDIUM · 敏感操作未观察到角色或权限检查 (apps/mini-program/dist-weapp/common.js:1)

business-logic · inconclusive · candidate

GET /api/v2/admin/errand/riders 被识别为敏感动作；路由 middleware、Nest guard/decorator 与 handler 内未观察到角色或权限约束。

Hypothesis ID: `business:96aee30fc1b2f892ed66`

Proof gaps:

- 动作敏感性来自结构化命名与 HTTP 方法推断。
- 尚未展开全局 guard 与下游授权服务。
- 静态路径不能证明运行时可利用性或 guard 的实际执行顺序。
- 评估结果不改变原 hypothesis、finding 或 verdict。
- 尚未解析到足以支持或反驳假设的具体 repository/ORM 操作。

### MEDIUM · 疑似跨文件污点 (apps/mini-program/dist-weapp/common.js:1)

cross-file · static-finding

环境变量 → dist-weapp/taro.js:1 的 SSRF 服务端请求伪造 server-side request

Proof gaps:

- 静态 advisory 需要人工确认真实数据流和可利用性。

### MEDIUM · 疑似跨文件污点 (apps/mini-program/dist-weapp/common.js:1)

cross-file · static-finding

环境变量 → dist-weapp/vendors.js:2 的 MongoDB 动态排序字段 sort

Proof gaps:

- 静态 advisory 需要人工确认真实数据流和可利用性。

### MEDIUM · 疑似跨文件污点 (apps/mini-program/dist-weapp/common.js:1)

cross-file · static-finding

环境变量 → dist-weapp/taro.js:1 的 命令执行 child_process

Proof gaps:

- 静态 advisory 需要人工确认真实数据流和可利用性。

### MEDIUM · 疑似跨文件污点 (apps/mini-program/dist-weapp/common.js:1)

cross-file · static-finding

环境变量 → render/use-lowcode-page.ts:343 的 SSRF 服务端请求伪造 server-side request

Proof gaps:

- 静态 advisory 需要人工确认真实数据流和可利用性。

### MEDIUM · 疑似跨文件污点 (apps/mini-program/dist-weapp/common.js:1)

cross-file · static-finding

环境变量 → commerce/JooqSettlementCommandQueue.java:123 的 SQL 执行 JDBC

Proof gaps:

- 静态 advisory 需要人工确认真实数据流和可利用性。

### HIGH · page 是 ssrf 入口 (apps/mini-program/dist-weapp/common.js:1)

cross-file · static-finding

不可信数据「环境变量」流入 page() → 污点链：page(sink:ssrf)

Proof gaps:

- 静态 advisory 需要人工确认真实数据流和可利用性。

### HIGH · collect 是 path-traversal 入口 (apps/mini-program/dist-weapp/common.js:1)

cross-file · static-finding

不可信数据「环境变量」流入 collect() → 污点链：collect(sink:path-traversal) （定义于 i18n/i18n.spec.ts）

Proof gaps:

- 静态 advisory 需要人工确认真实数据流和可利用性。

### HIGH · 路径穿越 (audit-evidence/20261022-r14-admin-errand-controller-split/repro/gen_inventory_md.py:71)

static · static-finding

未校验的路径含 ../ 可访问预期之外的文件

### HIGH · 路径穿越 (audit-evidence/20261022-r14-admin-errand-controller-split/repro/r14_split.py:625)

static · static-finding

未校验的路径含 ../ 可访问预期之外的文件

### HIGH · 路径穿越 (audit-evidence/20261022-r14-admin-errand-controller-split/repro/r14_split.py:637)

static · static-finding

未校验的路径含 ../ 可访问预期之外的文件

### HIGH · 路径穿越 (audit-evidence/20261022-r14-admin-errand-controller-split/repro/r14_split.py:639)

static · static-finding

未校验的路径含 ../ 可访问预期之外的文件

### HIGH · 路径穿越 (audit-evidence/20261022-r14-admin-errand-controller-split/repro/r14_split.py:641)

static · static-finding

未校验的路径含 ../ 可访问预期之外的文件

### HIGH · 路径穿越 (audit-report/全量逐行审查-2026-11-09/_tools/add_cross_p2.py:54)

static · static-finding

未校验的路径含 ../ 可访问预期之外的文件

### HIGH · 路径穿越 (audit-report/全量逐行审查-2026-11-09/_tools/add_t3.py:96)

static · static-finding

未校验的路径含 ../ 可访问预期之外的文件

### HIGH · 路径穿越 (audit-report/全量逐行审查-2026-11-09/_tools/dedupe_t2.py:24)

static · static-finding

未校验的路径含 ../ 可访问预期之外的文件

### HIGH · 路径穿越 (audit-report/全量逐行审查-2026-11-09/_tools/final_arbiter.py:259)

static · static-finding

未校验的路径含 ../ 可访问预期之外的文件

### HIGH · 路径穿越 (audit-report/全量逐行审查-2026-11-09/_tools/final_produce.py:181)

static · static-finding

未校验的路径含 ../ 可访问预期之外的文件

### HIGH · 路径穿越 (audit-report/全量逐行审查-2026-11-09/_tools/final_produce.py:187)

static · static-finding

未校验的路径含 ../ 可访问预期之外的文件

### HIGH · 路径穿越 (audit-report/全量逐行审查-2026-11-09/_tools/final_produce.py:205)

static · static-finding

未校验的路径含 ../ 可访问预期之外的文件

### HIGH · 路径穿越 (audit-report/全量逐行审查-2026-11-09/_tools/final_produce.py:228)

static · static-finding

未校验的路径含 ../ 可访问预期之外的文件

### HIGH · 路径穿越 (audit-report/全量逐行审查-2026-11-09/_tools/fix_t3_p3.py:50)

static · static-finding

未校验的路径含 ../ 可访问预期之外的文件

### HIGH · 路径穿越 (audit-report/全量逐行审查-2026-11-09/_tools/freeze_baseline.py:155)

static · static-finding

未校验的路径含 ../ 可访问预期之外的文件

### HIGH · 路径穿越 (audit-report/全量逐行审查-2026-11-09/_tools/freeze_baseline.py:204)

static · static-finding

未校验的路径含 ../ 可访问预期之外的文件

### HIGH · 路径穿越 (audit-report/全量逐行审查-2026-11-09/_tools/freeze_baseline.py:231)

static · static-finding

未校验的路径含 ../ 可访问预期之外的文件

### HIGH · 路径穿越 (audit-report/全量逐行审查-2026-11-09/_tools/gapscan.py:123)

static · static-finding

未校验的路径含 ../ 可访问预期之外的文件

### HIGH · 路径穿越 (audit-report/全量逐行审查-2026-11-09/_tools/gapscan.py:128)

static · static-finding

未校验的路径含 ../ 可访问预期之外的文件

### HIGH · 路径穿越 (audit-report/全量逐行审查-2026-11-09/_tools/gapscan2.py:140)

static · static-finding

未校验的路径含 ../ 可访问预期之外的文件

### HIGH · 路径穿越 (audit-report/全量逐行审查-2026-11-09/_tools/gapscan2.py:143)

static · static-finding

未校验的路径含 ../ 可访问预期之外的文件

### HIGH · 路径穿越 (audit-report/全量逐行审查-2026-11-09/_tools/gapscan2.py:147)

static · static-finding

未校验的路径含 ../ 可访问预期之外的文件

### HIGH · 路径穿越 (audit-report/全量逐行审查-2026-11-09/_tools/gen_findings_md.py:51)

static · static-finding

未校验的路径含 ../ 可访问预期之外的文件

### HIGH · 路径穿越 (audit-report/全量逐行审查-2026-11-09/_tools/gen_index.py:363)

static · static-finding

未校验的路径含 ../ 可访问预期之外的文件

### HIGH · 路径穿越 (audit-report/全量逐行审查-2026-11-09/_tools/gen_ticket_csv.py:214)

static · static-finding

未校验的路径含 ../ 可访问预期之外的文件

### HIGH · 路径穿越 (audit-report/全量逐行审查-2026-11-09/_tools/recount_v3.py:233)

static · static-finding

未校验的路径含 ../ 可访问预期之外的文件

### HIGH · 路径穿越 (audit-report/全量逐行审查-2026-11-09/_tools/recount_v3.py:247)

static · static-finding

未校验的路径含 ../ 可访问预期之外的文件

### HIGH · 路径穿越 (audit-report/全量逐行审查-2026-11-09/_tools/recount_v3.py:253)

static · static-finding

未校验的路径含 ../ 可访问预期之外的文件

### HIGH · 路径穿越 (audit-report/全量逐行审查-2026-11-09/_tools/recount_v3.py:258)

static · static-finding

未校验的路径含 ../ 可访问预期之外的文件

### HIGH · 路径穿越 (audit-report/全量逐行审查-2026-11-09/_tools/recount_v3.py:315)

static · static-finding

未校验的路径含 ../ 可访问预期之外的文件

### HIGH · 路径穿越 (audit-report/全量逐行审查-2026-11-09/_tools/recount.py:294)

static · static-finding

未校验的路径含 ../ 可访问预期之外的文件

### HIGH · 路径穿越 (audit-report/全量逐行审查-2026-11-09/_tools/recount.py:386)

static · static-finding

未校验的路径含 ../ 可访问预期之外的文件

### HIGH · 路径穿越 (audit-report/全量逐行审查-2026-11-09/_tools/split_gap5.py:92)

static · static-finding

未校验的路径含 ../ 可访问预期之外的文件

### HIGH · 路径穿越 (audit-report/全量逐行审查-2026-11-09/_tools/split_gap5.py:97)

static · static-finding

未校验的路径含 ../ 可访问预期之外的文件

### HIGH · 路径穿越 (audit-report/全量逐行审查-2026-11-09/_tools/t2_freeze.py:92)

static · static-finding

未校验的路径含 ../ 可访问预期之外的文件

### HIGH · 路径穿越 (audit-report/全量逐行审查-2026-11-09/_tools/t2_freeze.py:106)

static · static-finding

未校验的路径含 ../ 可访问预期之外的文件

### HIGH · 路径穿越 (audit-report/全量逐行审查-2026-11-09/_tools/t2_merge_do.py:80)

static · static-finding

未校验的路径含 ../ 可访问预期之外的文件

### HIGH · 路径穿越 (audit-report/全量逐行审查-2026-11-09/_tools/w2_drift_mark.py:48)

static · static-finding

未校验的路径含 ../ 可访问预期之外的文件

### HIGH · 路径穿越 (audit-report/全量逐行审查-2026-11-09/_tools/w2_final_fix.py:83)

static · static-finding

未校验的路径含 ../ 可访问预期之外的文件

### HIGH · 路径穿越 (audit-report/全量逐行审查-2026-11-09/_tools/w2_merge_do.py:24)

static · static-finding

未校验的路径含 ../ 可访问预期之外的文件

### HIGH · 路径穿越 (audit-report/全量逐行审查-2026-11-09/_tools/w2_merge_v3.py:25)

static · static-finding

未校验的路径含 ../ 可访问预期之外的文件

### HIGH · SSRF 服务端请求伪造 (audit-evidence/defense-20261019T230512Z/rate-bench.py:16)

static · static-finding

动态 URL 未经协议、目标主机和解析后 IP 边界校验就进入服务端请求，可能访问内网、云元数据或本机服务。

### HIGH · 弱加密算法 (server-v2/feige-infrastructure/src/main/java/com/feige/v2/infrastructure/channel/TianqueCodec.java:172)

static · static-finding

MD5 等弱哈希存在实用碰撞攻击，不能提供可靠完整性保护

### HIGH · 弱加密算法 (server-v2/feige-infrastructure/src/main/java/com/feige/v2/infrastructure/security/Totp.java:111)

static · static-finding

用了已被攻破的弱算法（MD5/SHA1/DES/ECB），保护无效


---

This report is a projection of sealed JSON artifacts. It is not runtime verification.

## 人工定性（2026-11-15 补记）

唯一业务逻辑候选（riders 端点"未观察到权限约束"）**定性为误报**，证据链：

1. `feige-web/src/main/java/com/feige/v2/web/security/AdminPermissionInterceptor.java:100`
   注册表规则 `new Rule(null, "/api/v2/admin/errand/riders**", "errand.riders")`——
   该拦截器注册于 `/api/v2/admin/**`（V2WebConfiguration:210），逐请求强制"路径+方法→权限键"。
2. 粗闸 `V2AdminRequests`（认证 + 管理角色族）在细闸之前；自定义角色账号由细闸放行标记放行。
3. 应用层再按 `actor.tenantId()` 做租户隔离（V2AdminErrandRiderController:103）。

误报根因：扫描器只识别注解/Nest-guard 形态的授权，未识别 HandlerInterceptor 注册表形态。
51 条静态污点 advisory 中的 dist-weapp 锚点漂移亦同源（把构建产物当源码扫）。
建议（不改变本密封产物，供下轮扫描参考）：扫描面排除 dist-weapp/ 构建产物，
并在授权识别面补 HandlerInterceptor 形态。
