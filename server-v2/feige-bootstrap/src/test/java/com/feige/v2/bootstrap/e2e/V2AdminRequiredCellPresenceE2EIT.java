package com.feige.v2.bootstrap.e2e;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Files;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import com.feige.v2.infrastructure.db.UuidBytes;
import com.feige.v2.kernel.id.PublicId;
import tools.jackson.databind.JsonNode;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/**
 * 管理端列表路由的<b>"必发格到场"真库判据</b>：契约 {@code required} 里的每一格，走完
 * 真库 → jOOQ 投影 → 视图记录 → {@code non_null} 序列化这条链之后，必须真的出现在响应里。
 *
 * <p>为什么静态门禁替代不了这一条：{@code check-contract-sync} 的 H 段第三刀判的是
 * <b>发射点写的是哪种读法</b>（自承可空 ⇒ 红），它证明的是"没人拿可空读法发必发格"，
 * 证不出"投影真的把这一列取回来了"——列改了名、subject 走错表、投影漏配，在静态面看都是
 * {@code field(row, "x")} 一枚正常调用，只有真库会把 null 交出来。§75 那枚 {@code author:{authorId}}
 * 空壳正是这么现形的：当时只有一枚手写用例守着，本轮把同一件事推全到十一条列表路由，
 * 分母直接取自契约。
 *
 * <p>分母由契约派生而不是在测试里抄格名：抄一份清单，将来契约改名而清单没跟上，
 * 用例就会一直判一件已经不存在的事。这里只登记<b>路由 ⇄ 行 schema 名</b>，
 * 每一行该有哪些必发格由 {@code openapi.yaml} 回答；读不到清单就直接红，不当成通过。
 *
 * <p>每页还必须先证明"返回了至少一行"——空列表会让逐格断言全部空转，
 * 那是最容易伪装成绿灯的失败形状。
 */
@DisplayName("E2E 管理端必发格到场：契约 required 的每一格都要走完真链出现在响应里")
class V2AdminRequiredCellPresenceE2EIT extends V2EndToEndFixture {

    /**
     * 两条用例各占一所学校（同 {@link V2AdminAuthorSnapshotE2EIT} 的理由）：这里种的是行级事实，
     * 同校复用会让第二条用例看到第一条种下去的行，精确断言会被顶掉。
     */
    private static final long SCHOOL_PRESENCE = 7331L;
    private static final long SCHOOL_COMPUTED = 7332L;

    private static final Instant T0 = Instant.parse("2026-05-06T02:03:04Z");

    /** 路由 → 它的行 schema 名（列表响应的 {@code items[]} 就是这张行）。 */
    private static final Map<String, String> ROUTE_TO_ROW = routeRows();

    @DynamicPropertySource
    static void wireMiddleware(DynamicPropertyRegistry props) {
        registerMiddleware(props, Map.of());
    }

    private static Map<String, String> routeRows() {
        Map<String, String> map = new LinkedHashMap<>();
        map.put("/users", "AdminUserRecord");
        map.put("/contents", "AdminContentRecord");
        map.put("/orders", "AdminOrderRecord");
        map.put("/boards", "Board");
        map.put("/announcements", "Announcement");
        map.put("/pages", "PageTemplate");
        map.put("/courses", "Course");
        map.put("/activities", "Activity");
        map.put("/ratings", "Rating");
        map.put("/feedback", "Feedback");
        map.put("/audit-logs", "AuditLog");
        return map;
    }

