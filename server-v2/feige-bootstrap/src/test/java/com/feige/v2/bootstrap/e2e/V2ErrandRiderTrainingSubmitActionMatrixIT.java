package com.feige.v2.bootstrap.e2e;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Arrays;
import java.util.HashSet;
import java.util.Map;
import java.util.function.Supplier;

import com.feige.v2.contracts.access.BusinessAction;
import com.feige.v2.testutil.V2TestSchemas;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.MySQLContainer;
import org.testcontainers.junit.jupiter.Container;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ObjectNode;

/** Real HTTP/MySQL identity matrix for errand rider training-exam submissions. */
class V2ErrandRiderTrainingSubmitActionMatrixIT extends V2EndToEndFixture {
    private static final long SCHOOL = 7671L;
    private Session policyAdmin;
    private TotpCodes policyCodes;
    private JsonNode policyBaseline;

    @Container
    static final MySQLContainer<?> MYSQL = V2TestSchemas.mysql()
            .withCommand("--character-set-server=utf8mb4", "--default-time-zone=+00:00", "--innodb-use-native-aio=OFF")
            .withLabel("feige.forum.owner", "task-11v-errand-rider-training-submit-action-matrix");
    @Container
    static final GenericContainer<?> REDIS = new GenericContainer<>("redis:7.4-alpine").withExposedPorts(6379)
            .withLabel("feige.forum.owner", "task-11v-errand-rider-training-submit-action-matrix");

    @DynamicPropertySource
    static void middleware(DynamicPropertyRegistry props) {
        org.testcontainers.lifecycle.Startables.deepStart(MYSQL, REDIS).join();
        registerMiddleware(props, Map.of());
        props.add("spring.datasource.url", () -> MYSQL.getJdbcUrl()
                + "?useSSL=false&allowPublicKeyRetrieval=true&serverTimezone=UTC&characterEncoding=utf8");
        props.add("spring.datasource.username", MYSQL::getUsername);
        props.add("spring.datasource.password", MYSQL::getPassword);
        props.add("spring.data.redis.host", REDIS::getHost);
        props.add("spring.data.redis.port", REDIS::getFirstMappedPort);
    }

    @BeforeEach
    void capturePolicyBaseline() {
        policyAdmin = registerAndLoginAdmin(SCHOOL);
        policyCodes = bindTotp(policyAdmin);
        Response workspace = policyAdmin.get(workspacePath());
        assertThat(workspace.status()).as("read current policy: %s", workspace.body()).isEqualTo(200);
        policyBaseline = workspace.body().path("current").path("proposal").deepCopy();
    }

    @AfterEach
    void restorePolicyBaseline() {
        if (policyBaseline == null) return;
        Response current = policyAdmin.get(workspacePath());
        if (current.status() != 200 || current.body().path("current").path("proposal").equals(policyBaseline)) return;
        publishProposal(policyBaseline.deepCopy(), "Task11v restore previous access policy");
    }

    @Test
    void trainingSubmissionUsesIndependentIdentityColumnsAndPersistsOnlyAllowedAttempts() {
        changeAccessPolicy(policyAdmin, SCHOOL, "OFF", "Task11v enable rider training submit matrix", policyCodes);
        Session unverifiedDenied = registerAndLogin(SCHOOL);
        Session verifiedAllowed = registerAndLogin(SCHOOL);
        Session verifiedDenied = registerAndLogin(SCHOOL);
        Session unverifiedAllowed = registerAndLogin(SCHOOL);
        submitAndApproveVerification(verifiedAllowed, policyAdmin, policyCodes);
        submitAndApproveVerification(verifiedDenied, policyAdmin, policyCodes);

        setActions(Map.of(BusinessAction.ERRAND_RIDER_TRAINING_READ, new Columns("ALLOW", "ALLOW"),
                BusinessAction.ERRAND_RIDER_TRAINING_SUBMIT, new Columns("DENY", "ALLOW")));
        JsonNode unverifiedDeniedExam = catalog(unverifiedDenied);
        JsonNode verifiedAllowedExam = catalog(verifiedAllowed);
        long beforeUnverifiedDeny = facts().profiles();
        assertActionDenied(() -> submit(unverifiedDenied, unverifiedDeniedExam), "errand.rider.training.submit");
        assertThat(facts().profiles()).isEqualTo(beforeUnverifiedDeny);
        assertThat(profile(unverifiedDenied)).isNull();
        assertAcceptedAttempt(submit(verifiedAllowed, verifiedAllowedExam), verifiedAllowed, verifiedAllowedExam);

        setActions(Map.of(BusinessAction.ERRAND_RIDER_TRAINING_READ, new Columns("ALLOW", "ALLOW"),
                BusinessAction.ERRAND_RIDER_TRAINING_SUBMIT, new Columns("ALLOW", "DENY")));
        JsonNode verifiedDeniedExam = catalog(verifiedDenied);
        JsonNode unverifiedAllowedExam = catalog(unverifiedAllowed);
        Facts beforeVerifiedDeny = facts();
        assertActionDenied(() -> submit(verifiedDenied, verifiedDeniedExam), "errand.rider.training.submit");
        assertThat(facts()).isEqualTo(beforeVerifiedDeny);
        assertThat(profile(verifiedDenied)).isNull();
        assertAcceptedAttempt(submit(unverifiedAllowed, unverifiedAllowedExam), unverifiedAllowed,
                unverifiedAllowedExam);
    }

