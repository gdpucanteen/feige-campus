package com.feige.v2.db;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

import com.feige.v2.infrastructure.db.JooqRateLimitStore;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * {@code rate_limit_bucket} 列集复核：仓储用的列必须与 V2 迁移 DDL 原文一致。
 * 仓储单测只验语句形状，列名漂移（改列忘了改仓储）要在这里被拦下。
 */
class RateLimitBucketSchemaTest {

    private static final String MIGRATION = "/db/migration/V2__v2_money_and_audit.sql";

    @Test
    @DisplayName("JooqRateLimitStore 声明的列与 DDL 列一一对应（含列序）")
    void storeColumnsMatchDdl() {
        List<String> ddlColumns = columnsOf("rate_limit_bucket");

        assertThat(ddlColumns).containsExactlyElementsOf(JooqRateLimitStore.COLUMN_NAMES);
    }

    @Test
    @DisplayName("uk_bucket 唯一键就是仓储的查重维度：(scope, principal_hash)")
    void uniqueKeyMatchesLookupDimension() {
        String ddl = migrationDdl();
        String block = blockOf(ddl, "rate_limit_bucket");

        assertThat(block).contains("UNIQUE KEY uk_bucket (scope, principal_hash)");
    }

    private static String migrationDdl() {
        try (var stream = RateLimitBucketSchemaTest.class.getResourceAsStream(MIGRATION)) {
            if (stream == null) {
                throw new IllegalStateException("找不到迁移脚本 " + MIGRATION);
            }
            return new String(stream.readAllBytes(), StandardCharsets.UTF_8);
        } catch (IOException ex) {
            throw new UncheckedIOException(ex);
        }
    }

    private static String blockOf(String ddl, String tableName) {
        String marker = "CREATE TABLE " + tableName + " (";
        int start = ddl.indexOf(marker);
        if (start < 0) {
            throw new IllegalStateException("DDL 中没有 " + marker);
        }
        int end = ddl.indexOf(") ENGINE", start);
        return ddl.substring(start, end);
    }

    /** 从建表块提取列名：跳过约束行（PRIMARY/UNIQUE/KEY/CONSTRAINT/索引定义）。 */
    private static List<String> columnsOf(String tableName) {
        List<String> columns = new ArrayList<>();
        for (String rawLine : blockOf(migrationDdl(), tableName).split("\n")) {
            String line = rawLine.strip().toLowerCase(Locale.ROOT);
            if (line.isEmpty() || line.startsWith("--") || line.startsWith("create table")) {
                continue;
            }
            String first = line.split("[\\s(]")[0];
            if (first.equals("primary") || first.equals("unique") || first.equals("key")
                    || first.equals("constraint")) {
                continue;
            }
            columns.add(first.replaceAll(",$", ""));
        }
        return columns;
    }
}