    @Test
    @DisplayName("十一条列表路由逐页判：先证明有行，再证明契约 required 的每一格都到场且不是 null")
    void everyRequiredCellArrivesThroughTheRealChain() throws Exception {
        Session admin = registerAndLoginAdmin(SCHOOL_PRESENCE);
        Session author = registerAndLogin(SCHOOL_PRESENCE);
        // 内容与审计行走真实流程：状态机、成员关系、审计落库都由服务端自己写。
        // 手工 INSERT 造一行"看着像"的内容，恰恰把要判的那条链跳过去了。
        publishApprovedText(author, admin, "必发格到场用例的动态");
        seedRowFacts();

        Map<String, List<String>> required = contractRequiredCells();
        List<String> judged = new ArrayList<>();
        for (Map.Entry<String, String> entry : ROUTE_TO_ROW.entrySet()) {
            String route = entry.getKey();
            String rowSchema = entry.getValue();
            List<String> cells = required.get(rowSchema);
            assertThat(cells).as("契约里读不到 %s 的 required 清单（路由 %s）：分母塌了，这条判据就空转",
                    rowSchema, route).isNotEmpty();

            Response list = admin.get("/api/v2/admin" + route + "?limit=50");
            assertThat(list.status()).as("GET %s 必须 200（body=%s）", route, list.body()).isEqualTo(200);
            JsonNode items = list.body().path("items");
            assertThat(items.isArray()).as("%s 的响应不是 items 数组：%s", route, list.body()).isTrue();
            assertThat(items.size()).as("%s 返回 0 行 ⇒ 下面的逐格断言全是空话，这一页不算判过", route)
                    .isPositive();
            for (JsonNode item : items) {
                for (String cell : cells) {
                    assertThat(item.has(cell))
                            .as("%s 的一行少了契约声明必发的 %s（row=%s）", route, cell, item)
                            .isTrue();
                    assertThat(item.get(cell).isNull())
                            .as("%s 的一行把必发格 %s 发成了 null（序列化会连键一起省）：%s", route, cell, item)
                            .isFalse();
                    judged.add(rowSchema + "." + cell);
                }
            }
        }
        // 肯定性断言：报"通过"的同时必须报覆盖面，否则读者分不清"判过且绿"与"一行都没判"。
        assertThat(judged).as("本轮实际判过的 格×行 组合").hasSizeGreaterThan(60);

        // 到场判据只看键在不在，看不见值：订单是双表 UNION，所以这里再钉一次"两支都真到了货"——
        // 只种二手那一支时，ERRAND 这一枚值从没在真链上跑过，而上一轮的逐格断言照样全绿。
        List<String> bizTypes = new ArrayList<>();
        for (JsonNode item : admin.get("/api/v2/admin/orders?limit=50").body().path("items")) {
            bizTypes.add(item.path("bizType").asText());
        }
        assertThat(bizTypes).as("订单列表必须同时读得出两个来源")
                .contains("SECONDHAND", "ERRAND");
    }

    /**
     * 两枚"算出来的"必发格：它们的值不来自任何一列，而来自<b>缺失本身也是一种事实</b>——
     * 没提交过认证要折成 {@code UNVERIFIED}，审计没有结论要折成 {@code UNKNOWN}。
     * 上一条用例只判"到没到场"，这一条判"折出来的值对不对"：省略与"服务端没说"在页面上无法区分，
     * 而把没认证过的人显示成空白，审核台就会把它读成"这一格坏了"。
     */
    @Test
    @DisplayName("verification 无记录 ⇒ UNVERIFIED；audit state 无结论 ⇒ UNKNOWN（都不是空白）")
    void computedCellsCarryAValueInsteadOfSilence() throws Exception {
        Session admin = registerAndLoginAdmin(SCHOOL_COMPUTED);
        Session visitor = registerAndLogin(SCHOOL_COMPUTED);
        String contentId = publishApprovedText(visitor, admin, "算出来的必发格");

        Response users = admin.get("/api/v2/admin/users?limit=50");
        assertThat(users.status()).as("body=%s", users.body()).isEqualTo(200);
        assertThat(itemOf(users.body(), "userId", visitor.accountId).path("verification").asText(""))
                .as("没提交过认证 = 事实是「没有记录」，那一格必须给出 UNVERIFIED")
                .isEqualTo("UNVERIFIED");

        Response audit = admin.get("/api/v2/admin/audit-logs?limit=50");
        assertThat(audit.status()).as("body=%s", audit.body()).isEqualTo(200);
        JsonNode row = itemOf(audit.body(), "targetId", contentId);
        assertThat(row.path("action").asText("")).isEqualTo("CONTENT_APPROVE");
        assertThat(row.path("state").asText(""))
                .as("审计结论三态下发：列上没落 outcome 的历史/降级行走 UNKNOWN，不许整格缺席")
                .isIn("APPLIED", "DENIED", "UNKNOWN");
        assertThat(row.path("actorId").asText("")).isEqualTo(admin.accountId);
    }

    // ------------------------------------------------------------------ 契约侧分母

    /** schema 名那一行的形状：四个空格缩进 + 名字 + 冒号 + 行尾。 */
    private static final Pattern SCHEMA_NAME = Pattern.compile("^    (\\w+):\\s*$");
    /** 必发清单那一行：块内六空格缩进的 {@code required: [a, b]}（契约全文都是这一种写法）。 */
    private static final Pattern REQUIRED_LINE = Pattern.compile("^      required:\\s*\\[([^\\]]*)]");

