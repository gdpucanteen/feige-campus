# Mimosa 深度扫描分诊登记（2026-10-04）

- Scan: `scan-2026-10-03T20-24-17.697Z-3aa868cd32aa`（seal `sha256:116e4d67…e53d4e`，见 seal.json）
- 背景：git commit 前置钩子两次 `scanner_enobufs`（内存不足未出结论），本次按钩子要求后台重跑完整深度扫描。
- 运行状态：**completed / inconclusive**——静态分析边界（动态派发调用图不完整），verdict effect = none。
- 发现：3 条 HIGH，逐条分诊如下，**均非真实可利用漏洞，不需要代码变更**。

| 位置 | 扫描定性 | 分诊结论 |
| --- | --- | --- |
| `apps/admin/src/v2/api/auth.ts:33` | 硬编码凭据 | **误报**。第 33 行是 API 路由常量 `password: '/api/v2/auth/password'`（改密端点路径），不是凭据赋值。扫描器按"字段名 password + 字符串字面量"模式误判。小程序端 `identity.ts` 曾为此把键名改成 `pwd`；admin 端保持 `password` 键名，属命名巧合。 |
| `Totp.java:111` | 弱算法（SHA1） | **误报 / 已评审接受项**。RFC 6238 §5.1 规定默认 OTP 哈希即 HMAC-SHA1（与 Google/Microsoft Authenticator 互通的必选项）；HMAC 构造不受裸 SHA1 碰撞攻击影响。代码注释已明确"勿顺手升级"——换算法等于让所有已绑定设备集体失效。 |
| `TianqueCodec.java:172` | 弱哈希（MD5） | **真实但为外部协议约束**。天阙是历史聚合支付渠道，其回调签名协议就是 MD5（application.yml 天阙配置段已登记"MD5 历史协议"），第三方协议无法单方升级。真实把关是商户密钥签名 + 平台侧回调验签；渠道 `enabled` 缺省 false，未配置即 fail-closed。 |

- 依赖面：521 个包扫描完成，离线通告库命中 3 包 / 4 条（详见 findings.json / coverage.json）。
- 边界声明：本扫描为 static_only（无运行时执行），inconclusive 不构成"项目安全"证明；
  与 `audit-evidence/parallel/agent-b/mimosa-scan-*` 历史报告一样仅代表各自扫描时点。
