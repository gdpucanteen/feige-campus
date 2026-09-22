package com.feige.web.config;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.MybatisSqlSessionFactoryBuilder;
import com.baomidou.mybatisplus.core.config.GlobalConfig;
import com.baomidou.mybatisplus.core.toolkit.GlobalConfigUtils;
import com.feige.service.domain.content.mapper.ContentMapper;
import com.feige.service.domain.content.mapper.PlateMapper;
import org.apache.ibatis.datasource.unpooled.UnpooledDataSource;
import org.apache.ibatis.mapping.Environment;
import org.apache.ibatis.session.SqlSession;
import org.apache.ibatis.session.SqlSessionFactory;
import org.apache.ibatis.transaction.jdbc.JdbcTransactionFactory;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import javax.sql.DataSource;
import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.Statement;

import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 租户列名注入 vs 真实 schema 对账（真库门）。
 *
 * <p>WHY 这条门只能跑在真 MySQL 上：既有的 @SpringBootTest "集成测试" 用的是 H2 +
 * test-schema.sql，而那份 schema 连 bbs_content 都不建，所以"拦截器注入了一个库里不存在
 * 的列名"这类缺陷在 H2 面是结构性不可见的（见 audit-evidence/full-sweep-2026-09-21）。
 *
 * <p>运行条件：FEIGE_REALDB_URL / FEIGE_REALDB_USER / FEIGE_REALDB_PASSWORD 三者齐备，
 * 且该库已由 Flyway V1..V6x 建好。CI 默认跳过。
 */
@Tag("integration")
class TenantColumnInjectionRealDbTest {

    private static DataSource dataSource() {
        String url = System.getenv("FEIGE_REALDB_URL");
        String user = System.getenv("FEIGE_REALDB_USER");
        String password = System.getenv("FEIGE_REALDB_PASSWORD");
        Assumptions.assumeTrue(url != null && !url.isBlank(), "未提供 FEIGE_REALDB_URL，跳过真库对账");
        UnpooledDataSource ds = new UnpooledDataSource();
        ds.setDriver("com.mysql.cj.jdbc.Driver");
        ds.setUrl(url);
        ds.setUsername(user);
        ds.setPassword(password == null ? "" : password);
        return ds;
    }

    /** 读真实 schema 中该表的租户列（school_id / schoolId 任一存在即返回其名字）。 */
    private static String actualTenantColumn(DataSource ds, String table) throws Exception {
        try (Connection c = ds.getConnection();
             Statement st = c.createStatement()) {
            ResultSet rs = st.executeQuery(
                "SELECT COLUMN_NAME FROM information_schema.COLUMNS"
                    + " WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = '" + table + "'"
                    + "   AND COLUMN_NAME IN ('school_id','schoolId') ORDER BY COLUMN_NAME");
            String found = null;
            while (rs.next()) {
                String col = rs.getString(1);
                found = (found == null) ? col : found + "," + col;
            }
            return found;
        }
    }

    private static SqlSessionFactory build(DataSource ds) {
        MybatisConfiguration conf = new MybatisConfiguration();
        Environment env = new Environment("realdb", new JdbcTransactionFactory(), ds);
        conf.setEnvironment(env);
        conf.setMapUnderscoreToCamelCase(true);
        conf.addInterceptor(new MybatisPlusConfig().mybatisPlusInterceptor());
        conf.addMapper(ContentMapper.class);
        conf.addMapper(PlateMapper.class);
        GlobalConfig global = GlobalConfigUtils.getGlobalConfig(conf);
        global.setDbConfig(new GlobalConfig.DbConfig());
        GlobalConfigUtils.setGlobalConfig(conf, global);
        return new MybatisSqlSessionFactoryBuilder().build(conf);
    }

    @Test
    @DisplayName("注入的租户列名必须与真实 schema 一致：不一致即整模块 1054")
    void injectedTenantColumnExistsInRealSchema() throws Exception {
        DataSource ds = dataSource();
        for (String table : new String[] {"bbs_content", "bbs_plate"}) {
            String actual = actualTenantColumn(ds, table);
            assertNotNull(actual, table + " 在真库里没有 school_id 也没有 schoolId — 名单归属需重定");
            String injected = MybatisPlusConfig.tenantColumnFor(table);
            assertTrue(actual.contains(injected),
                () -> table + ": 拦截器注入 " + injected + "，但真实列是 " + actual
                    + " ⇒ 该表每一条 SQL 都会 1054");
        }
    }

    @Test
    @DisplayName("真库上跑 BaseMapper.selectList：内容表与板块表都必须查得动")
    void baseMapperSelectSucceedsOnRealSchema() {
        DataSource ds = dataSource();
        SqlSessionFactory factory = build(ds);
        try (SqlSession session = factory.openSession()) {
            session.getMapper(ContentMapper.class).selectList(null);
            session.getMapper(PlateMapper.class).selectList(null);
        }
    }
}
