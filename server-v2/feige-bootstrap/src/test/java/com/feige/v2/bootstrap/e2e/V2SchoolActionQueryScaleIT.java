package com.feige.v2.bootstrap.e2e;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.stream.Stream;

import com.feige.v2.contracts.access.BusinessAction;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.testutil.V2TestSchemas;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.jooq.DSLContext;
import org.jooq.ExecuteContext;
import org.jooq.ExecuteListenerProvider;
import org.jooq.impl.DefaultExecuteListener;
import org.jooq.impl.DefaultExecuteListenerProvider;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.core.Ordered;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.web.filter.OncePerRequestFilter;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.MySQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.utility.DockerImageName;

/** Real HTTP/MySQL query counts; native AIO is disabled only for this isolated test, not a latency benchmark. */
@Import(V2SchoolActionQueryScaleIT.ProbeConfiguration.class)
@DisplayName("E2E 学校动作准入：20/50 行读取不重复加载本人和学校规则")
class V2SchoolActionQueryScaleIT extends V2EndToEndFixture {
    private static final long SCHOOL = 7499L;
    private static final String PROBE_HEADER = "X-Forum-Query-Probe";
    private static final ThreadLocal<String> ACTIVE_PROBE = new ThreadLocal<>();
    private static final Map<String, List<Statement>> STATEMENTS = new ConcurrentHashMap<>();

    @Container
    static final MySQLContainer<?> SQL_MYSQL = V2TestSchemas.mysql()
            .withCommand("--character-set-server=utf8mb4", "--default-time-zone=+00:00", "--innodb-use-native-aio=0")
            .withLabel("feige.forum.owner", "task-11b-root-query-scale");
    @Container
    static final GenericContainer<?> SQL_REDIS = new GenericContainer<>(DockerImageName.parse("redis:7.4-alpine"))
            .withExposedPorts(6379).withLabel("feige.forum.owner", "task-11b-root-query-scale");

    @DynamicPropertySource
    static void wireMiddleware(DynamicPropertyRegistry props) {
        SQL_MYSQL.start();
        SQL_REDIS.start();
        // The common suppliers are replaced before Spring evaluates them: no shared E2E singleton is started.
        registerMiddleware(props, Map.of());
        props.add("spring.datasource.url", () -> SQL_MYSQL.getJdbcUrl()
                + "?useSSL=false&allowPublicKeyRetrieval=true&serverTimezone=UTC&characterEncoding=utf8&rewriteBatchedStatements=true");
        props.add("spring.datasource.username", SQL_MYSQL::getUsername);
        props.add("spring.datasource.password", SQL_MYSQL::getPassword);
        props.add("spring.data.redis.host", SQL_REDIS::getHost);
        props.add("spring.data.redis.port", SQL_REDIS::getFirstMappedPort);
    }

    @Autowired
    DSLContext dsl;
    @Autowired
    com.feige.v2.social.application.NotificationApplicationService notificationService;
    private ExecuteListenerProvider[] originalProviders;
    private volatile byte[] readerId;

    record Statement(String sql, boolean bindsReader) {}
    record Counts(int rows, int allStatements, int readerVerification, int schoolPolicy, int policyRevision,
            int sanctionActions) {}

    @BeforeEach
    void attachRequestScopedSqlCounter() {
        originalProviders = dsl.configuration().executeListenerProviders();
        var listener = new DefaultExecuteListener() {
            @Override public void executeStart(ExecuteContext context) {
                String probe = ACTIVE_PROBE.get();
                if (probe == null || context.sql() == null) return;
                boolean own = context.query() != null && context.query().getBindValues().stream()
                        .anyMatch(value -> value instanceof byte[] bytes && Arrays.equals(bytes, readerId));
                STATEMENTS.get(probe).add(new Statement(context.sql().replace("`", "").toLowerCase(Locale.ROOT), own));
            }
        };
        dsl.configuration().set(Stream.concat(Arrays.stream(originalProviders),
                Stream.of(new DefaultExecuteListenerProvider(listener))).toArray(ExecuteListenerProvider[]::new));
    }

    @AfterEach
    void detachCounter() {
        if (originalProviders != null) dsl.configuration().set(originalProviders);
        STATEMENTS.clear();
        ACTIVE_PROBE.remove();
    }