    /**
     * 从 {@code openapi.yaml} 取每张行 schema 的 {@code required} 清单。
     *
     * <p>只认 {@code required: [a, b]} 这一种写法（契约全文如此），读不到就报错而不是给空清单——
     * 空清单会让上面那条用例把"什么都没判"读成"全绿"。
     *
     * <p><b>换行符先归一再扫</b>：{@code core.autocrlf} 开着时检出的就是 CRLF（本轮在
     * {@code git worktree} 的隔离树里第一次撞到），按 {@code "\n"} 切分会给每行留一个尾 {@code \r}，
     * 而 {@code matches()} 要求整行匹配 ⇒ 一条 required 都读不到。主树的 LF 文件跑出来全绿，
     * 换一棵树就整条判据塌掉——所以这里连同 {@link #readsRequiredListsUnderBothLineEndings()}
     * 一起钉住，不靠"我这台机器上是 LF"。
     */
    private static Map<String, List<String>> contractRequiredCells() throws Exception {
        String yaml = Files.readString(repoFile("packages/api-contract/openapi.yaml").toAbsolutePath());
        return requiredCellsOf(yaml);
    }

    private static Map<String, List<String>> requiredCellsOf(String yaml) {
        Map<String, List<String>> bySchema = new LinkedHashMap<>();
        String current = null;
        for (String line : yaml.split("\r?\n")) {
            Matcher name = SCHEMA_NAME.matcher(line);
            if (name.matches()) {
                current = name.group(1);
                continue;
            }
            Matcher required = REQUIRED_LINE.matcher(line);
            if (current != null && required.matches()) {
                List<String> cells = new ArrayList<>();
                for (String cell : required.group(1).split(",")) {
                    if (!cell.isBlank()) {
                        cells.add(cell.trim());
                    }
                }
                bySchema.putIfAbsent(current, cells);
            }
        }
        for (String row : ROUTE_TO_ROW.values()) {
            assertThat(bySchema.containsKey(row)).as("契约里没有 %s 的 required 清单（路由登记表里的行 schema，"
                    + "或者读法被换行符之类的形状弄断了）", row).isTrue();
        }
        return bySchema;
    }

    /**
     * 上一轮负控撞出来的那一格：同一份契约，LF 与 CRLF 两种换行必须读出<b>完全相同</b>的分母。
     * 不写这一条，判据就只在"我这台机器的 checkout 形状"下成立。
     *
     * <p>两版都要从<b>归一后的 LF 底本</b>合成：直接对读到的原文做 {@code replace("\n", "\r\n")}，
     * 在 CRLF 检出的树上会得到 {@code \r\r\n}——那不是"CRLF 版"，而是一份本就不存在的形状，
     * 于是这条自证用例本身成了假红的来源（本轮在 {@code git worktree} 隔离树上实测撞到）。
     */
    @Test
    @DisplayName("契约分母不随换行符变：同一份 YAML 的 LF 与 CRLF 两版读出逐格相同的 required 清单")
    void readsRequiredListsUnderBothLineEndings() throws Exception {
        String source = Files.readString(repoFile("packages/api-contract/openapi.yaml").toAbsolutePath());
        String lfText = source.replace("\r\n", "\n");
        Map<String, List<String>> lf = requiredCellsOf(lfText);
        Map<String, List<String>> crlf = requiredCellsOf(lfText.replace("\n", "\r\n"));
        assertThat(crlf).as("CRLF 检出（Windows 上 git worktree / autocrlf=true）会让分母塌掉").isEqualTo(lf);
        assertThat(lf.get("Board")).as("抽查一枚：清单真的是从契约里读出来的，不是空 map 互等")
                .containsExactly("id", "name", "state", "sortIndex");
    }

    // ------------------------------------------------------------------ 行级事实种子

