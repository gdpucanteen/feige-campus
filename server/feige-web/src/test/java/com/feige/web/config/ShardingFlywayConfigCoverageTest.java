package com.feige.web.config;

import org.junit.jupiter.api.Test;
import org.mockito.Mock;
import org.mockito.MockitoAnnotations;

import javax.sql.DataSource;
import java.lang.reflect.Method;
import java.sql.Connection;
import java.sql.Statement;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/**
 * ShardingFlywayConfig：脚本缺失跳过/连接异常降级 + executeSqlScript 解析（DELIMITER/注释/失败跳过）全分支
 */
class ShardingFlywayConfigCoverageTest {

    @Mock private DataSource dataSource;
    @Mock private Connection connection;
    @Mock private Statement statement;

    private ShardingFlywayConfig config() throws Exception {
        MockitoAnnotations.openMocks(this);
        when(dataSource.getConnection()).thenReturn(connection);
        when(connection.getAutoCommit()).thenReturn(true);
        when(connection.getCatalog()).thenReturn("feige");
        when(connection.createStatement()).thenReturn(statement);
        return new ShardingFlywayConfig(dataSource);
    }

    @Test
    void init_scriptMissing_andConnectionFailure() throws Exception {
        // 脚本不在 classpath → 跳过 DDL，仅建 history 表
        ShardingFlywayConfig cfg = config();
        cfg.init();
        verify(statement, atLeast(8)).execute(contains("flyway_schema_history"));

        // 连接失败 → 吞
        when(dataSource.getConnection()).thenThrow(new RuntimeException("db down"));
        new ShardingFlywayConfig(dataSource).init();
    }

    @Test
    void executeSqlScript_delimiterCommentsAndFailures() throws Exception {
        ShardingFlywayConfig cfg = config();
        Method m = ShardingFlywayConfig.class.getDeclaredMethod("executeSqlScript", Connection.class, String.class);
        m.setAccessible(true);

        String sql = "CREATE TABLE t1 (id INT);\n"
                + "DELIMITER $$\n"
                + "CREATE PROCEDURE p1() BEGIN SELECT 1; END\n"
                + "$$\n"
                + "DELIMITER ;\n"
                + "-- comment line\n"
                + "/* block comment */\n"
                + "CREATE TABLE t2 (id INT);\n"
                + "   \n"
                + "CREATE TABLE t3 (id INT);";
        doThrow(new RuntimeException("exists")).when(statement).execute(eq("CREATE PROCEDURE p1() BEGIN SELECT 1; END"));
        doThrow(new RuntimeException("exists")).when(statement).execute(eq("CREATE TABLE t2 (id INT)"));
        m.invoke(cfg, connection, sql);
        verify(statement).execute("CREATE TABLE t1 (id INT)");
        verify(statement).execute("CREATE TABLE t3 (id INT)");
        // 空语句/注释不执行
        verify(statement, never()).execute("");
        verify(statement, never()).execute("-- comment line");
    }
}