    @Test
    void conversationPageLoadsReaderRulesOnceForTwentyAndFiftyRows() throws Exception {
        Session reader = registerAndLogin(SCHOOL);
        readerId = binary(reader.accountId);
        // Synthetic rows exercise the real read model; writes, payment and external delivery are outside this probe.
        for (int i = 0; i < 50; i++) {
            byte[] peer = binary(PublicId.random().value());
            jdbc.update("INSERT INTO account(id,home_school_id,display_name,created_at,updated_at) VALUES (?,?,?,NOW(6),NOW(6))",
                    peer, SCHOOL, "SQL同学" + i);
            jdbc.update("INSERT INTO tenant_membership(id,tenant_id,account_id,role,granted_at) VALUES (?,?,?,'STUDENT',NOW(6))",
                    binary(PublicId.random().value()), SCHOOL, peer);
            jdbc.update("INSERT INTO conversation(id,tenant_id,participant_a,participant_b,last_message_at,created_at) VALUES (?,?,?,?,NOW(6),NOW(6))",
                    binary(PublicId.random().value()), SCHOOL, readerId, peer);
        }
        seedActiveSanction(reader.accountId, BusinessAction.DM_HISTORY_READ);
        // Exclude first-use initialization from the scale comparison, but every measured request must hit real rules.
        assertThat(reader.get("/api/v2/dm/conversations?scope=INBOX&limit=1").status()).isEqualTo(200);
        Counts twenty = measure(reader, 20, "twenty");
        Counts fifty = measure(reader, 50, "fifty");
        Counts fiftyAgain = measure(reader, 50, "fifty-again");
        assertThat(twenty.readerVerification()).as("counter must observe a real read of this reader's verification").isPositive();
        assertThat(twenty.schoolPolicy()).as("counter must observe a current school-policy read").isPositive();
        assertThat(twenty.policyRevision()).as("counter must observe the current policy revision").isPositive();
        assertThat(twenty.sanctionActions()).as("counter must observe current personal sanctions").isPositive();
        for (Counts count : List.of(fifty, fiftyAgain)) {
            assertThat(count.readerVerification()).as("reader verification queries: %s -> %s", twenty, count)
                    .isEqualTo(twenty.readerVerification());
            assertThat(count.schoolPolicy()).as("school policy queries: %s -> %s", twenty, count)
                    .isEqualTo(twenty.schoolPolicy());
            assertThat(count.policyRevision()).as("policy revision queries: %s -> %s", twenty, count)
                    .isEqualTo(twenty.policyRevision());
            assertThat(count.sanctionActions()).as("personal sanction queries: %s -> %s", twenty, count)
                    .isEqualTo(twenty.sanctionActions());
        }
        for (Counts count : List.of(twenty, fifty, fiftyAgain)) {
            System.out.println("FORUM_QUERY_SCALE rows=" + count.rows() + " allSql=" + count.allStatements()
                    + " readerVerification=" + count.readerVerification() + " schoolPolicy=" + count.schoolPolicy()
                    + " policyRevision=" + count.policyRevision() + " sanctionActions=" + count.sanctionActions()
                    + " nativeAio=OFF scope=request-thread");
        }
    }

