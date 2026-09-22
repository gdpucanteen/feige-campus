# Agent B W0 基线 (2026-09-21T22:05:17Z)
HEAD: 9389610e32742cd28a533eaf3e7e959d7bce6eb2
branch: codex/v2-foundation

## node scripts/v2/check-contract-sync.mjs
[check-contract-sync]   必发格到场：接闸 15 处、原生类型 5 处（不可能发 null）、自承可空而必发 0 处、判不了 56 处（判不了不算通过）、定位不到构造点 0 枚（这一枚今天没人判）
[check-contract-sync]   按声明体认可空的 helper 16 枚：boolField, decisionReason, domainOf, emitOrOmit, field, instant, integer, longField, mapState, parseCursor, requireAmount, requireBizType, requireKeyword, requireState, requireVerification, toView（必发格里由它们供值 0 处）
[check-contract-sync]   折算口径：服务端比对成功 2 处、页面 formatBps 认出 3 处其中比上契约 3 处、视图里内联折算 0 处（必须 0）、名字带倍率后缀而契约未声明 ×N 5 枚（判不了不算通过）
[check-contract-sync]   （另有 56 条"判不了"提示、0 条"登记不发但形状在场"提示、1 条折算提示，--list-emit 展开；三条都不计入通过）
[check-contract-sync] 通过：A 侧无断链，未登记差异 0；backend=OK、B2 无处理器 4 条（上限 4）

## node scripts/v2/check-schema-catalog.mjs
[check-schema-catalog] {"migrations":28,"tables":110,"catalogRows":109,"orphanTables":20,"orphanCeiling":20,"mainJavaFiles":576,"scanRoot":"server-v2","orphanKinds":{"冗余":4,"未实现":10,"ETL作废":4,"未接线":2},"tenantOwned":78,"global":27,"userOwned":3,"readModel":1,"appendOnly":18,"problems":0}
[check-schema-catalog] 孤儿表 20/20（分母：迁移建表 110 张 × 主代码 576 个 .java，扫描根 server-v2，已排除 target 与 src/test）：冗余 4 / 未实现 10 / ETL作废 4 / 未接线 2
[check-schema-catalog] 通过：全部表分类登记且租户约束成立

## node scripts/v2/check-v2-migrations.mjs
[check-v2-migrations] {"migrations":28,"rollbacks":28,"latest":"V28","ignoredMigrations":0,"ignoredRollbacks":0,"problems":0}
[check-v2-migrations] 通过：V1..V28 连续、回滚一对一、无游离散文行

## node scripts/v2/assert-v2-only.mjs
[assert-v2-only] mode=v2-tree files_scanned=1051 hits=0 exempted=7
[assert-v2-only] 通过
