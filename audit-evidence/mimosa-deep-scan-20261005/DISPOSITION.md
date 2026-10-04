# Mimosa 深度扫描分诊结论 — 2026-10-05

- Scan ID: `scan-2026-10-04T21-52-07.107Z-25df31a14bbc`
- Seal: `sha256:f170d91147e7f3d7a6d98534ac1a9b77b8f5129fbfa2d804bcb78a9ab7ebd13d`
- Depth: deep（全仓静态，无运行时执行）
- Findings: 3 HIGH（0 业务逻辑候选）
- 覆盖缺口（扫描器自报）：部分分析阶段未完整覆盖、调用图部分不完整（动态派发/超规模）
- Verdict effect: none

## 逐项分诊（3/3 均无需变更）

### 1. 硬编码凭据 — apps/admin/src/v2/api/auth.ts:33 【误报】

`password: '/api/v2/auth/password'` 是认证端点路径映射表的字段名，
值是 API 路径而非凭据。与本轮 `client.spec.ts`/`login.spec.ts` 的
夹具误报同族（Mimosa 提交钩子已按相同判定放行）。

### 2. 弱加密算法（HMAC-SHA1）— Totp.java:111 【协议强制，已评审接受项】

RFC 6238 TOTP 标准强制要求 HMAC-SHA1 以与所有标准验证器 App 互通；
HMAC-SHA1 的构造安全性不受裸 SHA1 碰撞攻击影响。代码 javadoc 已明确
记载"安全扫描会按 SHA1 字样报 CWE-327，此处为已评审的接受项，勿顺手
升级——换算法等于让所有已扫码绑定的设备集体失效"。

### 3. 弱加密算法（MD5）— TianqueCodec.java:172 【第三方协议强制】

MD5 大写十六进制签名是天阙开放平台的强制约束（协议事实以 V1 生产实现
为准），移植时已明确"本类不做顺手改进"。升级签名算法需天阙平台侧
变更，非本仓可控。

## 依赖咨询摘要

521 包扫描完成；离线咨询匹配 3 包 / 4 条 advisory（明细见 scan-manifest
与 findings.json 的 dependencySummary）。

## 边界

静态分析产物，非运行时验证；覆盖缺口由扫描器自报（动态派发/超规模）。
结论：三项 HIGH 均为误报/协议约束/已评审接受项，无需代码变更；与
2cf1fcea 的三项 HIGH 分诊结论一致。