    @Test
    void mixedNotificationPageLoadsReaderRulesOnceForTwentyAndFiftyRows() throws Exception {
        long school = 7498L;
        Session admin = registerAndLoginAdmin(school);
        Session reader = registerAndLogin(school);
        Session seller = registerAndLogin(school);
        var codes = bindTotp(admin);
        changeAccessPolicy(admin, school, "OFF", "SQL通知规模测试受理认证", codes);
        submitAndApproveVerification(reader, admin, codes);
        submitAndApproveVerification(seller, admin, codes);
        readerId = binary(reader.accountId);
        PublicId ordinary = seedConversation(school, reader.accountId, admin.accountId);
        PublicId consultation = seedConversation(school, reader.accountId, seller.accountId);
        PublicId listing = PublicId.random();
        jdbc.update("INSERT INTO secondhand_listing(id,tenant_id,seller_id,title,price_minor,state,created_at,updated_at) VALUES (?,?,?,'SQL咨询商品',100,'LISTED',NOW(6),NOW(6))",
                binary(listing.value()), school, binary(seller.accountId));
        jdbc.update("INSERT INTO conversation_listing_link(tenant_id,conversation_id,listing_id,created_at) VALUES (?,?,?,NOW(6))",
                school, binary(consultation.value()), binary(listing.value()));
        String post = publishApprovedText(reader, admin, "通知规模验证的可读帖子", "PUBLIC");
        Response comment = admin.post("/api/v2/contents/" + post + "/comments", body().put("body", "通知引用的真实评论"));
        assertThat(comment.status()).as("real comment: %s", comment.body()).isEqualTo(201);
        PublicId commentId = PublicId.parse(comment.body().required("id").asText());
        for (int index = 0; index < 50; index++) {
            boolean content = index % 5 == 4;
            PublicId actor = PublicId.parse(index % 5 < 2 || content ? admin.accountId : seller.accountId);
            PublicId target = content ? commentId : index % 5 < 2 ? ordinary : consultation;
            String route = content ? "/v2/pages/content-detail/index?id=" + post + "&commentId=" + commentId.value()
                    : "/v2/pages/chat/index?id=" + target.value();
            var issuance = new com.feige.v2.social.application.NotificationApplicationService.Issuance(
                    PublicId.parse(reader.accountId), actor,
                    content ? com.feige.v2.social.domain.Notification.NotificationAction.COMMENT
                            : com.feige.v2.social.domain.Notification.NotificationAction.DIRECT_MESSAGE,
                    content ? com.feige.v2.social.domain.Notification.NotificationTargetType.COMMENT
                            : com.feige.v2.social.domain.Notification.NotificationTargetType.CONVERSATION,
                    target, content ? PublicId.parse(post) : null, school, "scale-notification-" + index,
                    actor, "scale-token-" + index, "SQL来源同学", route);
            assertThat(notificationService.issue(issuance).created()).isTrue();
        }
        assertThat(reader.get("/api/v2/notifications?limit=1").status()).isEqualTo(200);
        Counts twenty = measure(reader, 20, "notification-twenty", "/api/v2/notifications?limit=");
        Counts fifty = measure(reader, 50, "notification-fifty", "/api/v2/notifications?limit=");
        Counts again = measure(reader, 50, "notification-fifty-again", "/api/v2/notifications?limit=");
        for (Counts count : List.of(twenty, fifty, again)) {
            System.out.println("FORUM_NOTIFICATION_QUERY_SCALE rows=" + count.rows() + " allSql=" + count.allStatements()
                    + " readerVerification=" + count.readerVerification() + " schoolPolicy=" + count.schoolPolicy()
                    + " policyRevision=" + count.policyRevision() + " mix=ordinary-dm:20,consultation:20,comment:10 nativeAio=OFF");
        }
        assertThat(twenty.readerVerification()).isPositive();
        assertThat(twenty.schoolPolicy()).isPositive();
        assertThat(twenty.policyRevision()).isPositive();
        for (Counts count : List.of(fifty, again)) {
            assertThat(count.readerVerification()).as("notification reader queries %s -> %s", twenty, count)
                    .isEqualTo(twenty.readerVerification());
            assertThat(count.schoolPolicy()).as("notification school queries %s -> %s", twenty, count)
                    .isEqualTo(twenty.schoolPolicy());
            assertThat(count.policyRevision()).as("notification revision queries %s -> %s", twenty, count)
                    .isEqualTo(twenty.policyRevision());
        }
    }

    @Autowired
    com.feige.v2.social.port.DirectMessageRepository directMessages;

    @Test
    void quotedThreadSharesReaderPolicyAcrossTwentyAndFiftyCards() throws Exception {
        long school = 7497;
        var reader = registerAndLogin(school);
        var admin = registerAndLoginAdmin(school);
        var conversation = seedConversation(school, reader.accountId, admin.accountId);
        var post = PublicId.parse(publishApprovedText(admin, admin, "引用书目资料", "PUBLIC"));
        readerId = binary(reader.accountId);
        for (int index = 0; index < 50; index++) {
            var message = com.feige.v2.social.domain.DirectMessage.send(PublicId.random(), conversation,
                    PublicId.parse(admin.accountId), PublicId.parse(reader.accountId), school, post,
                    "讨论资料" + index, "quote-scale-" + index, java.time.Instant.now());
            assertThat(directMessages.insertIfNew(message)).isPresent();
        }
        String path = "/api/v2/dm/conversations/" + conversation.value() + "/messages?limit=";
        assertThat(reader.get(path + "1").status()).isEqualTo(200);
        var twenty = measure(reader, 20, "quote-twenty", path);
        var fifty = measure(reader, 50, "quote-fifty", path);
        var again = measure(reader, 50, "quote-fifty-again", path);
        for (Counts count : List.of(twenty, fifty, again)) {
            System.out.println("FORUM_QUOTED_THREAD_QUERY_SCALE " + count + " nativeAio=OFF");
            assertThat(count.schoolPolicy()).isPositive().isEqualTo(twenty.schoolPolicy());
            assertThat(count.policyRevision()).isPositive().isEqualTo(twenty.policyRevision());
            assertThat(count.readerVerification()).isPositive().isEqualTo(twenty.readerVerification());
        }
    }

