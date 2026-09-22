# Agent F 基线（W0）

记录时间：2026-09-22
记录者：Agent F（前端、质量门禁和最终集成）
工作树：维护者工作树（本仓库根目录；本会话开始时分支为 `codex/v2-foundation`，中途被并行会话切至 `codex/v2-agent-e`，两次指向同一提交 `9389610e`，工作树内容不受影响）
基线提交：`9389610e32742cd28a533eaf3e7e959d7bce6eb2`（当前工作树携带其他单元的未提交改动，见下"工作树事实"）

## 工作树事实

- `git status --short` 非空：存在其他执行单元遗留的未提交改动（server-v2、server、apps/mini-program/src/v2/services/api/client.ts 等）。按 §6.1 的约定，这些改动不由 Agent F 处理、不回滚、不提交。
- 未跟踪文件中含 `server/feige-service/src/test-resources-local-only-test-wechat-key.pem.bak` 与 `server/feige-service/src/test/resources/test-wechat-key.txt`，按 §6.5.2 第 4 条按敏感材料对待，Agent F 未触碰、未纳入任何提交。

## 基线读数（整改前）

| 门禁 | 命令 | 读数 | 退出码 |
|---|---|---|---|
| 前端扫描 | `node scripts/check-frontend-bugs.mjs` | 0 错误，134 提示（其中 `apps/admin/src/v2/views/` 68 条、`apps/admin/src/views/page-builder/` 66 条，全部为 BUG-4 硬编码中文） | 0 |
| V2 树纯度 | `node scripts/v2/assert-v2-only.mjs` | mode=v2-tree，1051 文件，0 命中，7 条豁免，通过 | 0 |
| type-check | `pnpm type-check` | 9/9 任务成功（Node v26.4.0 + pnpm 10.0.0；本机存在全局 pnpm，未走 Corepack） | 0 |
| test | `pnpm test` | 全绿（整改后复跑读数，见 agent-report.md；基线时未单独留存，审计报告 §2.0 记载此前环境曾找不到 pnpm） | — |
| build | `pnpm build` | 全绿（同上） | — |

## BUG-4 在 v2/views 的分布（整改对象）

13 个视图文件共 68 条提示：audit-logs 13、users 10、verification-review 8、courses 6、activities 4、announcements 4、boards 4、content-review 4、orders 4、feedback 3、page-release 3、ratings 3、login 2。

注意：扫描器的模板提取正则在第一个 `</template>` 处截断，带 `<template #header>` 的页面实际只扫到头部区域；本单元按"整个模板"整改，而不是只糊住扫描器可见的那部分。
