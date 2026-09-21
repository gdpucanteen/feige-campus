# migration-requests —— 迁移申请通道（Agent E 立于 2026-09-22）

依据：交付审查 §6.2 Agent E 文件冲突规则——**只有 Agent E 可以直接修改 V2 Flyway、
schema catalog、切换脚本和数据库运行手册**；其他执行单元需要 schema 变更时，
在本目录提交申请文件，不得直接编辑 `server-v2/**/db/migration/**`。

## 何时需要申请

- 需要新表 / 新列 / 新索引 / 新 catalog 登记（含把本轮移除的 20 张零读写方表随功能补回）。
- 需要变更既有列语义、约束、保留期、PII 登记。

## 申请文件格式

文件名：`<日期>-<agent>-<主题>.md`，例如 `2026-09-25-agent-d-activity-signup.md`。
内容必须包含：

```text
applicant: agent-<id>
tables / columns: <精确 DDL 意图，含分类(TENANT_OWNED/...)与租户列>
read-write-path: <哪个 Application Service / Repository 会读写它；没有读写路径的申请不受理>
rollback: <对应 U* 方案>
impact: <对既有环境的影响与重建/升级策略>
why-now: <对应哪个 Task / 审查条款>
```

## 处理流程

1. 数据库侧（Agent E）复核后在同文件追加裁定（补 V29+ 迁移对 / 驳回 / 需补充信息）。
2. 裁定通过后由 Agent E 落迁移 + rollback + catalog 三件套，并跑
   `check-schema-catalog` / `check-v2-migrations` / `V2SchemaInstallIT` /
   `V2MigrationRehearsalIT` 全套门禁。
3. 申请被受理不等于功能交付：表只随读写路径一起上线，禁止"先建表后接线"重演
   （本轮 20 张孤儿表的教训，见 HANDOFF §79）。
