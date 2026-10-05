# 投票机制重建·前半批 staging 验收 — 2026-10-06

提交：cfa91898（V57 双事实表 + POLL 回归 + votePoll + 详情投票态）+ SpotBugs EI_EXPOSE_REP 归零修正

## staging 实测通过

1. **发投票帖**（2 选项 麻辣烫/烧烤）→ 201，content_poll_option 两行按 option_index 0/1 落库（utf8mb4 验证中文完好）
2. **坏选项发布**（单选项）→ 400 `投票帖必须携带 2~4 个选项，实际 1`（log 佐证单一规则源生效）
3. V57/V58 迁移应用（flyway head=58）、双后端 readiness UP
4. 全 reactor clean test BUILD SUCCESS（231/780/735/162）；contract 35；spotbugs 0；schema-catalog 含 UPDATE 建模后自检 15 类破坏全检出

## 遗留（下半批首项修复）

- **详情 poll=null**：pollStateOf 静默 catch 吞掉了根因（无日志）。发布/存储/迁移全通，
  读回链路（pollOptionsOf→counts→myVote 组装）某处抛错被降级。下一步：给该 catch 加 WARN 日志定位
  （怀疑方向：JooqPollVoteRepository.countsByOption 的 `row.get("votes", Long.class)` 别名取值，
  或 outlet 的 pollVotes 注入时序）。
- 投票端点 400 是 poll=null 的下游（OPT 空导致请求体绑定失败），修复 poll 读回后一并复验投票/改票/计数。
- FE 投票编辑器 + 详情投票卡（契约路由已在 check-contract-sync 登记，接入后删登记行）。

## 过程记录

- 审核放行以 SQL 按过审动作补状态（真实审批路径由单测 world.approve 覆盖）；
  mysql 客户端只在 mysql 容器内可用，backend-1 无该二进制（127 exit 教训）。
- 增量编译腐化一次（NoClassDefFoundError 239 错），clean test 定音全绿——混合 clean/incremental 轮次必须 clean。
