# BUG-4 硬编码文案基线路径可移植性修复（2026-10-22）

## 发现

平行会话的 2026-10-22 上线前审查（`audit-evidence/20261022-pre-launch-audit/`）在
另一 Windows 工作树（不同绝对路径）与 CI（ubuntu-latest）预期上发现：
`scripts/bug4-baseline.json` 的 `perFile` 键是 `C:\Users\Admin\...` 绝对路径，
`findRegressions()` 用当前扫描文件的绝对路径查基线；换工作树路径（或 Linux runner）后，
基线里所有文件都"不在扫描范围"，BUG-4 门禁必然红。这是 **CI 阻断级**问题（P1）。

## 修复

`scripts/check-hardcoded-ui-text.mjs`：

1. 新增 `repoRelative(p)`：统一输出仓库根相对路径 + 正斜杠（`apps/admin/...`）；
2. `summarize()` 的 `perFile` 键改用 `repoRelative`；
3. 主入口与 `scripts/check-frontend-bugs.mjs` 的 `findRegressions(sum, base, scanned)` 中
   `scanned` 也统一为 `files.map(repoRelative)`（否则相对键与绝对 scanned 不一致，会全部误报）；
4. 重新生成 `scripts/bug4-baseline.json`（12 个文件，ui=151 / other=0，键全部为相对路径）。

## 验证

| 检查 | 结果 |
|---|---|
| 主工作树 `node scripts/check-hardcoded-ui-text.mjs` | **EXIT=0**：49 个 .vue，ui=151（基线 151）、other=0，棘轮通过 |
| 主工作树 `node scripts/check-frontend-bugs.mjs` | **EXIT=0**：0 errors / 0 hints（BUG-4 ui=151 不变） |
| **异路径工作树**（`git worktree add --detach C:\Users\Admin\Desktop\feige-bug4-portable-test HEAD`，复制修复后脚本+基线） | BUG-4 **EXIT=0**、check:bugs **EXIT=0**（证明不再依赖绝对路径） |
| `scripts/bug4-baseline.json` 键形态 | 全部形如 `apps/admin/src/...`（无盘符/反斜杠） |

## 边界

- 未在真实 GitHub Actions ubuntu runner 上跑（本机无 runner 权限）；异路径 worktree 是对
  "路径变化导致基线失效"的确定性复现与修复验证，Linux 上仅路径分隔符不同，键已统一正斜杠。
- 基线数值本身未变（ui=151/other=0），只改键空间；BUG-4 的"回潮判据"语义未变。
- 平行会话的 `audit-evidence/20261022-pre-launch-audit/` 与 `audit-findings/上线前权威审查报告-2026-10-22.md`
  为未跟踪文件，本会话未改动/未提交。

## 复现命令

```powershell
node scripts/check-hardcoded-ui-text.mjs --update-baseline
node scripts/check-hardcoded-ui-text.mjs
node scripts/check-frontend-bugs.mjs
# 异路径验证
git worktree add --detach C:\Users\Admin\Desktop\feige-bug4-portable-test HEAD
# 复制修复后的 scripts 三件套到该 worktree 后：
node scripts/check-hardcoded-ui-text.mjs   # 期望 EXIT=0
git worktree remove --force C:\Users\Admin\Desktop\feige-bug4-portable-test
```
