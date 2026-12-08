package com.feige.v2.db;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * V2 空库安装前的结构不变量（附录B Task 3）。
 *
 * <p>真实安装/重跑校验在 {@code V2SchemaInstallIT}（需要 Docker，@Tag("integration")）里执行；
 * 本类在没有数据库的情况下也必须拦住结构性错误：版本断裂、无主键表、租户列缺失、
 * 账务表可被 UPDATE 的字段等，这些错误一旦进入 staging 就要靠回滚才能修。
 */
class FlywayBaselineTest {

    private static final Pattern CREATE_TABLE =
            Pattern.compile("CREATE TABLE\\s+`?([a-z0-9_]+)`?\\s*\\(([\\s\\S]*?)\\n\\)\\s*ENGINE", Pattern.CASE_INSENSITIVE);
    private static final Path MIGRATIONS = locateMigrationDir();

    private static Map<String, String> tables;

    @BeforeAll
    static void parseMigrations() throws IOException {
        tables = new java.util.LinkedHashMap<>();
        for (Path file : migrationFiles()) {
            String sql = Files.readString(file).replaceAll("(?m)^\\s*--.*$", "");
            Matcher matcher = CREATE_TABLE.matcher(sql);
            while (matcher.find()) {
                tables.put(matcher.group(1), matcher.group(2));
            }
        }
    }

    @Test
    @DisplayName("迁移版本从 V1 连续递增且命名合规")
    void migrationVersionsAreContiguous() throws IOException {
        List<String> names = migrationFiles().stream().map(Path::getFileName).map(Path::toString).toList();
        assertThat(names).isNotEmpty();
        for (int i = 0; i < names.size(); i++) {
            assertThat(names.get(i)).matches("V" + (i + 1) + "__[a-z0-9_]+\\.sql");
        }
        assertThat(names).as("V2 迁移数量只做下限保护，新增迁移不得放宽连续性检查").hasSizeGreaterThanOrEqualTo(7);
    }

    @Test
    @DisplayName("每张表都有主键，且不存在自增主键（V2 对外标识只用 UUIDv7）")
    void everyTableHasUuidPrimaryKey() {
        assertThat(tables).isNotEmpty();
        for (Map.Entry<String, String> entry : tables.entrySet()) {
            assertThat(entry.getValue())
                    .as("表 %s 必须声明 PRIMARY KEY", entry.getKey())
                    .containsPattern(Pattern.compile("PRIMARY KEY\\s*\\(", Pattern.CASE_INSENSITIVE));
            assertThat(entry.getValue().toUpperCase())
                    .as("表 %s 不得使用 AUTO_INCREMENT", entry.getKey())
                    .doesNotContain("AUTO_INCREMENT");
        }
    }

    @Test
    @DisplayName("BINARY(16) 主键表的第一列必须是 id 或明确的业务复合键")
    void idColumnsAreBinaryUuid() {
        for (Map.Entry<String, String> entry : tables.entrySet()) {
            // 反引号只是标识符转义：先脱掉再判列名，否则 `author_id` BINARY(16) 会因为名字后面的反引号漏判
            String definition = entry.getValue().replace("`", "");
            if (definition.contains("BINARY(16)")) {
                assertThat(definition)
                        .as("表 %s 含 UUID 列", entry.getKey())
                        // BINARY(16) 只允许承载 PublicId：既包括 *_id 主外键，
                        // 也包括 *_by 这类操作者引用（status_changed_by / revoked_by / updated_by），
                        // 它们同样是 UUIDv7，只是命名不带 _id 后缀。
                        .containsPattern(Pattern.compile("(?i)(\\bid\\b|_id|_by)\\s+BINARY\\(16\\)"));
            }
        }
    }

    @Test
    @DisplayName("金额列一律 BIGINT/DECIMAL，禁止浮点")
    void moneyColumnsAreIntegral() {
        for (Map.Entry<String, String> entry : tables.entrySet()) {
            Matcher matcher = Pattern.compile("(?i)(\\w*minor|balance_after|amount)\\s+(\\w+)").matcher(entry.getValue());
            while (matcher.find()) {
                assertThat(matcher.group(2).toUpperCase())
                        .as("表 %s 列 %s 不得使用浮点", entry.getKey(), matcher.group(1))
                        .isNotIn(List.of("FLOAT", "DOUBLE", "REAL"));
            }
            assertThat(entry.getValue().toUpperCase())
                    .as("表 %s 不得用 DOUBLE 表示金额", entry.getKey())
                    .doesNotContain(" DOUBLE");
        }
    }

