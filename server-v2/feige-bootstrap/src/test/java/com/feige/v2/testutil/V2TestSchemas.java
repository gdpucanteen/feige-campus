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

    /**
     * 事务回滚类 IT 的 DSLContext：与生产唯一出处
     * {@code V2JooqTransactionConfiguration#jooqTransactionProvider} 逐字同构
     * （{@code ThreadLocalTransactionProvider} 包 {@code DataSourceConnectionProvider}）。
     *
     * <p><b>为什么不能图省事写 {@code DSL.using(dataSource, SQLDialect.MYSQL)}</b>：真容器实测四种装配，
     * 判据是"工作单元里插一行再抛 {@code OPTIMISTIC_LOCK_CONFLICT}，然后从<b>另一条</b>连接数这一行"
     * （0 = 真回滚，1 = 边界是空的）：
     * <ul>
     *   <li>非池化 + {@code DSL.using(dataSource, dialect)} ⇒ 剩 1 行（不回滚）</li>
     *   <li>池化(Hikari, READ COMMITTED) + {@code DSL.using(pooled, dialect)} ⇒ 剩 1 行（<b>池化不买账</b>）</li>
     *   <li>非池化 + 本方法 ⇒ 剩 0 行；池化 + 本方法 ⇒ 剩 0 行</li>
     * </ul>
     * 也就是说 {@link #pooledDataSource} 那句"事务回滚类 IT 一律用本方法 + ThreadLocalTransactionProvider
     * 组装"里，后半截才是有牙的那一件；只配了池化的 IT，它所有"要么全成要么全无"的断言都在空转。
     */
    public static org.jooq.DSLContext transactionalDsl(DataSource dataSource) {
        return org.jooq.impl.DSL.using(new org.jooq.impl.DefaultConfiguration()
                .set(org.jooq.SQLDialect.MYSQL)
                .set(new org.jooq.impl.ThreadLocalTransactionProvider(
                        new org.jooq.impl.DataSourceConnectionProvider(dataSource))));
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
