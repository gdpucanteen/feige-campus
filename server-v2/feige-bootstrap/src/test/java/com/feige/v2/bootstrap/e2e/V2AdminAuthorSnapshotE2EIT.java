package com.feige.v2.bootstrap.e2e;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Map;
import java.util.UUID;

import com.feige.v2.infrastructure.db.UuidBytes;
import com.fasterxml.jackson.databind.JsonNode;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/**
 * 管理端作者快照的真进程判据（{@code GET /api/v2/admin/contents} 的 {@code author} 那一块）。
 *
 * <p>契约 {@code AuthorSnapshotPublic} 把 authorId/handle/verification <b>三格全列进 required</b>，
 * 而身份侧只在账号行存在时三格都有事实。§75 之前的写法是"取不到就发一枚只有别名 ID 的空壳"，
 * 也就是说响应体自己就违约——而 MockMvc 那一版把它藏住了：台架里 {@code AuthorQueryPort} 是替身，
 * "账号行为什么会不在"这件事只有真库能答：<b>{@code content.author_id} 上没有外键</b>
 * （全库只有 {@code credential.account_id REFERENCES account}），所以硬删账号、历史导入、
 * 人工修数都能造出一枚悬空的作者指向。
 *
 * <p>两个用例各占一所学校（同 {@link V2AdminExportE2EIT} 的理由：共用会把精确断言顶掉）。
 */
@DisplayName("E2E 管理端作者快照：账号在⇒三格齐发，账号悬空⇒整块缺席而不是发一枚缺两格必填的空壳")
class V2AdminAuthorSnapshotE2EIT extends V2EndToEndFixture {

    private static final long SCHOOL_RESOLVED = 7321L;
    private static final long SCHOOL_ORPHAN = 7322L;

    @DynamicPropertySource
    static void wireMiddleware(DynamicPropertyRegistry props) {
        registerMiddleware(props, Map.of());
    }

    @Test
    @DisplayName("账号行在 ⇒ author 整块下发，handle 等于库里的 display_name、verification 是本校推出来的那一格")
    void resolvedAuthorArrivesWithEveryRequiredCell() {
        seedSchool(SCHOOL_RESOLVED, "肥哥快照甲");
        Session admin = registerAndLoginAdmin(SCHOOL_RESOLVED);
        Session author = registerAndLogin(SCHOOL_RESOLVED);
        String contentId = publishApprovedText(author, admin, "作者快照真库读数");

        Response list = admin.get("/api/v2/admin/contents?limit=50");
        assertThat(list.status()).as("列表必须 200（body=%s）", list.body()).isEqualTo(200);
        JsonNode row = itemBy(list.body().path("items"), "contentId", contentId);
        JsonNode snapshot = row.path("author");

        assertThat(snapshot.isObject()).as("账号行在，author 必须整块在（row=%s）", row).isTrue();
        assertThat(snapshot.path("authorId").asText("")).isEqualTo(author.accountId);
        // handle 与 verification 各自回到真库/身份侧的事实源，而不是"看起来像就行"
        assertThat(snapshot.path("handle").asText(""))
                .isEqualTo(jdbc.queryForObject("SELECT display_name FROM account WHERE id = ?", String.class,
                        UuidBytes.toBytes(UUID.fromString(author.accountId))));
        assertThat(snapshot.path("verification").asText(""))
                .as("没提交过认证 ⇒ 身份侧推导出的那一格是 UNVERIFIED（过了 AuthorSnapshotPublic.verification 的闸）")
                .isEqualTo("UNVERIFIED");
    }

    @Test
    @DisplayName("author_id 悬空（该列无外键）⇒ 整块 author 不发，这一页照常 200 且那一行其余格照旧")
    void danglingAuthorOmitsTheWholeSnapshotInsteadOfAHalfEmptyObject() {
        seedSchool(SCHOOL_ORPHAN, "肥哥快照乙");
        Session admin = registerAndLoginAdmin(SCHOOL_ORPHAN);
        Session author = registerAndLogin(SCHOOL_ORPHAN);
        String contentId = publishApprovedText(author, admin, "悬空作者");

        // 一枚没有账号行的**合法** PublicId（v7 形状）：随手写的 UUIDv4 会在 PublicId.parse 上先炸，
        // 那测的是"ID 本身不合法"而不是"作者悬空"——本轮首跑就是这么把 500 读成缺陷的。
        com.feige.v2.kernel.id.PublicId orphan = com.feige.v2.kernel.id.PublicId.random();
        int moved = jdbc.update("UPDATE content SET author_id = ? WHERE id = ?",
                UuidBytes.toBytes(orphan.uuid()), UuidBytes.toBytes(UUID.fromString(contentId)));
        assertThat(moved).as("指向必须真的改走（否则下一句断的是空话）").isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM account WHERE id = ?", Integer.class,
                UuidBytes.toBytes(orphan.uuid()))).as("没有外键挡着 ⇒ 悬空指向在真库里造得出来").isZero();

        Response list = admin.get("/api/v2/admin/contents?limit=50");
        assertThat(list.status()).as("一条作者悬空的行不得把整页打死（body=%s）", list.body()).isEqualTo(200);
        JsonNode row = itemBy(list.body().path("items"), "contentId", contentId);

        // 这一条就是 §75 修的那个形状：以前发的是 author:{authorId} —— 缺 handle 与 verification 两格必填
        assertThat(row.has("author")).as("身份侧没有事实 ⇒ 整块 author 缺席，而不是发半空对象（row=%s）", row)
                .isFalse();
        assertThat(row.path("kind").asText("")).isEqualTo("POST");
        assertThat(row.path("state").asText("")).isEqualTo("PUBLISHED");
    }

    /** 从列表里按某一格挑出这一条；挑不到就把整个 items 打出来（"断言没落空"必须看得见）。 */
    private static JsonNode itemBy(JsonNode items, String field, String value) {
        for (JsonNode item : items) {
            if (value.equals(item.path(field).asText())) {
                return item;
            }
        }
        throw new AssertionError("刚种下的 " + field + "=" + value + " 不在响应里：" + items);
    }
}
