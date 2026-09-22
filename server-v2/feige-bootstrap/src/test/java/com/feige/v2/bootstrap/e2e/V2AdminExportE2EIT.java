package com.feige.v2.bootstrap.e2e;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Map;

import com.feige.v2.infrastructure.db.UuidBytes;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/**
 * 管理端<b>导出</b>的真进程竖切片（{@code POST /api/v2/admin/exports}）。
 *
 * <p>这条路由此前只有 MockMvc 证据，而 MockMvc 恰恰把缺陷藏住了：台架里
 * {@code adminQueries.createExportJob(...)} 是 Mockito 替身，随便收什么 subjectType 都返回预造任务，
 * 于是"契约取值原样当成读模型主体"这件事在交付层永远看不见——真跑起来九个契约取值<b>全部 400</b>
 * （登记在 {@code capability.ts} 里就是那条"零交集"）。台账 §54 把这层翻译补上之后，
 * 本类是它唯一的真进程判据：路由、词表翻译、PII 列核对、任务落库、审计留痕，一次走通。
 *
 * <p>每个用例独占一所学校：{@code row_count} 断的是<b>精确值</b>，而 A/B 两校被整个 E2E 共用，
 * 账号数随别的用例涨跌（用 {@code >=2} 就是把断言写空）。同一类内部合用一所也不行——
 * 首跑正是因此把 2 读成了 4（见 {@link #SCHOOL_ROWS} 上的注释）。
 */
@DisplayName("E2E 管理端导出：契约取值翻成读模型主体、PII 列核对真挡、九个取值全部有读规格")
class V2AdminExportE2EIT extends V2EndToEndFixture {

    /**
     * 三个用例各占一所学校。合用一所会把 {@code row_count} 的精确断言顶掉——首跑就是这么红的：
     * JUnit 的方法顺序不保证，另一个用例先注册的两个账号会算进这一次导出的行数（实得 4，期望 2）。
     */
    private static final long SCHOOL_ROWS = 7311L;
    private static final long SCHOOL_UNDERDECLARED = 7312L;
    private static final long SCHOOL_VOCABULARY = 7313L;

    @DynamicPropertySource
    static void wireMiddleware(DynamicPropertyRegistry props) {
        registerMiddleware(props, Map.of());
    }

    @Test
    @DisplayName("resource=USERS：202 + 任务行按契约词落库 + row_count 是本校真实账号数 + EXPORT_CREATE 审计一行")
    void contractResourceCreatesJobOnRealDatabase() {
        seedSchool(SCHOOL_ROWS, "肥哥导出甲");
        Session admin = registerAndLoginAdmin(SCHOOL_ROWS);
        registerAndLogin(SCHOOL_ROWS);

        Response ok = post("/api/v2/admin/exports", admin.accessToken, newKey("export"),
                exportBody("phone", "nickname"));
        assertThat(ok.status()).as("按契约提交就该建得出任务（信封=%s）", ok.body()).isEqualTo(202);
        assertThat(ok.body().path("resource").asText())
                .as("回执要回客户端提交的那个词，不是服务端的内部主体名")
                .isEqualTo("USERS");
        assertThat(ok.body().path("state").asText()).isEqualTo("QUEUED");
        assertThat(ok.body().path("jobId").asText()).isNotBlank();
        assertThat(ok.body().path("downloadUrl").isMissingNode() || ok.body().path("downloadUrl").isNull())
                .as("今天没有任何产物：契约里 downloadUrl 不是必填，服务端也不该编一个地址")
                .isTrue();

        String jobId = ok.body().path("jobId").asText();
        Map<String, Object> row = jdbc.queryForMap("SELECT scope, state, row_count, masked_columns"
                + " FROM admin_export_job WHERE id = ?", UuidBytes.toBytes(java.util.UUID.fromString(jobId)));
        // scope 存网关主体名而不是契约词：worker 重跑导出时拿它直接调 exportBatch——
        // 存契约词的任务一进执行就是"未登记主体"（词表翻译只能发生在登记这一次）；
        // 契约词活在回执与 filter 事实串里，两边各司其职
        assertThat(row.get("scope")).as("任务行的 scope 记的是网关主体名").isEqualTo("user");
        assertThat(row.get("state")).isEqualTo("PENDING");
        assertThat(((Number) row.get("row_count")).intValue())
                .as("本校真实账号数就是 2：导出的行数是遍历出来的，不是拍上去的")
                .isEqualTo(2);
        assertThat(String.valueOf(row.get("masked_columns")))
                .as("登记的被脱敏列原样落库（PII 门禁静态校验读的就是这一格）")
                .contains("phone").contains("nickname");

        assertThat(auditRows(admin, "EXPORT_CREATE", "ALLOWED"))
                .as("导出必须留一行可回查的审计事实").isEqualTo(1);
        assertThat(ok.body().path("rowCount").asLong()).isEqualTo(2L);
    }

