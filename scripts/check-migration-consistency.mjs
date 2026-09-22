#!/usr/bin/env node
/**
 * 【已退役 2026-09-23】本门禁只扫 V1 的 Flyway 链（server/feige-web/src/main/resources/db/migration）。
 *
 * 维护者已拍板删除 V1（server/ 目录已从工作树整体删除，历史归档在标签 v1-final-archive），
 * V1 Flyway 不复存在，本脚本没有可校验的对象了。V2 的迁移门禁由
 * `scripts/v2/check-v2-migrations.mjs` 承担且更严格（版本连续无重复 + 每条 V 一对一回滚 +
 * 迁移脚本注释纪律），扫描目录为 server-v2/feige-bootstrap/src/main/resources/db/migration。
 *
 * 脚本本体保留（不删除）：package.json 的 `check:migrations`、AGENTS.md 与
 * docs/operations/DATABASE-MIGRATIONS.md 等处仍引用本路径；保留一个"打说明 + exit 0"的壳，
 * 老调用方不炸，也不会给出"看起来通过其实什么都没看"的假读数。
 * 历史（V1 侧的版本连续/最新回滚/PayRecord V28/V31 断言等全部逻辑）见本文件在
 * 标签 v1-final-archive 下的版本。
 */

console.log('[check-migration-consistency] V1 已下线：server/ 已整体删除（历史归档见标签 v1-final-archive），本门禁退役。')
console.log('[check-migration-consistency] V2 迁移校验由 scripts/v2/check-v2-migrations.mjs 承担（版本连续 + 一对一回滚 + 注释纪律）。')
process.exit(0)
