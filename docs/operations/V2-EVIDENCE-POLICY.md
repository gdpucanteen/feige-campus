# V2 审计证据管理规范（V2-EVIDENCE-POLICY）

> 适用范围：本仓库一切「验证输出」——门禁脚本输出、构建/测试日志、恢复演练记录、监控 smoke、发布判据读数。历史报告（`audit-findings/`）不受本规范约束，它们只代表各自审查时点。

## 1. 证据生成规则

1. **带时间戳**：证据文件名或目录名必须含生成时间，格式 `YYYYMMDD` 或 `YYYYMMDDTHHMMSSZ`（UTC），如 `audit-evidence/w8/recovery-drill-20261020.txt`。禁止 `latest.txt`、`final.txt` 这类无时间名。
2. **三件套齐全**：每份证据必须包含——**生成命令原文**（含 flags）、**命令完整输出**（或采样说明）、**生成时间与时点 HEAD**（`git rev-parse HEAD`）。缺一项即不构成证据。
3. **环境前提**：docker-backed 证据须注明 daemon / 中间件版本；真实回调（支付、通知）证据须注明对接的是 staging 还是生产。

## 2. 证据引用与失效判据

1. **引用即校验**：任何文档/报告引用证据时，必须核对证据生成时间与当时 HEAD 与当前 HEAD 的差距。提交历史发生 V2 主链合并、迁移版本跃升、中间件切换后，旧证据**不自动成立**。
2. **7 天失效线**：closure 类判据（「全量测试通过」「恢复演练成功」「告警送达实测」）的证据距引用时点 HEAD **超过 7 天**，视为判据不成立，须复跑留新证据；复跑后旧证据保留但首行标记 `> SUPERSEDED: 被 <新证据路径>（<日期>）取代。`
3. **禁止冒充**：不得用旧证据支撑当前发布判据；`docs/README.md` 的「状态注记」列就是为此存在。

## 3. 引用格式模板

```markdown
- <判据描述>：命令 `node scripts/v2/check-xxx.mjs`，
  输出见 [audit-evidence/wX/xxx-YYYYMMDD.txt](路径)，
  生成时间 YYYY-MM-DD HH:MM（HEAD=<短 hash>）；
  若距引用时点 >7 天：本判据待复跑。
```

## 4. 存储位置

- 当前证据：`audit-evidence/`（按周/按专题分目录，带时间戳文件名）；其中 `.*.txt`、`.*.json`、`step-3-login.json` 等敏感落盘已被 `.gitignore` 排除，只留可公开复跑的文本。
- 历史报告：`audit-findings/`，仅代表各自审查时点。
- 两者边界见 `docs/README.md` §4。
