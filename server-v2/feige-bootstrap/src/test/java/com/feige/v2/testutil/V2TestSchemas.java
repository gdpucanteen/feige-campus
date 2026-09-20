package com.feige.v2.testutil;

import javax.sql.DataSource;

import org.flywaydb.core.Flyway;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.containers.MySQLContainer;

/**
 * 集成测试共用的 MySQL 容器与迁移装载。
 *
 * <p>容器参数必须与 {@code V2SchemaInstallIT} 一致（utf8mb4 + 服务端 UTC），
 * 否则"测试通过"依赖的是一个和生产不同的数据库会话时区，时间列的比较就成了假证据。
 */
public final class V2TestSchemas {

    private V2TestSchemas() {
    }

    public static MySQLContainer<?> mysql() {
        return new MySQLContainer<>("mysql:8.4")
                .withDatabaseName("feige_campus_v2")
                .withUsername("feige")
                .withPassword("feige")
                .withCommand("--character-set-server=utf8mb4", "--default-time-zone=+00:00");
    }

    public static DriverManagerDataSource dataSource(MySQLContainer<?> container) {
        DriverManagerDataSource dataSource = new DriverManagerDataSource();
        dataSource.setDriverClassName("com.mysql.cj.jdbc.Driver");
        dataSource.setUrl(container.getJdbcUrl());
        dataSource.setUsername(container.getUsername());
        dataSource.setPassword(container.getPassword());
        return dataSource;
    }

    /**
     * 事务语义 IT 用的池化 DataSource：READ COMMITTED + Hikari。
     *
     * <p>为什么要池化：{@link #dataSource} 的非池化实现每条语句各拿一个连接——
     * 发号器 {@code LAST_INSERT_ID} 这类<b>会话级</b>语义直接失灵（commerce IT 实测
     * "发号器未返回序号"），嵌套工作单元也会把共享连接关掉（money IT 实测）。
     * 事务回滚类 IT 一律用本方法 + {@code ThreadLocalTransactionProvider} 组装。
     */
    public static javax.sql.DataSource pooledDataSource(MySQLContainer<?> container) {
        com.zaxxer.hikari.HikariConfig poolConfig = new com.zaxxer.hikari.HikariConfig();
        poolConfig.setJdbcUrl(container.getJdbcUrl());
        poolConfig.setUsername(container.getUsername());
        poolConfig.setPassword(container.getPassword());
        poolConfig.setTransactionIsolation("TRANSACTION_READ_COMMITTED");
        poolConfig.setMaximumPoolSize(4);
        return new com.zaxxer.hikari.HikariDataSource(poolConfig);
    }

    /** 安装全部 V*.* 迁移；返回实际执行条数，调用方可以据此断言"迁移真的跑了"。 */
    public static int migrate(DataSource dataSource) {
        return (int) Flyway.configure()
                .dataSource(dataSource)
                .locations("classpath:db/migration")
                .table("flyway_schema_history")
                .validateOnMigrate(true)
                .load()
                .migrate()
                .migrationsExecuted;
    }
}
