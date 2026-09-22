# reactor-default-triage — server-v2 全模块（除 feige-bootstrap）默认 profile 单元测试

- 执行角色：Agent D（测试执行）
- 日期：2026-09-22 23:46 (+08:00)
- 工作目录：`C:\Users\Admin\Desktop\feige-campus\server-v2`
- 命令（与任务指定完全一致，未做任何改动）：

  ```
  mvn -B -ntp test -pl feige-kernel,feige-contracts,feige-identity,feige-content,feige-social,feige-commerce,feige-money,feige-platform,feige-infrastructure,feige-web
  ```

  未包含 feige-bootstrap（与 Agent B 的集成测试运行互斥）。未执行 install。默认 profile 自动排除 integration 组，全程未依赖 Docker。
- 完整日志：`audit-evidence/parallel/agent-b/reactor-default-all.log`（1,168,498 字节，MD5 `ab2dacf2eb8205bfeca766e083423fdf`，与 `/tmp/agent-d-reactor.log` 一致）

## 结果总览

- **BUILD SUCCESS**，10/10 模块 SUCCESS，总耗时 40.184 s，完成于 2026-09-22T23:46:22+08:00。
- 合计 **Tests run: 1753, Failures: 0, Errors: 0, Skipped: 0**。
- 反假绿交叉验证：各模块 `target/surefire-reports/*.txt` 共 199 个报告文件，逐文件累加 Tests/Failures/Errors 与 Maven 汇总行完全吻合（1753/0/0），非空跑、非假绿。
- 注：预估 10~30 分钟，实际 40 s——编译均为 "Nothing to compile - all classes are up to date"（增量），单元测试本身很快，属正常。

## 每模块明细（Reactor 顺序）

| # | 模块 | Tests run | Failures | Errors | Skipped | 耗时 | 结果 |
|---|------|-----------|----------|--------|---------|------|------|
| 1 | feige-kernel | 21 | 0 | 0 | 0 | 1.307 s | SUCCESS |
| 2 | feige-contracts | 7 | 0 | 0 | 0 | 0.643 s | SUCCESS |
| 3 | feige-identity | 67 | 0 | 0 | 0 | 1.112 s | SUCCESS |
| 4 | feige-content | 98 | 0 | 0 | 0 | 1.078 s | SUCCESS |
| 5 | feige-social | 27 | 0 | 0 | 0 | 0.940 s | SUCCESS |
| 6 | feige-commerce | 58 | 0 | 0 | 0 | 1.114 s | SUCCESS |
| 7 | feige-money | 71 | 0 | 0 | 0 | 1.121 s | SUCCESS |
| 8 | feige-platform | 158 | 0 | 0 | 0 | 2.476 s | SUCCESS |
| 9 | feige-infrastructure | 721 | 0 | 0 | 0 | 12.657 s | SUCCESS |
| 10 | feige-web | 525 | 0 | 0 | 0 | 17.448 s | SUCCESS |
| — | **合计** | **1753** | **0** | **0** | **0** | 40.184 s | **BUILD SUCCESS** |

## infrastructure 近期改动范围专项确认（Agent B 改动区）

以下重点包的测试类**确实被执行且全部通过**（来源：surefire-reports 实际报告文件，非仅日志）：

| 测试类 | Tests | 结果 |
|--------|-------|------|
| `com.feige.v2.infrastructure.http.ResilientHttpTest` | 7 | 通过（含熔断器计入 429/5xx 失败率后的行为，无回归） |
| `com.feige.v2.infrastructure.rabbit.RabbitEventPublisherConsumerRoundTripTest` | 4 | 通过 |
| `com.feige.v2.infrastructure.rabbit.RabbitDeadLetterRedriveTest` | 4 | 通过 |
| search / storage / mediascan / ai / notify 相关测试类 | 共 13 个类 | 全部通过（如 `ai.HttpAiGatewayAdapterTest` 等） |

## 失败分诊

**无任何失败**，无 surefire 失败报告可读，无需根因分析。

失败分类统计：【infrastructure/http 韧性层相关】= 0；【其他域】= 0；【环境】= 0。

## 重跑说明

任务约束允许"如有失败重跑一次排除偶发"。第 1 次运行为零失败的 BUILD SUCCESS，无偶发失败需要复核，故未执行第 2 次（feige-bootstrap 模块自始至终未触碰）。

## 结论

server-v2 除 feige-bootstrap 外全部 10 个模块在默认 profile 下单元测试**无回归**：1753/1753 通过，0 失败 / 0 错误 / 0 跳过；Agent B 近期改动的 infrastructure/http（ResilientHttp 熔断器）与 infrastructure/rabbit 区域测试全部通过。