    @Test
    @DisplayName("漏登记实际被脱敏的列：400 点名那一列，且一个任务都不落库（声明必须覆盖真实脱敏面）")
    void underDeclaredMaskedColumnsIsRejectedWithoutSideEffect() {
        seedSchool(SCHOOL_UNDERDECLARED, "肥哥导出乙");
        Session admin = registerAndLoginAdmin(SCHOOL_UNDERDECLARED);
        registerAndLogin(SCHOOL_UNDERDECLARED);

        // user 主体今天真实被脱敏的列只有 phone（phone_hmac_index）——故意只登记 nickname
        Response missing = post("/api/v2/admin/exports", admin.accessToken, newKey("export"),
                exportBody("nickname"));
        assertThat(missing.status()).as("信封=%s", missing.body()).isEqualTo(400);
        assertThat(missing.code()).isEqualTo("VALIDATION_FAILED");
        assertThat(missing.body().path("message").asText())
                .as("理由要点名漏登记的那一列，否则运营无从知道该补什么")
                .contains("phone");
        assertThat(jdbc.queryForObject("SELECT count(*) FROM admin_export_job WHERE requested_by = ?",
                Integer.class, UuidBytes.toBytes(java.util.UUID.fromString(admin.accountId))))
                .as("被拒的提交不得留下任务行").isZero();
        assertThat(auditRows(admin, "EXPORT_CREATE", "ALLOWED")).isZero();
    }

    @Test
    @DisplayName("AUDIT_LOGS 有读规格了：漏登记审计密文列被 PII 门禁 400 逐列点名、不建任务；契约外的取值在类型上就被挡")
    void auditLogsExportRunsThePiiGateOnRealRows() {
        seedSchool(SCHOOL_VOCABULARY, "肥哥导出丙");
        Session admin = registerAndLoginAdmin(SCHOOL_VOCABULARY);

        // audit_log 主体真实带出两个 masked 占位列（前后值摘要密文）——故意只登记明文列，
        // PII 门禁必须在建任务前把漏登记的两列逐一点名
        Response missing = post("/api/v2/admin/exports", admin.accessToken, newKey("export"),
                exportBody("action", "targetType").put("resource", "AUDIT_LOGS"));
        assertThat(missing.status()).as("信封=%s", missing.body()).isEqualTo(400);
        assertThat(missing.code()).isEqualTo("VALIDATION_FAILED");
        assertThat(missing.body().path("message").asText())
                .as("理由要逐列点名实际被脱敏却没登记的字段，否则运营无从知道该补什么")
                .contains("before_summary_ciphertext").contains("after_summary_ciphertext");
        assertThat(jdbc.queryForObject("SELECT count(*) FROM admin_export_job WHERE requested_by = ?",
                Integer.class, UuidBytes.toBytes(java.util.UUID.fromString(admin.accountId))))
                .as("被拒的提交不得留下半个任务").isZero();

        // 登记齐全（含 masked 占位列）之后：AUDIT_LOGS 走完 PII 门禁建出真任务——
        // 九个契约取值全部有读规格，503 那一档随 Agent D 整改不复存在
        Response ok = post("/api/v2/admin/exports", admin.accessToken, newKey("export"),
                exportBody("action", "targetType", "before_summary_ciphertext", "after_summary_ciphertext")
                        .put("resource", "AUDIT_LOGS"));
        assertThat(ok.status()).as("信封=%s", ok.body()).isEqualTo(202);
        assertThat(ok.body().path("resource").asText()).isEqualTo("AUDIT_LOGS");
        assertThat(ok.body().path("state").asText()).isEqualTo("QUEUED");
        assertThat(auditRows(admin, "EXPORT_CREATE", "ALLOWED")).isEqualTo(1);

        // 服务端内部主体名不是契约取值：把它提交上来必须是 400，而不是"看起来能用"
        Response internal = post("/api/v2/admin/exports", admin.accessToken, newKey("export"),
                exportBody("phone").put("resource", "user"));
        assertThat(internal.status()).as("信封=%s", internal.body()).isEqualTo(400);
        assertThat(internal.code()).isEqualTo("VALIDATION_FAILED");

        // piiMode 可以省略（契约把默认值写在 schema 里），resource/format 不行
        Response noFormat = post("/api/v2/admin/exports", admin.accessToken, newKey("export"),
                body().put("resource", "USERS").putArray("columns").add("phone"));
        assertThat(noFormat.status()).as("format 是契约必填：%s", noFormat.body()).isEqualTo(400);
    }

    // ------------------------------------------------------------------ 造请求

    /** 导出请求体：{@code columns} 是变长登记列，其余分量按契约固定形状给出。 */
    private ObjectNode exportBody(String... columns) {
        ObjectNode request = body()
                .put("resource", "USERS")
                .put("format", "CSV")
                .put("piiMode", "MASKED");
        ArrayNode declared = request.putArray("columns");
        for (String column : columns) {
            declared.add(column);
        }
        return request;
    }

    private int auditRows(Session actor, String action, String outcome) {
        Integer count = jdbc.queryForObject("SELECT count(*) FROM operation_audit"
                        + " WHERE actor_id = ? AND action = ? AND outcome = ?",
                Integer.class, UuidBytes.toBytes(java.util.UUID.fromString(actor.accountId)), action, outcome);
        return count == null ? 0 : count;
    }
}