    private PublicId seedConversation(long school, String reader, String peer) {
        PublicId id = PublicId.random();
        jdbc.update("INSERT INTO conversation(id,tenant_id,participant_a,participant_b,last_message_at,created_at) VALUES (?,?,?,?,NOW(6),NOW(6))",
                binary(id.value()), school, binary(reader), binary(peer));
        return id;
    }

    private Counts measure(Session reader, int rows, String probe) throws Exception {
        return measure(reader, rows, probe, "/api/v2/dm/conversations?scope=INBOX&limit=");
    }

    private Counts measure(Session reader, int rows, String probe, String path) throws Exception {
        STATEMENTS.put(probe, new CopyOnWriteArrayList<>());
        HttpRequest request = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + serverPort
                        + path + rows))
                .header("Authorization", "Bearer " + reader.accessToken)
                .header("X-Client-Version", CLIENT_VERSION).header(PROBE_HEADER, probe).GET().build();
        var response = client.send(request, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
        assertThat(response.statusCode()).as("probe response %s", response.body()).isEqualTo(200);
        var items = json.readTree(response.body()).required("items");
        assertThat(items.size()).as("real page size").isEqualTo(rows);
        if (path.startsWith("/api/v2/notifications")) {
            for (var item : items) assertThat(item.path("actorIds").size()).as("unmasked real reference").isPositive();
        }
        if (probe.startsWith("quote-")) {
            for (var item : items) assertThat(item.required("kind").asText()).isEqualTo("CARD");
        }
        var statements = List.copyOf(STATEMENTS.get(probe));
        return new Counts(rows, statements.size(),
                (int) statements.stream().filter(s -> s.bindsReader() && s.sql().contains("student_verification")).count(),
                (int) statements.stream().filter(s -> s.sql().contains("school_access_policy")).count(),
                (int) statements.stream().filter(s -> s.sql().contains("school_policy_revision")).count(),
                (int) statements.stream().filter(s -> s.sql().contains("from school_user_sanction sanction")).count());
    }

    private void seedActiveSanction(String subjectId, com.feige.v2.contracts.access.BusinessAction action) {
        byte[] sanctionId = binary(PublicId.random().value());
        byte[] subject = binary(subjectId);
        jdbc.update("INSERT INTO school_user_sanction(id,tenant_id,subject_id,starts_at,ends_at,version,public_reason,"
                        + "internal_evidence_ciphertext,case_reference,operator_id,created_at) "
                        + "VALUES (?,?,?,UTC_TIMESTAMP(6),DATE_ADD(UTC_TIMESTAMP(6),INTERVAL 1 HOUR),1,? ,?,?,?,UTC_TIMESTAMP(6))",
                sanctionId, SCHOOL, subject, "规模测试处分", new byte[] {1}, "scale-sanction", subject);
        jdbc.update("INSERT INTO school_user_sanction_action(tenant_id,sanction_id,action_key) VALUES (?,?,?)",
                SCHOOL, sanctionId, action.key);
    }

    private static byte[] binary(String id) { return HexFormat.of().parseHex(id.replace("-", "")); }

    @TestConfiguration(proxyBeanMethods = false)
    static class ProbeConfiguration {
        @Bean
        FilterRegistrationBean<OncePerRequestFilter> queryProbeFilter() {
            var filter = new OncePerRequestFilter() {
                @Override protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response,
                                                         FilterChain chain) throws ServletException, IOException {
                    String probe = request.getHeader(PROBE_HEADER);
                    if (probe != null && STATEMENTS.containsKey(probe)) ACTIVE_PROBE.set(probe);
                    try { chain.doFilter(request, response); }
                    finally { ACTIVE_PROBE.remove(); }
                }
            };
            var registration = new FilterRegistrationBean<OncePerRequestFilter>(filter);
            registration.setOrder(Ordered.HIGHEST_PRECEDENCE);
            return registration;
        }
    }
}
