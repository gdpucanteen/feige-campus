package com.feige.v2.bootstrap.e2e;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Arrays;
import java.util.HashSet;
import java.util.Map;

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

/** Real HTTP/MySQL identity matrix for daily growth sign-in admission. */
class V2GrowthSigninActionMatrixIT extends V2EndToEndFixture {
    private static final long SCHOOL = 7681L;
    private Session policyAdmin;
    private TotpCodes policyCodes;
    private JsonNode policyBaseline;

    @Container
    static final MySQLContainer<?> MYSQL = V2TestSchemas.mysql()
            .withCommand("--character-set-server=utf8mb4", "--default-time-zone=+00:00", "--innodb-use-native-aio=OFF")
            .withLabel("feige.forum.owner", "task-11ab-growth-signin-action-matrix");
    @Container
    static final GenericContainer<?> REDIS = new GenericContainer<>("redis:7.4-alpine").withExposedPorts(6379)
            .withLabel("feige.forum.owner", "task-11ab-growth-signin-action-matrix");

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
        publishProposal(policyBaseline.deepCopy(), "Task11ab restore previous access policy");
    }

    @Test
    void signInUsesIndependentIdentityColumnsAndDenialsDoNotCreateGrowthFacts() {
        changeAccessPolicy(policyAdmin, SCHOOL, "OFF", "Task11ab enable growth sign-in action matrix", policyCodes);
        Session unverifiedDeny = registerAndLogin(SCHOOL);
        Session verifiedAllow = verifiedStudent();
        Session unverifiedAllow = registerAndLogin(SCHOOL);
        Session verifiedDeny = verifiedStudent();

        setActionColumns("DENY", "ALLOW");
        Facts beforeUnverifiedDeny = facts(unverifiedDeny.accountId);
        assertActionDenied(signIn(unverifiedDeny), "growth.signin");
        assertThat(facts(unverifiedDeny.accountId)).isEqualTo(beforeUnverifiedDeny);
        assertSignedIn(signIn(verifiedAllow), verifiedAllow.accountId);

        setActionColumns("ALLOW", "DENY");
        Facts beforeVerifiedDeny = facts(verifiedDeny.accountId);
        assertActionDenied(signIn(verifiedDeny), "growth.signin");
        assertThat(facts(verifiedDeny.accountId)).isEqualTo(beforeVerifiedDeny);
        assertSignedIn(signIn(unverifiedAllow), unverifiedAllow.accountId);
    }

    private Session verifiedStudent() {
        Session student = registerAndLogin(SCHOOL);
        submitAndApproveVerification(student, policyAdmin, policyCodes);
        return student;
    }

    private Response signIn(Session student) {
        return student.post("/api/v2/me/sign-in", body());
    }

    private void assertSignedIn(Response response, String accountId) {
        assertThat(response.status()).as("sign in: %s", response.body()).isEqualTo(200);
        int pointsEarned = response.body().path("pointsEarned").asInt();
        assertThat(pointsEarned).isPositive();
        Facts persisted = facts(accountId);
        assertThat(persisted.signIns()).isEqualTo(1L);
        assertThat(persisted.pointLogs()).isEqualTo(1L);
        assertThat(persisted.points()).isEqualTo(1L);
        assertThat(persisted.pointsBalance()).isEqualTo(pointsEarned);
        assertThat(persisted.signInPoints()).isEqualTo(pointsEarned);
    }

    private Facts facts(String accountId) {
        byte[] id = com.feige.v2.infrastructure.db.UuidBytes.toBytes(java.util.UUID.fromString(accountId));
        return new Facts(jdbc.queryForObject("SELECT COUNT(*) FROM sign_in_record WHERE account_id=?", Long.class, id),
                jdbc.queryForObject("SELECT COUNT(*) FROM user_points WHERE account_id=?", Long.class, id),
                jdbc.queryForObject("SELECT COUNT(*) FROM user_points_log WHERE account_id=?", Long.class, id),
                jdbc.queryForObject("SELECT COALESCE((SELECT total_points FROM user_points WHERE account_id=?), 0)",
                        Long.class, id),
                jdbc.queryForObject("SELECT COALESCE(SUM(delta), 0) FROM user_points_log "
                        + "WHERE account_id=? AND reason='SIGN_IN'", Long.class, id),
                jdbc.queryForObject("SELECT COUNT(*) FROM outbox_event WHERE tenant_id=?", Long.class, SCHOOL));
    }

    private void setActionColumns(String unverified, String verified) {
        Response loaded = policyAdmin.get(workspacePath());
        assertThat(loaded.status()).isEqualTo(200);
        JsonNode priorActions = loaded.body().path("current").path("proposal").path("actions");
        ObjectNode actions = priorActions.isObject() ? (ObjectNode) priorActions.deepCopy() : body();
        actions.set(BusinessAction.GROWTH_SIGNIN.key, body().put("unverified", unverified).put("verified", verified));
        ObjectNode proposal = (ObjectNode) loaded.body().path("current").path("proposal").deepCopy();
        proposal.put("mode", "OFF").put("studentVerificationEnabled", true).set("actions", actions);
        publishProposal(proposal, "Task11ab growth sign-in action update", loaded.body().required("policyVersion").asLong(),
                loaded.body().path("draft").path("version").asLong(0), loaded.body());
    }

    private void publishProposal(JsonNode proposal, String reason) {
        Response loaded = policyAdmin.get(workspacePath());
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
        assertThat(effective.body().path("current").path("proposal").path("actions")).isEqualTo(proposal.path("actions"));
        var expected = Arrays.stream(BusinessAction.values()).map(action -> action.key)
                .collect(java.util.stream.Collectors.toSet());
        var actual = new HashSet<String>();
        for (JsonNode row : effective.body().path("actions")) actual.add(row.path("key").asText());
        assertThat(actual).containsExactlyInAnyOrderElementsOf(expected);
    }

    private void assertActionDenied(Response response, String action) {
        assertThat(response.status()).as("%s denial: %s", action, response.body()).isEqualTo(403);
        assertThat(response.code()).isEqualTo("SCHOOL_ACTION_DENIED");
        assertThat(response.body().path("details").path("action").asText()).isEqualTo(action);
    }

    private String workspacePath() { return "/api/v2/admin/schools/" + SCHOOL + "/access-policy/workspace"; }

    private record Facts(long signIns, long points, long pointLogs, long pointsBalance, long signInPoints,
                         long outbox) { }
}
