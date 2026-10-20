# R-13 安全加固证据（2026-10-20）

依据：`audit-report/report-source.md` R-13（CSP 未下发、支付回调无应用层 IP 白名单、
Admin IP 白名单空表放行）。实现与部署接线分两批完成。

**证据边界**：本目录是应用层/边缘层静态与定向测试证据，不是真实回调端到端/生产 k8s 证据。
未实测项：空表拒绝启动→播种后启动、403→放行回调链路、k8s ingress 源 IP 白名单注解、
真实微信/天阙回调。生产发布仍以 `V2-RELEASE-CHECKLIST.md §5.1` 前置为准。

## 1. 回调应用层 IP 白名单（fail-closed，认证前）

- 新增 `server-v2/feige-web/src/main/java/com/feige/v2/web/security/CallbackIpAllowlistFilter.java`：
  只拦 `/api/v2/callbacks/**`；路径先按管理端细闸同款 `canonicalize` 规范化（防 `%2f`/矩阵参数/双斜杠绕行）；
  IPv4/IPv6/CIDR；**空配置 = 全部 403**；`ORDER = Security 链 -100 - 20`。
- `V2WebConfiguration` 注册 bean（`/api/v2/*`）；`application.yml` 增
  `feige.v2.payment.callback-ips: ${PAYMENT_CALLBACK_IPS:}`。
- 测试 `CallbackIpAllowlistFilterTest`（6 条：未配置 403、显式 127.0.0.1 放行、CIDR、映射地址、
  编码绕过、非法配置启动失败、注册序）。见 `r13-web-security-test.log`：34/34 绿。

## 2. Admin IP 白名单空表 fail-closed（prod）

- 新增 `server-v2/feige-bootstrap/src/main/java/com/feige/v2/bootstrap/security/AdminIpWhitelistStartupCheck.java`：
  `feige.v2.admin.require-configured=true` 时启动期读 `admin_ip_whitelist`，空表/读库失败均拒绝启动；
  错误信息含示例 SQL 与显式降档开关说明。base 默认 false，prod profile 默认 true。
- 测试：`AdminIpWhitelistStartupCheckTest`（4 条）+ `R13SecurityConfigShapeTest`（2 条，读真实 yml 钉键名/默认值/prod 覆盖）。
  见 `r13-bootstrap-test.log`：6/6 绿。
- 部署接线：`docker-v2` staging 基线显式 `FEIGE_V2_ADMIN_IP_WHITELIST_REQUIRED=false`；
  k8s production overlay 显式 `"true"` + 首次部署播种 SQL；staging overlay 显式 `"false"`
  （staging 也跑 prod profile，不显式降档会因空表拒绝启动）。见 `../20261020-r13-deployment-wiring/`。

## 3. CSP-Report-Only（H5 静态站）

- 新增 `docker-v2/nginx/includes/csp-report-only.inc`（报告模式；观察期与切换 enforce 判据写在文件头；
  `connect-src` 预留 Sentry；`frame-ancestors 'none'`）。
- `docker-v2/nginx/conf.d/mini-h5.conf`：server 级 + 6 个自带 `add_header` 的 location 全部 include
  （nginx `add_header` 不继承的坑已在注释说明）。
- 实测：`docker run --rm nginx:1.28-alpine nginx -t` → syntax ok；实起容器 curl `/index.html` 与 SPA `/`
  均返回 `Content-Security-Policy-Report-Only`。见 `r13-evidence-20261020.md`。

## 4. 原始日志

- `r13-web-security-test.log`：feige-web 定向 34 tests 0 failures。
- `r13-bootstrap-test.log`：feige-bootstrap R-13 6 tests。
- `r13-install.log` / `r13-install-bootstrap.log`：编译/安装 BUILD SUCCESS（10 / 12 模块）。
- `r13-evidence-20261020.md`：安全线自述证据（含剩余风险）。
