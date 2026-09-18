# ADR-002 V2 独立数据库与一次性 ETL 切换

- 状态：Accepted
- 日期：2026-09-18
- 决策者：架构负责人、DBA、SRE、安全/合规
- 关联：主执行文档 §0A、附录 A §7、附录 B Task 3 / Task 14 / Task 16

## 背景

V1 的租户隔离依赖 MyBatis-Plus 拦截器 + 静态表名清单（`IGNORE_TABLES`、`CAMEL_CASE_TENANT_TABLES`）。
实测：127 个实体里只有 50 个带 `school_id`，34 张表在全部 Flyway 迁移中查不到 `CREATE TABLE`，
34 个实体全仓零引用（死实体）。也就是说"清单是否完整"本身无法自证，新增表漏配就会造成跨校语义错误。
在同一套 schema 上继续叠加 V2 核心模型，会把这种不可证明的状态带进新链路。

## 决策

1. V2 使用全新库 `feige_campus_v2`，从零安装，独立 Flyway history（V1~V7，见
   `server-v2/feige-bootstrap/src/main/resources/db/migration`）。旧库不复制迁移文件、不做在线依赖。
2. 表分类必须显式登记在 `schema_catalog`：`TENANT_OWNED`（`tenant_id NOT NULL`）、`USER_OWNED`、
   `GLOBAL`（tenant_id 只允许可空 + 写明原因）、`CROSS_TENANT_READ_MODEL`。
   由 `scripts/v2/check-schema-catalog.mjs` 静态解析迁移并在 CI 阻断违规（当前 90 表 / 89 登记 / 0 违规）。
3. 主数据访问从 MyBatis-Plus 切换为 jOOQ Repository adapter：SQL 显式、无隐式租户拼接、
   可被测试直接断言；跨租户收窄由 `TenantContext` 在应用层显式传入，不再依赖拦截器魔法。
4. 历史数据只允许一次性 ETL 导入：`historical_id_map` 记录 `source_system/source_type/source_id -> v2_id`
   与逐行 checksum，仅供审计与争议核验；在线业务禁止查询该表，禁止因历史 ID 形态产生运行期分支。
5. 不做 dual-read / dual-write / 兼容视图 / 跨库业务查询。切换 = 停写 → 冻结快照 → 全量 ETL →
   校验（行数、主键映射、金额汇总、账本平衡、状态分布、PII 脱敏、孤儿、索引、外键）→ V2 单切。
6. 生产不回滚到 V1。发布失败只能恢复"经账本校验的 V2 快照" + 事件补偿 + 反向分录；
   资金、认证、审计事实一律不删除、不覆盖。

## 后果

- 正面：租户分类成为可静态验证的元数据，新表漏配在合并前就会失败；ETL 是一次性可重跑的工程动作，
  不需要长期维护双写补偿逻辑。
- 负面：需要一次真实停机窗口；切换前发现的缺陷必须在 V2 修，不能现网热修；导入差异必须逐条有结论。
- 风险：ETL 校验不充分会造成带病切换。约束是任一 `import_variance` 处于 `BLOCKING` 即禁止开写。

## 拒绝的替代方案

- 旧库原地改造：无法证明"旧字段不形成运行期分支"，且回滚风险最高。
- ShardingSphere 双写过渡：把租户正确性押在中间件配置上，与决策 2 的可证明性目标相反。
- 保留 `/v1` 兼容读路径兜底：直接违背 0A 节硬门禁，会形成永久双轨。
