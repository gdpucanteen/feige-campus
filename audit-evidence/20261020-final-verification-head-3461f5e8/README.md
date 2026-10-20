# 最终后端验证（HEAD `3461f5e8` + 工作树，2026-10-20 16:35–16:43）

背景：并行会话在 14:58–16:07 连续提交了 9 个整改提交（治理固化/依赖 CVE/限流档位/死信告警/私信敏感词/
cd-v2 骨架/MinIO 备份演练等），这些提交改动了后端代码。本目录记录**在其之后**对当前工作树的最终后端验证。

## 结果

| 检查 | 结果 | 日志 |
|---|---|---|
| `mvn -B -ntp -Pci verify -DskipTests`（首跑） | **FAILURE**：新代码 `JooqAuthorQueryAdapter.findAuthors` 产生 1 个 SpotBugs `UC_USELESS_OBJECT`（并行会话 R-56 作者批量取数遗留的 `homeSchools` 死值） | `mvn-ci-verify.log` |
| 修复：删除该死值（第二个 `homeSchools` 在 `latestVerifications` 中仍被真实使用，仅删 `findAuthors` 里那两行） | — | 代码 diff |
| `mvn -B -ntp -Pci verify -DskipTests`（修复后） | **BUILD SUCCESS**（12 模块，1:26） | `mvn-ci-verify-after-fix.log` |
| `mvn -B -ntp test`（修复后） | **BUILD SUCCESS**（1:40，全模块） | `mvn-unit-tests-after-fix.log` |

`run-meta.txt` / `run-meta-after-fix.txt` 记录 HEAD、worktree 计数与退出码。

## 边界

- 验证对象是 HEAD `3461f5e8` + **未提交工作树**（230+ 项），不是提交态绿；提交后仍需 CI 复跑。
- 这是静态档 + 单测；集成面证据见 `../20261020-shared-tree-integration/`（61 IT/285 tests），
  本次未重复跑 20 分钟集成泳道。
- 新发现的 SpotBugs 项属于整改台账 R-31（CI 静态档修复）的增量：审计清单未覆盖，执行 CI 静态档时发现。
- 未在 GitHub Actions runner 上执行。
