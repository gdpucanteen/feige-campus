package com.feige.v2.web.rest;

/**
 * 切换判据用的迁移事实（只读）。
 *
 * <p>刻意做成一个端口而不是直接依赖 actuator：交付层里所有"读外部事实"的控制器
 * 都需要在没起进程的情况下被证明会 fail-closed。留一个接缝，实现见
 * {@code com.feige.v2.web.config.FlywayEndpointMigrationStatusSource}。
 */
public interface MigrationStatusSource {

    MigrationStatus snapshot();

    /**
     * @param available         false 表示"这次拿不到可信事实"，此时三个业务字段无意义
     * @param currentVersion    已应用且成功的最高 installedRank 对应版本（available=true 时非空）
     * @param migrationsApplied 已应用且成功的条数；失败行不计数，见实现里的说明
     * @param failed            存在失败记录 —— 必须人工修复后重跑，禁止跳版本
     * @param reason            available=false 时的原因码，不含连接串等明细
     */
    record MigrationStatus(boolean available, String currentVersion, int migrationsApplied,
                           boolean failed, String reason) {

        public static MigrationStatus available(String currentVersion, int migrationsApplied, boolean failed) {
            return new MigrationStatus(true, currentVersion, migrationsApplied, failed, null);
        }

        public static MigrationStatus unavailable(String reason) {
            return new MigrationStatus(false, null, 0, false, reason);
        }
    }
}
