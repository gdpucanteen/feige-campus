# 共享工作树后端验证（2026-10-20，PID 3952 退出后）

背景：10-20 00:00–09:00 期间另一会话的 `mvn -Psecurity verify`（PID 3952）占用 `server-v2/` 共享 `target/`，
本轮前所有后端验证只能用隔离副本。该进程于 09:03 前后退出（dependency-check 因 RetireJS/TLS 网络失败 exit 1，
属外部工具/网络，不是代码缺陷）。本目录记录其退出后**共享工作树**上的干净验证。

**证据边界**：当前工作树（HEAD `bf3f92fc` + 未提交改动）；`assert-surefire` 为**单测泳道**参数，
R5/R7（IT 后缀/源文件-报告一一对应）在单测泳道不生效属预期（脚本已明确打印"本轮未生效"）；
GitHub Actions 上的提交态仍未被本轮验证。集成泳道证据见 `../20261020-r06-r16-integration/`。

## 三轮（含一次被 R-22 互斥锁正确拦下）

| 轮 | 命令 | 结果 | 证据 |
|---|---|---|---|
| 1 | `mvn -DskipTests install`（08:57 首次尝试） | **被 mvn-lock 拒绝**：检测到并发 Maven PID=44612 | `mvn-install-20261020-085733.log`（R-22 锁真实生效的现场） |
| 2 | `mvn -DskipTests install` + `mvn test`（08:57–09:00，无 clean） | **BUILD SUCCESS**（install 26s / test 1:40）；但 `assert-surefire` 因 `target/` 里**上一轮残留 IT 报告**早于 `--since` 触发 R4 红（不是本轮失败） | `mvn-install/mvn-test-20261020-085755.log`、`assert-surefire-unit-20261020-085755.log` |
| 3 | `mvn clean test`（09:04–09:06，含新增 XFF 回归测试） | **BUILD SUCCESS**（2:16）；`assert-surefire` **EXIT=0**：11 个有测试的模块 / **393 份报告 / 3206 tests / 0 failures / 0 errors / 0 skipped**；R1/R2/R3/R4/R6 全生效 | `mvn-clean-test-20261020-090415.log`、`assert-surefire-clean-20261020-090415.log` |

XFF 回归测试：`XffTrustChainConfigTest`（2 tests）通过——`server-v2/feige-bootstrap/src/test/java/com/feige/v2/bootstrap/e2e/`：
断言 application.yml 生效行是 `forward-headers-strategy: native`（不是 framework），且 4 个 nginx 入口
（proxy.inc/nginx.conf/mini-h5.conf/h5-api-loopback.inc）生效行都把 `X-Forwarded-For` 覆写为 `$remote_addr`，
禁止 `$proxy_add_x_forwarded_for`。这是 2026-10-18 XFF 审计修复的**防回退测试**（此前 10-18 矩阵标为"无测试"）。

## 读取口径

- `mvn-clean-test-*.log` 的 `BUILD SUCCESS` + `assert-surefire-clean-*.log` 的 exit 0 共同构成本轮单元面证据；
  `surefire-totals-clean-*.txt` 是自写 XML 汇总（部分报告解析异常会少计），**以 assert 门禁读数 3206 为准**。
- `clean-run-meta-*.txt` 记录 since/HEAD/退出码与 XFF 报告计数。
- 第 2 轮的 R4 红是"无 clean 时读到旧报告"的正确防御，说明 `--since` 判据不是空转；第 3 轮 clean 后转绿。
- 仍未做的：GitHub runner 上按 CI 提交态跑（CI 绿证据仍缺）；`-Pintegration` 共享树复跑（已有隔离副本证据）。
