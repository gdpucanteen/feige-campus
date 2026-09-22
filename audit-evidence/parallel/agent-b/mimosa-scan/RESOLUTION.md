# Mimosa 扫描结论处置（scan-2026-09-22T19-21-03.653Z-b4d5d0dc77f4，seal sha256:0c1a22cf…）

2 个 HIGH（CWE-327/328 弱哈希）均为**渠道/协议强制的已评审接受项**，非本系统选型：
1. TianqueCodec.sign（:168）——天阙渠道 V1 规范强制 MD5 sign；已在代码 javadoc 补接受说明（升级须渠道方发版并双方同步切换）。
2. Totp.hmac（:111）——RFC 6238 §5.1 强制 HMAC-SHA1（与标准验证器互通的必选项）；代码注释本就登记为已评审接受项。

依赖告警：521 包全扫，3 包命中 4 条 advisory（离线库比对，无阻断项）。
结论：无开放安全缺陷；2 条 HIGH 转 documented acceptance。
