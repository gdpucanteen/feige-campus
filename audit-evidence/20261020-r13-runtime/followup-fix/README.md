# R-13 运行时验证的 follow-up 修复（2026-10-20）

来源：`../README.md` 的运行时 Test A/B 额外发现两条**可操作性缺陷**（未改源码，已在原简报登记）：

1. **启动失败文案里的示例 SQL 不可执行**：`admin_ip_whitelist.id` 是 `BINARY(16) NOT NULL` 无默认值，
   按原示例 `INSERT INTO admin_ip_whitelist (cidr, note) ...` 实跑报
   `ERROR 1364 Field 'id' doesn't have a default value`（证据 `../test-a-error-message-sql-attempt.log`）。
2. **文案未提示 id 必须是 UUIDv7**：用 MySQL 8.4 的 `UUID()`（v1）播种会在启动校验读表时被
   `PublicId 只接受 UUIDv7` 拒绝（fail-closed 行为正确，但文案误导；证据
   `../test-b-uuidv1-seed-read-failure.log`）。

## 修复（三处文案，行为不变）

| 位置 | 改动 |
|---|---|
| `server-v2/feige-bootstrap/.../security/AdminIpWhitelistStartupCheck.java` | 失败文案示例改为含 `id` 列，并写明 id 是 `BINARY(16)` 的 UUIDv7（32 位十六进制）、MySQL `UUID()` 是 v1 会被拒、须用支持 UUIDv7 的工具生成 |
| `docs/operations/V2-RELEASE-CHECKLIST.md §5.1` | 播种示例同步为 `INSERT INTO admin_ip_whitelist (id, cidr, note) VALUES (X'<uuidv7-hex>', '<cidr>', 'prod admin egress');` + 版本要求说明 |
| `k8s-v2/overlays/production/backend-config-patch.yaml` | 注释里的播种示例同步同上 |

## 验证（隔离副本，避免 PID 3952 占用的共享 target）

```powershell
robocopy server-v2 <tmp-copy> /E /XD target
cd <tmp-copy>
mvn -B -ntp -pl feige-bootstrap -am test `
  -Dtest=AdminIpWhitelistStartupCheckTest,R13SecurityConfigShapeTest `
  -Dsurefire.failIfNoSpecifiedTests=false
```

结果（`mvn-test.log`、`run-meta.txt`）：**BUILD SUCCESS**，`Tests run: 6, Failures: 0, Errors: 0, Skipped: 0`
（AdminIpWhitelistStartupCheck 4 + R13SecurityConfigShape 2）；`mvn exit=0`。

## 边界

本目录只证明"文案修复+编译+单测通过"；真实播种 SQL 的 id 需由部署侧用 UUIDv7 生成
（应用侧 `PublicId.random()` 或等价工具），不同 MySQL 版本的 UUID 函数差异不在本修复内。