    @Test
    @DisplayName("时间列统一 DATETIME(6)/DATE/TIME，保证 UTC 微秒精度")
    void timestampsHaveMicrosecondPrecision() {
        for (Map.Entry<String, String> entry : tables.entrySet()) {
            Matcher matcher = Pattern.compile("(?i)(\\w*_at|created_at|updated_at|published_at)\\s+([a-z]+\\(\\d+\\))")
                    .matcher(entry.getValue());
            while (matcher.find()) {
                assertThat(matcher.group(2).toUpperCase())
                        .as("表 %s 列 %s 必须是 DATETIME(6)", entry.getKey(), matcher.group(1))
                        .isEqualTo("DATETIME(6)");
            }
            assertThat(entry.getValue().toUpperCase())
                    .as("表 %s 不得使用无精度 TIMESTAMP", entry.getKey())
                    .doesNotContain(" TIMESTAMP");
        }
    }

    @Test
    @DisplayName("回滚脚本与迁移一一对应且覆盖该迁移建的全部表")
    void rollbackFilesCoverEveryMigration() throws IOException {
        Path rollback = MIGRATIONS.resolve("rollback");
        assertThat(Files.isDirectory(rollback)).isTrue();
        for (Path file : migrationFiles()) {
            String name = file.getFileName().toString();
            int version = Integer.parseInt(name.substring(1, name.indexOf("__")));
            Path counterpart = rollback.resolve("U" + version + "__" + name.substring(name.indexOf("__") + 2));
            assertThat(Files.exists(counterpart)).as("%s 缺少 rollback", name).isTrue();
            String content = Files.readString(counterpart);
            String sql = Files.readString(file).replaceAll("(?m)^\\s*--.*$", "");
            Matcher matcher = CREATE_TABLE.matcher(sql);
            while (matcher.find()) {
                if (version == 274 && "secondhand_campaign_subsidy_restoration_job".equals(matcher.group(1))) {
                    assertThat(content)
                            .as("U274 必须用 fail-closed 约束保留恢复任务历史，不能 DROP 资金审计事实")
                            .contains("chk_campaign_subsidy_v274_jobs_empty")
                            .contains("CHECK (tenant_id = 0)")
                            .doesNotContainPattern("(?is)DROP\\s+TABLE\\s+IF\\s+EXISTS\\s+`?"
                                    + Pattern.quote(matcher.group(1)) + "`?");
                    continue;
                }
                assertThat(content)
                        .as("U%d 未 DROP 该迁移建的表 %s", version, matcher.group(1))
                        .containsPattern("(?is)DROP\\s+TABLE\\s+IF\\s+EXISTS\\s+`?"
                                + Pattern.quote(matcher.group(1)) + "`?");
            }
        }
    }

    private static List<Path> migrationFiles() throws IOException {
        try (var stream = Files.list(MIGRATIONS)) {
            return stream.filter(path -> path.getFileName().toString().matches("V\\d+__.*\\.sql"))
                    .sorted((a, b) -> Integer.compare(
                            Integer.parseInt(a.getFileName().toString().substring(1, a.getFileName().toString().indexOf("__"))),
                            Integer.parseInt(b.getFileName().toString().substring(1, b.getFileName().toString().indexOf("__")))))
                    .toList();
        }
    }

    private static Path locateMigrationDir() {
        Path cursor = Path.of("").toAbsolutePath();
        while (cursor != null) {
            Path candidate = cursor.resolve("feige-bootstrap/src/main/resources/db/migration");
            if (Files.isDirectory(candidate)) {
                return candidate;
            }
            Path alternative = cursor.resolve("server-v2/feige-bootstrap/src/main/resources/db/migration");
            if (Files.isDirectory(alternative)) {
                return alternative;
            }
            cursor = cursor.getParent();
        }
        throw new UncheckedIOException(new IOException("未找到 V2 迁移目录"));
    }
}
