# W2-4 跑腿单 rider_income_minor / paid_at 真库链路（V25，2026-09-21 工程师 W2）

## 缺陷（P0，跑腿单整条读写在真 MySQL 上是死的）
`errand_order.rider_income_minor` 在 V1 建表时是 `BIGINT NOT NULL DEFAULT 0`（V1__v2_baseline.sql:430），
后续迁移未改；而领域契约是**可空**："NULL=收益尚未固化"，
`ErrandOrder.checkInvariants` 要求 `riderEarning != null ⇒ orderState == COMPLETED` 且完成态必须为正。
两侧对上真库同时坏两头：
- 写：`JooqErrandOrderRepository.insert(:164)` / `compareAndSet(:199)` 对未固化收益绑 NULL
  → MySQL 8.4 默认 `STRICT_TRANS_TABLES` 下 **ERROR 1048 (23000) Column 'rider_income_minor' cannot be null**；
- 读：`minor(:368)` 只把 NULL 折成 riderEarning=null，非 NULL（含列默认值 0）一律折成 Money 事实
  → `checkInvariants` 抛"只有完成订单可以固化骑手收益"，任何非完成态行读不回来
    （findById / findByOrderNo / findPageByParty / 四个超时扫描全部命中）。

## 实测证据（不是推断）
1. 现状核实：`docker exec feige-v2-dev-mysql mysql -e "select @@sql_mode"` → 含 STRICT_TRANS_TABLES；
   `show create table feige_campus_v2.errand_order` → `rider_income_minor bigint NOT NULL DEFAULT '0'`。
2. 错误码核实：在开发库临时 schema 里复制该列约束插 NULL →
   `ERROR 1048 (23000): Column 'rider_income_minor' cannot be null`；改 NULLable 后同一语句成功、
   `UPDATE ... SET NULL WHERE =0` 生效；实验后 `drop database` 清理干净。
   现状核实命令：`show create table feige_campus_v2.errand_order`。
3. `CommercePartyPagingCursorIT.errandPartyPagingWalksCursorWithoutDupOrLoss` 自 2026-09-20 起 @Disabled，
   文案点名的阻断根因就是这一列（V21 已解除它前半段的 1054 缺列问题）。

## 修法
V25__errand_rider_income_nullable.sql（+ rollback/U25）：
- `MODIFY COLUMN rider_income_minor BIGINT NULL`，注释改写成领域的"NULL=未固化"口径；
- 回填 `order_state <> 'COMPLETED' AND rider_income_minor = 0 → NULL`：那个 0 从来不是"0 元收益"，
  是列默认值替没发生的事实填的数。
- **完成态的 0 值不回填**：领域要求完成态收益必须为正，0 是坏数据而不是"未固化"，
  一起洗成 NULL 等于用迁移掩盖一条资金异常——留着让读路径继续报警。

## 验证（隔离 worktree + 真 MySQL 8.4 容器）
- 改前（V25 撤出 src **与 target/classes**）：`CommercePartyPagingCursorIT` **3 errors**，
  全部 `1048 Column cannot be null`。（第一次变异检验假绿：只挪了 src，Flyway 从 classpath 读到了
  target/classes 里的旧副本——变异检验必须自证加载的是被变异构件。）
- 改后：`Tests run: 4, Failures: 0, Errors: 0, Skipped: 0`，其中 @Disabled 的翻页用例已解除挂起。
- 夹具同步收紧：非完成态行的 `rider_income_minor` 改绑 NULL（与聚合语义对齐）。
- 同一 IT 新增 `paidAtColumnDrivesTimeoutScanAndTimeline`（W2-4 后半项）：钉住
  `findPaidUnacceptedBefore` 的 `paid_at <= cutoff` **闭区间**边界（边界行与早一头入选、晚一头不入选）、`paid_at IS NULL` 与"已有骑手"
  两类行不得进超时扫描、DATETIME(6)/UTC 微秒往返、以及 `dueTimeouts` **跨租户**这一设计事实
  （该方法刻意不收 tenantId，扫描器就是全局的）。该列由 V21 才建，此前无列可依。
