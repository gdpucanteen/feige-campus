package com.feige.web.config;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.test.util.ReflectionTestUtils;

import javax.sql.DataSource;
import java.sql.Connection;
import java.sql.Statement;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class ShardingFlywayConfigCoverageTest {
    @Mock private DataSource dataSource;
    @Mock private Connection connection;
    @Mock private Statement statement;

    @Test
    void initCreatesHistoryTablesAndHandlesMissingMigrationResource() throws Exception {
        when(dataSource.getConnection()).thenReturn(connection);
        when(connection.getAutoCommit()).thenReturn(true);
        when(connection.getCatalog()).thenReturn("feige");
        when(connection.createStatement()).thenReturn(statement);
        ShardingFlywayConfig config = new ShardingFlywayConfig(dataSource);
        assertDoesNotThrow(config::init);
        verify(connection, atLeast(8)).createStatement();
        verify(statement, atLeast(8)).execute(anyString());
    }

    @Test
    void initDegradesWhenDatasourceUnavailable() throws Exception {
        when(dataSource.getConnection()).thenThrow(new IllegalStateException("database unavailable"));
        assertDoesNotThrow(() -> new ShardingFlywayConfig(dataSource).init());
    }

    @Test
    void sqlScriptParserExecutesProceduresAndRemainingStatements() throws Exception {
        when(connection.createStatement()).thenReturn(statement);
        String sql = "-- comment;\nCREATE TABLE t(id INT);\n"
                + "DELIMITER $$\nCREATE PROCEDURE p() BEGIN SELECT 1; END$$\nDELIMITER ;\n"
                + "INSERT INTO t VALUES (1);\n/* block; comment */\n";
        assertDoesNotThrow(() -> ReflectionTestUtils.invokeMethod(config(), "executeSqlScript", connection, sql));
        verify(statement, atLeast(2)).execute(anyString());
    }

    @Test
    void sqlScriptParserSwallowsStatementErrorsAndEmptyInput() throws Exception {
        when(connection.createStatement()).thenReturn(statement);
        doThrow(new IllegalStateException("already exists")).when(statement).execute(anyString());
        assertDoesNotThrow(() -> ReflectionTestUtils.invokeMethod(config(), "executeSqlScript", connection,
                "CREATE TABLE x(a INT); INSERT INTO x VALUES (1);"));
        assertDoesNotThrow(() -> ReflectionTestUtils.invokeMethod(config(), "executeSqlScript", connection, " ; -- only comments"));
    }

    private ShardingFlywayConfig config() {
        return new ShardingFlywayConfig(dataSource);
    }
}