    private JsonNode catalog(Session student) {
        Response response = student.get("/api/v2/errand/riders/me/training-pass");
        assertThat(response.status()).as("read exam catalog: %s", response.body()).isEqualTo(200);
        return response.body();
    }

    private Response submit(Session student, JsonNode exam) {
        var request = body().put("examVersion", exam.required("examVersion").asText());
        var answers = request.putArray("answers");
        for (JsonNode questionId : exam.path("questionIds")) {
            answers.addObject().put("questionId", questionId.asText()).put("selectedOption", 0);
        }
        return student.postWith("/api/v2/errand/riders/me/training-pass", newKey("task11v-exam"), request);
    }

    private void assertAcceptedAttempt(Response response, Session student, JsonNode exam) {
        assertThat(response.status()).as("submit training exam: %s", response.body()).isEqualTo(200);
        assertThat(response.body().required("examVersion").asText()).isEqualTo(exam.required("examVersion").asText());
        assertThat(response.body().required("passed").asBoolean()).isFalse();
        assertThat(response.body().required("score").asInt()).isZero();
        assertThat(response.body().required("correctCount").asInt()).isZero();
        Map<String, Object> stored = profile(student);
        assertThat(stored).isNotNull();
        assertThat(stored.get("training_exam_version")).isEqualTo(exam.required("examVersion").asText());
        assertThat(((Number) stored.get("training_exam_score")).intValue()).isZero();
        assertThat(stored.get("training_passed_at")).isNull();
        assertThat(stored.get("terms_version")).isNull();
        assertThat((String) stored.get("service_areas")).isBlank();
        String answers = (String) stored.get("answers_json");
        assertThat(answers.replaceAll("\\s+", ""))
                .contains(exam.required("examVersion").asText() + "-q01\":0");
    }

    private Map<String, Object> profile(Session student) {
        var rows = jdbc.queryForList("SELECT training_exam_version, training_exam_score, "
                        + "training_passed_at, terms_version, service_areas, "
                        + "CAST(training_exam_answers_json AS CHAR) AS answers_json "
                        + "FROM errand_rider_profile WHERE tenant_id=? AND account_id=UUID_TO_BIN(?)",
                SCHOOL, student.accountId);
        return rows.isEmpty() ? null : rows.getFirst();
    }

    private Facts facts() {
        return new Facts(jdbc.queryForObject("SELECT COUNT(*) FROM errand_rider_profile WHERE tenant_id=?",
                        Long.class, SCHOOL),
                jdbc.queryForObject("SELECT COUNT(*) FROM outbox_event WHERE tenant_id=?", Long.class, SCHOOL),
                jdbc.queryForObject("SELECT COUNT(*) FROM durable_job WHERE tenant_id=?", Long.class, SCHOOL),
                jdbc.queryForObject("SELECT COUNT(*) FROM idempotency_record", Long.class));
    }

