# Mimosa 深扫分诊 — 2026-10-06

scanId: scan-2026-10-05T22-51-42.604Z-44b50cf2ec64 · seal: sha256:042f5cd8…24839 · depth=deep
产物：~/.mimosa/security-scans/project-1c1140784aceba557a00286f/scan-2026-10-05T22-51-42.604Z-44b50cf2ec64
依赖：521 包扫描完成，3 包命中 4 条 advisory（offline advisory 库）

## 结论：findingCount=3（此前 PreToolUse hook 报的 24 项含大量测试夹具，深扫按测试证据边界正确排除）

| # | 位置 | 类 | 分诊 |
|---|------|----|------|
| 1 | apps/admin/src/v2/api/auth.ts:33 | hardcoded-credential | **误报**：API 路径常量 `/api/v2/auth/password`（路由表），非凭据 |
| 2 | server-v2/…/channel/TianqueCodec.java:172 | weak-crypto | 供方协议：天阙渠道报文编码算法由对接规范强制，登记为接受项（如供方支持强算法随协议升级） |
| 3 | server-v2/…/security/Totp.java:111 | weak-crypto | RFC 6238 §5.1 强制 HMAC-SHA1（认证器互通必选），源码注释已声明"已评审接受项，勿顺手升级" |

之前 hook 的 24 项高危 = 上述 3 项主代码 + 21 项测试夹具假凭据/测试密钥（InfrastructureSecurityTest、
WechatPayGatewayTest、client.spec、login/index.spec 等），深扫边界正确不将其计入。