    /**
     * 给没有 V2 写入口的主体（板块/公告/页面/课程/活动/评价/反馈/订单）各造一行，
     * 并且<b>把被契约列为必发的那几枚事实列全部填满</b>：这一枚 IT 判的是"整条链取不取回值"，
     * 不是"缺列时会怎样"——后者该 500，已由 {@code requirePresent} 的逐格参数化单测钉住。
     */
    private void seedRowFacts() {
        jdbc.update("INSERT INTO board (id, tenant_id, code, name, kind, verified_only, sort_order, active, version)"
                        + " VALUES (?, ?, ?, ?, 'NORMAL', 0, 7, 1, 1)",
                bytes(PublicId.random()), SCHOOL_PRESENCE, "board-presence", "失物招领");
        jdbc.update("INSERT INTO announcement (id, tenant_id, title, body_ciphertext, state, publish_at,"
                        + " expire_at, policy_version, created_by, version, created_at)"
                        + " VALUES (?, ?, ?, ?, 'PUBLISHED', ?, ?, 1, ?, 1, ?)",
                bytes(PublicId.random()), SCHOOL_PRESENCE, "系统维护公告", new byte[] {1, 2},
                utc(T0.plusSeconds(60)), utc(T0.plusSeconds(3600)), bytes(PublicId.random()), utc(T0));
        // V174 起 page_key 是 NOT NULL（同逻辑页多方案的稳定标识，存量回填为 slug），种子必须一并给。
        jdbc.update("INSERT INTO page_template (id, tenant_id, slug, page_key, name, state, head_revision,"
                        + " published_revision, version, created_at, updated_at)"
                        + " VALUES (?, ?, 'home-presence', 'home-presence', '首页', 'PUBLISHED', 2, 2, 2, ?, ?)",
                bytes(PublicId.random()), SCHOOL_PRESENCE, utc(T0), utc(T0));
        PublicId courseId = PublicId.random();
        jdbc.update("INSERT INTO course (id, tenant_id, code, name, credit, source, version, created_at)"
                        + " VALUES (?, ?, 'CS-PRESENCE', '高等数学', 3.50, 'MANUAL', 1, ?)",
                bytes(courseId), SCHOOL_PRESENCE, utc(T0));
        jdbc.update("INSERT INTO activity (id, tenant_id, title, kind, capacity, waitlist_capacity,"
                        + " fee_minor, currency, start_at, end_at, state, version)"
                        + " VALUES (?, ?, '夜跑打卡', 'SIGNUP', 30, 5, 0, 'CNY', ?, ?, 'OPEN', 1)",
                bytes(PublicId.random()), SCHOOL_PRESENCE, utc(T0.plusSeconds(600)), utc(T0.plusSeconds(7200)));
        jdbc.update("INSERT INTO course_rating (id, tenant_id, course_id, account_id, score, state,"
                        + " created_at, version) VALUES (?, ?, ?, ?, 4.5, 'PUBLISHED', ?, 1)",
                bytes(PublicId.random()), SCHOOL_PRESENCE, bytes(courseId), bytes(PublicId.random()), utc(T0));
        jdbc.update("INSERT INTO feedback_ticket (id, tenant_id, account_id, kind, detail_ciphertext,"
                        + " state, created_at, version) VALUES (?, ?, ?, 'BUG', ?, 'OPEN', ?, 1)",
                bytes(PublicId.random()), SCHOOL_PRESENCE, bytes(PublicId.random()), new byte[] {3, 4}, utc(T0));
        PublicId secondhand = PublicId.random();
        PublicId errandId = PublicId.random();
        jdbc.update("INSERT INTO secondhand_order (id, tenant_id, order_no, listing_id, buyer_id, seller_id,"
                        + " item_title, amount_minor, currency, order_state, payment_state, shipping_state,"
                        + " escrow_state, settlement_state, refunded_minor, version, created_at, updated_at)"
                        + " VALUES (?, ?, ?, ?, ?, ?, '冒烟商品', 1200, 'CNY', 'PAID', 'PAID', 'NOT_SHIPPED',"
                        + " 'HELD', 'NOT_SETTLED', 0, 1, ?, ?)",
                bytes(secondhand), SCHOOL_PRESENCE, "SH-" + secondhand.value(), bytes(PublicId.random()),
                bytes(PublicId.random()), bytes(PublicId.random()), utc(T0), utc(T0));
        // 跑腿那一支也种：订单列表是双表 UNION，只种一支就等于 bizType 的另一枚值从没在真链上跑过。
        jdbc.update("INSERT INTO errand_order (id, tenant_id, order_no, campus_id, requester_id, rider_id,"
                        + " required_rider_tier, distance_meters, service_window_start, service_window_end,"
                        + " service_type, fee_minor, currency, rider_income_minor, platform_fee_minor,"
                        + " pickup_point, deliver_to_point, order_state, payment_state, settlement_state,"
                        + " version, created_at, updated_at)"
                        + " VALUES (?, ?, ?, ?, ?, ?, 1, 800, ?, ?, 'DELIVERY', 1200, 'CNY', 1000, 200,"
                        + " 'A1', 'B2', 'ACCEPTED', 'PAID', 'NOT_SETTLED', 1, ?, ?)",
                bytes(errandId), SCHOOL_PRESENCE, "ER-" + errandId.value(), bytes(PublicId.random()),
                bytes(PublicId.random()), bytes(PublicId.random()), utc(T0.plusSeconds(60)),
                utc(T0.plusSeconds(3600)), utc(T0), utc(T0));
    }

    private static byte[] bytes(PublicId id) {
        return UuidBytes.toBytes(UUID.fromString(id.value()));
    }

    private static LocalDateTime utc(Instant instant) {
        return LocalDateTime.ofInstant(instant, ZoneOffset.UTC);
    }

    /** 从列表里按某一格挑出这一条；挑不到就把整个 items 打出来（"断言没落空"必须看得见）。 */
    private static JsonNode itemOf(JsonNode body, String field, String value) {
        for (JsonNode item : body.path("items")) {
            if (value.equals(item.path(field).asText())) {
                return item;
            }
        }
        throw new AssertionError("刚造出来的 " + field + "=" + value + " 不在响应里：" + body.path("items"));
    }
}