    private void setActions(Map<BusinessAction, Columns> changes) {
        Response loaded = policyAdmin.get(workspacePath());
        assertThat(loaded.status()).isEqualTo(200);
        long version = loaded.body().required("policyVersion").asLong();
        long draftVersion = loaded.body().path("draft").path("version").asLong(0);
        JsonNode priorActions = loaded.body().path("current").path("proposal").path("actions");
        ObjectNode actions = priorActions.isObject() ? (ObjectNode) priorActions.deepCopy() : body();
        changes.forEach((action, columns) -> {
            ObjectNode row = actions.path(action.key).isObject() ? (ObjectNode) actions.path(action.key).deepCopy() : body();
            row.put("unverified", columns.unverified()).put("verified", columns.verified());
            actions.set(action.key, row);
        });
        ObjectNode proposal = (ObjectNode) loaded.body().path("current").path("proposal").deepCopy();
        proposal.put("mode", "OFF").put("studentVerificationEnabled", true).set("actions", actions);
        publishProposal(proposal, "Task11v rider training submit action update", version, draftVersion, loaded.body());
    }

    private void publishProposal(JsonNode proposal, String reason) {
        Response loaded = policyAdmin.get(workspacePath());
        assertThat(loaded.status()).isEqualTo(200);
        publishProposal(proposal, reason, loaded.body().required("policyVersion").asLong(),
                loaded.body().path("draft").path("version").asLong(0), loaded.body());
    }

    private void publishProposal(JsonNode proposal, String reason, long version, long draftVersion, JsonNode previous) {
        ObjectNode save = body().put("operation", "SAVE").put("expectedVersion", version)
                .put("expectedDraftVersion", draftVersion).put("reason", reason)
                .put("mode", proposal.path("mode").asText("OFF"))
                .put("studentVerificationEnabled", proposal.path("studentVerificationEnabled").asBoolean(true));
        save.set("actions", proposal.path("actions").deepCopy());
        Response saved = policyAdmin.post(workspacePath(), save);
        assertThat(saved.status()).as("save policy: %s", saved.body()).isEqualTo(200);
        Response published = policyAdmin.post(workspacePath(), body().put("operation", "PUBLISH")
                .put("expectedVersion", version).put("expectedDraftVersion", saved.body().required("draftVersion").asLong())
                .put("reason", reason).put("otpCode", policyCodes.next()));
        assertThat(published.status()).as("publish policy: %s", published.body()).isEqualTo(200);
        Response effective = policyAdmin.get(workspacePath());
        assertThat(effective.status()).isEqualTo(200);
        assertThat(effective.body().required("policyVersion").asLong())
                .isEqualTo(published.body().path("policyVersion").asLong());
        assertThat(effective.body().path("current").path("proposal").path("actions"))
                .isEqualTo(proposal.path("actions"));
        var expected = Arrays.stream(BusinessAction.values()).map(action -> action.key)
                .collect(java.util.stream.Collectors.toSet());
        var actual = new HashSet<String>();
        for (JsonNode row : effective.body().path("actions")) actual.add(row.path("key").asText());
        assertThat(effective.body().path("actions")).hasSize(BusinessAction.values().length);
        assertThat(actual).containsExactlyInAnyOrderElementsOf(expected);
        for (BusinessAction action : Arrays.stream(BusinessAction.values()).filter(candidate ->
                !previous.path("current").path("proposal").path("actions").path(candidate.key)
                        .equals(proposal.path("actions").path(candidate.key))).toList()) {
            JsonNode row = findAction(effective.body().path("actions"), action.key);
            assertThat(row.path("unverified").path("outcome").asText()).isEqualTo(
                    "DENY".equals(proposal.path("actions").path(action.key).path("unverified").asText())
                            ? "DENIED" : "CONTINUE");
            assertThat(row.path("verified").path("outcome").asText()).isEqualTo(
                    "DENY".equals(proposal.path("actions").path(action.key).path("verified").asText())
                            ? "DENIED" : "CONTINUE");
        }
    }

    private void assertActionDenied(Supplier<Response> request, String action) {
        Response response = request.get();
        assertThat(response.status()).as("%s denial: %s", action, response.body()).isEqualTo(403);
        assertThat(response.code()).isEqualTo("SCHOOL_ACTION_DENIED");
        assertThat(response.body().path("details").path("action").asText()).isEqualTo(action);
    }

    private JsonNode findAction(JsonNode rows, String key) {
        for (JsonNode row : rows) if (key.equals(row.path("key").asText())) return row;
        throw new AssertionError("missing action " + key);
    }

    private String workspacePath() { return "/api/v2/admin/schools/" + SCHOOL + "/access-policy/workspace"; }

    private record Columns(String unverified, String verified) { }
    private record Facts(long profiles, long outbox, long durableJobs, long idempotency) { }
}
