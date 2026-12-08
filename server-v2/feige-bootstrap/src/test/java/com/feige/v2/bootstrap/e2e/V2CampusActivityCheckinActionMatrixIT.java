package com.feige.v2.bootstrap.e2e;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Arrays;
import java.util.HashSet;
import java.util.Map;
import java.util.function.Supplier;

import com.feige.v2.contracts.access.BusinessAction;
import com.feige.v2.infrastructure.db.UuidBytes;
import com.feige.v2.kernel.id.PublicId;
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

/** Real HTTP/MySQL identity matrix for school activity check-in authorization. */
class V2CampusActivityCheckinActionMatrixIT extends V2EndToEndFixture {
    private static final long SCHOOL = 7682L;
    private Session policyAdmin;
    private TotpCodes policyCodes;
    private JsonNode policyBaseline;

    @Container
    static final MySQLContainer<?> MYSQL = V2TestSchemas.mysql()
            .withCommand("--character-set-server=utf8mb4", "--default-time-zone=+00:00", "--innodb-use-native-aio=OFF")
            .withLabel("feige.forum.owner", "task-11ac-campus-activity-checkin-action-matrix");
    @Container
    static final GenericContainer<?> REDIS = new GenericContainer<>("redis:7.4-alpine").withExposedPorts(6379)
            .withLabel("feige.forum.owner", "task-11ac-campus-activity-checkin-action-matrix");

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
        publishProposal(policyBaseline.deepCopy(), "Task11ac restore previous access policy");
    }

    @Test
    void checkInUsesSignupOwnersIdentityColumnsAndDenialDoesNotMutateSignup() {
        changeAccessPolicy(policyAdmin, SCHOOL, "OFF", "Task11ac enable activity check-in action matrix", policyCodes);
        Session unverified = registerAndLogin(SCHOOL);
        Session verified = registerAndLogin(SCHOOL);
        submitAndApproveVerification(verified, policyAdmin, policyCodes);

        setActions(Map.of(BusinessAction.CAMPUS_ACTIVITY_SIGNUP, new Columns("ALLOW", "ALLOW"),
                BusinessAction.CAMPUS_ACTIVITY_CHECKIN, new Columns("DENY", "ALLOW")));
        ActivityFixture first = createActivity();
        String unverifiedSignup = signUp(unverified, first.activityId());
        String verifiedSignup = signUp(verified, first.activityId());
        Facts beforeUnverifiedDeny = facts(unverifiedSignup, first.activityId());
        assertActionDenied(() -> checkIn(policyAdmin, unverifiedSignup), "campus.activity.checkin");
        assertThat(facts(unverifiedSignup, first.activityId())).isEqualTo(beforeUnverifiedDeny);
        Facts beforeVerifiedAllow = facts(verifiedSignup, first.activityId());
        assertCheckedIn(checkIn(policyAdmin, verifiedSignup), verifiedSignup, versionOf(beforeVerifiedAllow));

        setActions(Map.of(BusinessAction.CAMPUS_ACTIVITY_CHECKIN, new Columns("ALLOW", "DENY")));
        ActivityFixture second = createActivity();
        String secondUnverifiedSignup = signUp(unverified, second.activityId());
        String secondVerifiedSignup = signUp(verified, second.activityId());
        Facts beforeVerifiedDeny = facts(secondVerifiedSignup, second.activityId());
        assertActionDenied(() -> checkIn(policyAdmin, secondVerifiedSignup), "campus.activity.checkin");
        assertThat(facts(secondVerifiedSignup, second.activityId())).isEqualTo(beforeVerifiedDeny);
        Facts beforeUnverifiedAllow = facts(secondUnverifiedSignup, second.activityId());
        assertCheckedIn(checkIn(policyAdmin, secondUnverifiedSignup), secondUnverifiedSignup,
                versionOf(beforeUnverifiedAllow));
    }

    private ActivityFixture createActivity() {
        PublicId activity = PublicId.random();
        byte[] id = UuidBytes.toBytes(activity.uuid());
        jdbc.update("INSERT INTO activity (id, tenant_id, title, kind, capacity, start_at, end_at, state) "
                + "VALUES (?, ?, '签到准入矩阵', 'SIGNUP', 4, UTC_TIMESTAMP() + INTERVAL 1 DAY, "
                + "UTC_TIMESTAMP() + INTERVAL 2 DAY, 'OPEN')", id, SCHOOL);
        return new ActivityFixture(activity.value());
    }

    private String signUp(Session student, String activityId) {
        Response response = student.post("/api/v2/activities/" + activityId + "/signups", body());
        assertThat(response.status()).as("sign up: %s", response.body()).isEqualTo(201);
        return response.body().path("signup").required("id").asText();
    }

    private Response checkIn(Session student, String signupId) {
        return student.post("/api/v2/admin/activity-signups/" + signupId + "/check-in", body());
    }

    private void assertCheckedIn(Response response, String signupId, long expectedVersion) {
        assertThat(response.status()).as("check in: %s", response.body()).isEqualTo(200);
        assertThat(response.body().path("state").asText()).isEqualTo("CHECKED_IN");
        byte[] id = UuidBytes.toBytes(java.util.UUID.fromString(signupId));
        assertThat(jdbc.queryForObject("SELECT state FROM activity_signup WHERE id=?", String.class, id))
                .isEqualTo("CHECKED_IN");
        assertThat(jdbc.queryForObject("SELECT checked_in_at FROM activity_signup WHERE id=?", Object.class, id))
                .isNotNull();
        assertThat(jdbc.queryForObject("SELECT version FROM activity_signup WHERE id=?", Long.class, id))
                .isEqualTo(expectedVersion + 1);
    }

    private long versionOf(Facts facts) {
        return ((Number) facts.signup().get("version")).longValue();
    }

    private Facts facts(String signupId, String activityId) {
        byte[] signup = UuidBytes.toBytes(java.util.UUID.fromString(signupId));
        byte[] activity = UuidBytes.toBytes(java.util.UUID.fromString(activityId));
        return new Facts(jdbc.queryForMap("SELECT state, checked_in_at, version FROM activity_signup WHERE id=?", signup),
                jdbc.queryForObject("SELECT signed_up_count FROM activity WHERE id=?", Integer.class, activity),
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
        publishProposal(proposal, "Task11ac activity check-in action update", version, draftVersion);
    }

    private void publishProposal(JsonNode proposal, String reason) {
        Response loaded = policyAdmin.get(workspacePath());
        assertThat(loaded.status()).isEqualTo(200);
        publishProposal(proposal, reason, loaded.body().required("policyVersion").asLong(),
                loaded.body().path("draft").path("version").asLong(0));
    }

    private void publishProposal(JsonNode proposal, String reason, long version, long draftVersion) {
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
        assertThat(effective.body().path("current").path("proposal").path("actions")).isEqualTo(proposal.path("actions"));
        var expected = Arrays.stream(BusinessAction.values()).map(action -> action.key)
                .collect(java.util.stream.Collectors.toSet());
        var actual = new HashSet<String>();
        for (JsonNode row : effective.body().path("actions")) actual.add(row.path("key").asText());
        assertThat(actual).containsExactlyInAnyOrderElementsOf(expected);
    }

    private void assertActionDenied(Supplier<Response> request, String action) {
        Response response = request.get();
        assertThat(response.status()).as("%s denial: %s", action, response.body()).isEqualTo(403);
        assertThat(response.code()).isEqualTo("SCHOOL_ACTION_DENIED");
        assertThat(response.body().path("details").path("action").asText()).isEqualTo(action);
    }

    private String workspacePath() { return "/api/v2/admin/schools/" + SCHOOL + "/access-policy/workspace"; }

    private record ActivityFixture(String activityId) { }
    private record Columns(String unverified, String verified) { }
    private record Facts(Map<String, Object> signup, int seats, long outbox, long durableJobs, long idempotency) { }
}
