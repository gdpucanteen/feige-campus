# Mimosa Security Scan

- Scan: `scan-2026-09-22T23-05-32.304Z-b33002712797`
- Created: 2026-09-22T23:05:32.304Z
- Depth: deep
- Run status: **inconclusive**
- Findings: 3 (0 business-logic candidate)
- 覆盖缺口:
  - 部分分析阶段未能完整覆盖
  - 调用图部分不完整:部分调用为动态派发或超出分析规模,跨文件可达性可能不完整
- Verdict effect: `none`

## Findings

### HIGH · 硬编码凭据 (apps/mini-program/src/v2/services/api/identity.ts:28)

static · static-finding

password 的凭据值直接写在源码中，提交后可能造成密钥泄露。

### HIGH · 弱加密算法 (server-v2/feige-infrastructure/src/main/java/com/feige/v2/infrastructure/channel/TianqueCodec.java:172)

static · static-finding

MD5 等弱哈希存在实用碰撞攻击，不能提供可靠完整性保护

### HIGH · 弱加密算法 (server-v2/feige-infrastructure/src/main/java/com/feige/v2/infrastructure/security/Totp.java:111)

static · static-finding

用了已被攻破的弱算法（MD5/SHA1/DES/ECB），保护无效


---

This report is a projection of sealed JSON artifacts. It is not runtime verification.
