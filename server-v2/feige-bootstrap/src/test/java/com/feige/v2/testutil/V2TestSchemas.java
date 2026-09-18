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
