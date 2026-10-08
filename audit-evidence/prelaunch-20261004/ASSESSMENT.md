# prelaunch-20261004 上线前检查——机器执行评估报告

- 战役时间窗：2026-10-04 04:47 – 2026-10-05 04:35（本地）
- 分支：codex/lowcode-platform-foundation（起点 0cd18738，工作树含并行会话同期特性）
- 性质：本文是《V2-PRELAUNCH-INSPECTION-PLAN.md》中**机器可执行部分**的收口报告；人工面（真机/PM 评审/UI 走查/微信提审）未执行，见第 5 节。
- 证据：本目录 43 份文件；缺陷与状态登记见 defects.md。

## 1. 执行摘要

机器可做的检查与修复已全部做完：三端门禁基线、三个高危域静态审查、**11 项缺陷修复（全部测试先行 + 回归锚定）**、真库集成与真 broker 事件链验证、备份恢复演练、迁移演练（含本轮新增 V53 的装拆装）。终态全量 reactor **12/12 模块 BUILD SUCCESS**。

**资金域从"不可进入上线候选"转为缺陷清零**（两个 P0 修复 + 在途唯一 schema 兜底）；交易域剩 1 个 P3 语义建议；事件骨干剩 1 个架构级 P2（现有行为已有文档化兜底）。

## 2. 检查读数（终态）

| 面 | 读数 | 证据 |
|---|---|---|
| 前端 type-check / test | 10/10 任务成功；admin 517 + mini 490 + 共享包全绿 | phase1-baseline、pnpm-test-full.log |
| 前端生产构建 / 锁文件 | pnpm build 3/3 任务成功；pnpm install --frozen-lockfile 通过（无漂移） | pnpm-build.log、pnpm-install-frozen.log |
| i18n 键覆盖 | PASS：四语言（zh-CN/en-US/ja-JP/zh-TW）全命名空间齐平 | i18n-check.log |
| 后端打包验证 | mvn -Pci verify -DskipTests BUILD SUCCESS | mvn-ci-verify.log |
| V2 静态门禁（13 个脚本） | 全 PASS（含 check-sql-shape、v1-blast-radius） | /tmp/gate-*.log、会话日志 |
| 契约同步 | PASS；api:generate 幂等（两次 diff 哈希一致） | api-generate.log |
| 后端全量 reactor | **12/12 BUILD SUCCESS**（终态读数 mvn-full-test-terminal.log） | 同左 |
| 集成测试（真库真中间件） | 245 用例：除并行会话在途特性红卡外全绿；事件链真 broker 27 用例全绿。**排他窗口终读未取得**（并行会话近 24 小时持续活跃——其间落了表态 actors、通知偏好、微信绑定三个特性——5 次碰撞见 ENV-004/006）——移交独占执行者补一次 `clean test` + `-Pintegration test` + `assert-surefire-ran`。注意：其微信绑定特性截至 10-06 01:03 仍在半接线状态（bootstrap 编译不过） | mvn-integration-test.log / -test2.log |
| 迁移演练（真 MySQL） | V1→V53 全装 → 逆序全拆 → 原样装回，4/4 绿 | v53-rehearsal.log、u50-rehearsal-retest.log |
| 备份恢复演练 | D1–D4 全流程当日实测 PASS（GTID PITR 精确到事故前） | closure-gates.log |
| 并发/性能负载 IT | 隔离复跑 8/8 绿（此前红为两会话互踩假红，ENV-004） | concurrency-isolated-retest3.log |
| 闭门聚合门禁 | strict-config FAIL（23 个生产密钥未配置——拒绝式默认正确工作）；alert-delivery BLOCKED_EXTERNAL | closure-gates.log |

## 3. 缺陷修复台账（11 项，全部带回归测试）

