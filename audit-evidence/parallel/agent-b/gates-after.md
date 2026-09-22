# Agent B 改动后门禁复验 (2026-09-21T23:11:27Z)
HEAD: 8880e73c8ed55adc7b111e6272144daaa9af60e4

## node scripts/v2/check-contract-sync.mjs
[check-contract-sync]   折算口径：服务端比对成功 2 处、页面 formatBps 认出 3 处其中比上契约 3 处、视图里内联折算 0 处（必须 0）、名字带倍率后缀而契约未声明 ×N 5 枚（判不了不算通过）
[check-contract-sync]   （另有 63 条"判不了"提示、0 条"登记不发但形状在场"提示、1 条折算提示，--list-emit 展开；三条都不计入通过）
[check-contract-sync] 通过：A 侧无断链，未登记差异 0；backend=OK、B2 无处理器 0 条（上限 0）

## node scripts/v2/check-schema-catalog.mjs
[check-schema-catalog] {"migrations":28,"tables":90,"catalogRows":89,"orphanTables":0,"orphanCeiling":0,"mainJavaFiles":609,"scanRoot":"server-v2","tenantOwned":64,"global":21,"userOwned":3,"readModel":1,"appendOnly":10,"problems":0}
[check-schema-catalog] 孤儿表 0/0（分母：迁移建表 90 张 × 主代码 609 个 .java，扫描根 server-v2，已排除 target 与 src/test）
[check-schema-catalog] 通过：全部表分类登记且租户约束成立

## node scripts/v2/check-v2-migrations.mjs
[check-v2-migrations] {"migrations":28,"rollbacks":28,"latest":"V28","ignoredMigrations":0,"ignoredRollbacks":0,"problems":0}
[check-v2-migrations] 通过：V1..V28 连续、回滚一对一、无游离散文行

## node scripts/v2/check-ledger-intact.mjs
[33m  本轮未生效：EXECUTION-STATUS.md 的 R3（基线 HEAD 里一个 "### N.M" 都没有）[0m
[33m           ——别把这句读成"那几条也绿了"；它只是说明基线里没有可对账的形状。[0m
[32m  ✓ 判据成立：判了 2 个文件，上膛的 R0/R1/R2 都没说"少了"（内容改动它不管，那是 review 的事）[0m

## node scripts/v2/assert-v2-only.mjs
  V1_ROUTE: 1
  ✗ V1_ROUTE server-v2/feige-infrastructure/src/test/java/com/feige/v2/infrastructure/ai/HttpAiGatewayAdapterTest.java:35  server.createContext("/v1/chat/completions", exchange -> {
[assert-v2-only] 失败：V2 交付面被污染，禁止合并
