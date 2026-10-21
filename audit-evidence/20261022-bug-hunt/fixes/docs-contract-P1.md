# 文档/契约/发布闸门漂移修复（2026-10-22 穷尽 bug hunt P1 可仓库内闭环部分）

来源：`audit-evidence/20261022-bug-hunt/docs-contract.md`（P0=0 / P1=5 / P2=14 / P3=3）。
本文件记录已修项与保留项；不重复报告全文。

## 已修

### DC-01 cd-v2 部署/签核绕过切换编排（部分收口）

`cd-v2` 的 deploy 只做 verify-deploy → apply → set image → rollout，**不调用 `blue-green-deploy.ps1`**
（停写闸/迁移校验/观察窗口/回滚决策都在该脚本）。完整自动编排需要真实集群与产品决策，本轮不做替换；
改为**强制人工切换前置**：

- workflow 头部明确声明"切换编排不在本文件"；
- production deploy 增加前置步骤：仓库变量 `V2_PRODUCTION_SWITCH_APPROVED` 必须为 `true`
  （人工执行 blue-green 切换完成后才置位），否则直接 fail-fast，不再静默 apply；
- `release-signoff` 注释改为"生成待签模板，不代替 RELEASE-CHECKLIST §10 人工签核，也不放行门禁"。

### DC-02 契约覆盖下限过松（已修）

`check-contract-sync.mjs` 的 `BACKEND_COVERAGE_MINIMUM` 由 **110 → 289**（现读：前端在调 289 条、
后端实现 289 条），并注释"只许上调；真实下线需先登记理由再下调"。此前可丢 179 条路由仍绿。
验证：`node scripts/v2/check-contract-sync.mjs` exit 0，输出 `前端在调的 289 条已实现 289 条（下限 289）`。

### DC-03 FINAL-REPORT/台账过期数字（已修主要项）

- FINAL-REPORT 头部 HEAD 改为"以 `git log -1` 为准"，不再固化旧短哈希/旧工作树 230 项；
- mini 测试数统一为 1477（R-12 段落）/最新读数；i18n 键数统一 1826（删除 546/745/1453 等旧快照）；
- 新增 R-35（穷尽 bug hunt 修复）与 R-36 行/章节；"R-14/R-15 第一刀已落地"改为"已结案 + 可选规范化 backlog"。

### DC-04/05 契约豁免与证据 7 天规则（登记保留，未修）

- 24 条 `CONTRACT_ONLY_WITH_REASON`（含活动报名/签到、课程/评分等产品未接入口）仍是**登记豁免**，
  不是闭环；契约 PASS 只代表"无未登记差异"。需要产品排期接入或显式下线，不能靠文档改成绿。
- `V2-EVIDENCE-POLICY` 的 7 天失效规则仍无脚本/CI 执行；`check-baseline-table` 仍以 2026-09-21 基线为常驻
  门禁。已登记为发布后治理项，需先定义"哪些门禁允许历史基线、哪些必须本轮重新取证"再实现，避免把历史证据
  一律判红。

## 顺带修正的 P2 文档漂移

- `packages/api-contract/README.md`：错误码 **91→92**、事件 **28→36**（与现读一致）；
- `apps/mini-program/AGENTS.md`：Taro **4.2→4.3**、页面 **21→15**；i18n 段落由"仅中文、不接入"改为
  R-12 实际现状（四语言 1826 键、模板 0 硬编码、3 条脚本例外）；
- `docs/operations/V2-RELEASE-CHECKLIST.md`：门禁数 **8→14**、E 段未判分 **6→3**、迁移 **95/95→96/96**，
  并注明契约覆盖下限 289。

## 验证

```text
node scripts/v2/check-contract-sync.mjs   # exit 0，289/289，下限 289
node scripts/v2/check-gate-runtime.mjs --json  # exit 0，problems=[]
pnpm exec prettier --check .github/workflows/cd-v2.yml  # pass
```

## 边界

- DC-01 的完整 blue-green 自动编排、DC-04 的 24 条契约豁免、DC-05 的证据 7 天执行仍需真实环境/产品排期/
  治理决策，不能在本轮仓库修复中假绿；已在台账 R-35/R-36 与 FINAL-REPORT 残余项登记。