| 级别 | 编号 | 摘要 | 验证强度 |
|---|---|---|---|
| P0 | D-B15-001 | 账本嵌套事务重试失效（账实分离+丢事件） | 回归测试 + 全量 + 集成（真库资金 E2E 绿） |
| P0 | D-B15-002 | 换幂等键双退款双倍出金 | 回归测试 + 真库退款 E2E |
| P1 | D-B12-001 | 跑腿交接绕过骑手资质核验 | 回归测试 + 模块 155 绿 + 装配编译 |
| P1 | D-B26-001 | MQ 毒报文卡死消费槽 | 回归测试 + 真 broker 事件链 27 用例绿 |
| P1 | D-B26-002 | 结算回执丢失不自愈 | 回归测试×2 + bootstrap 162 绿 |
| P2 | D-B15-003 | 提现驳回越态（先动账后拒绝） | 定向单测 |
| P2 | D-B26-005 | 类别化重试预算从不生效 | 语义更新测试（旧测试"绿得错误"）+ platform 777 |
| P2 | D-B26-006 | DurableJob 租约接管不增计数 | platform 777 绿 |
| P2 | D-B11-002 | 信用分并发丢增量 | commerce 定向绿 |
| P2 | D-B26-004 | WS 写失败无补发登记 | 三层实现 + infra 9/9 + social 7/7 |
| 卫生 | MIG-001 / BUILD-001 | U50 回滚 BOM；test-jar 陈旧遮蔽 | 迁移演练 4/4；.m2 刷新流程 |

附：**D-B15-004**（D-B15-002 的并发窄口）以 V53 迁移闭环——生成列 + 唯一索引在存储层强制在途唯一，真库演练 + 仓储翻译用例 4/4。

## 4. 未修项（有意为之，非遗漏）

| 编号 | 级别 | 不修理由 | 建议归属 |
|---|---|---|---|
| D-B26-003 | P2 | Inbox PROCESSED 与业务写不同事务：架构级改造（模板重构），现有窗口已由业务幂等键 + 对账兜底并有 javadoc 声明 | 单独立项 |
| D-B11-001 | P3 | 取消 TOCTOU 闭合需 expected-state 透传的 API 形状决策（服务层"已支付取消带退款"是合法内部流程） | PM/架构决策后修 |
| D-B11-003 | P2 | markSold 无调用方属语义缺口，改动面在并行会话在途的二手特性区 | 待其收口 |
| D-B26-007（观察项） | — | 混沌窗口 1 次 account.tenant_id 未复现 | 下次干净全量集成核对 |

## 5. 未验证项（人工面——**不是绿灯，是未做**）

| 项 | 归属 | 阻断性 |
|---|---|---|
| 23 个生产密钥/占位符配置（strict-config FAIL） | 运营/SRE | **上线硬阻断** |
| 微信提审材料 + 正式 appid（当前 touristappid） | PM/SRE | **上线硬阻断**（审核周期 ≥2 工作日） |
| staging compose 人工走查 + 真实支付回调/通知送达/对象存储 | BE 各域 + SRE | 计划 Phase 2/3 |
| 真机矩阵（product-acceptance manualDeviceCases） | MC | 计划 Phase 3 |
| 12 条端到端业务旅程人工串联 | QA | 计划 Phase 6 |
| UI/视觉走查 22 页（含跑腿 D-UI-001 整改） | DS | 计划 Phase 6.5 |
| 压测阈值标定（feed<800ms 等 4 项） | QA+SRE | 计划 Phase 7 |
| PM 62 项顶级评审（62 行评分表） | PM | 计划 Phase 8 |
| 并行会话在途特性红卡（fee snapshot×4、通知扇出×1、读者桶×1） | 并行会话 | 其收口自然转绿 |

## 6. Go / No-Go 姿态

**代码质量面**：具备候选资格——11 项缺陷修复后无已知 P0/P1 存留（并行会话在途特性红卡除外，归属明确）。
**上线就绪面**：未就绪——strict-config（密钥）与微信提审是硬阻断；人工验收面全部未做。
**建议路径**：并行会话收口 → 干净窗口全量集成 + assert-surefire-ran 终读 → 按检查方案 Phase 6–10 执行人工面 → Go/No-Go。

## 7. 流程教训（已写入 defects.md ENV-001…005）

1. `mvn | tail` 管道吞退出码 → 一律全量落盘 + echo EXIT。
2. 双会话并发构建/集成互踩（Windows 文件锁、MySQL 连接挤死、target 共写污染护栏读数）→ 集成套件需互斥；读数必须注明窗口。
3. `-pl` 不带 `-am` 会吃到 .m2 陈旧构件（Jackson 3 迁移前后签名差）→ 定向 IT 前先 install 刷新。
4. 静态门禁全绿 ≠ 真库可用：U50 BOM、退款生成列都只有真库演练能暴露——check-sql-shape 的设计判断持续有效。
