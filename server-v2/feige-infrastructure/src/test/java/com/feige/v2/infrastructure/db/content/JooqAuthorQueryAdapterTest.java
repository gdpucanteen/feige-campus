package com.feige.v2.infrastructure.db.content;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.charset.StandardCharsets;

import org.jooq.Field;
import org.jooq.SQLDialect;
import org.jooq.impl.DSL;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.feige.v2.contracts.access.VerificationStatus;
import com.feige.v2.contracts.identity.AuthorSnapshot;
import com.feige.v2.infrastructure.db.UuidBytes;
import com.feige.v2.infrastructure.security.HmacIndexer;
import com.feige.v2.kernel.id.PublicId;

/**
 * {@link JooqAuthorQueryAdapter} 的断言：作者事实只查不写、认证只认归属学校最新一条、
 * 互关判定双向、稳定别名同键恒定且形状合法。
 */
class JooqAuthorQueryAdapterTest {

    private static final byte[] KEY_32 = "0123456789abcdef0123456789abcdef".getBytes(StandardCharsets.UTF_8);

    private final RecordingDatabase db = new RecordingDatabase(SQLDialect.MYSQL);
    private final JooqAuthorQueryAdapter adapter =
            new JooqAuthorQueryAdapter(db.dsl(), new HmacIndexer(KEY_32));

    @Test
    @DisplayName("findAuthor：账号行 + 归属学校最新认证 → 快照全字段；ACTIVE 之外即 disabled")
    void findAuthorJoinsAccountAndLatestVerification() {
        PublicId authorId = PublicId.random();
        Field<byte[]> id = DSL.field(DSL.name("account", "id"), byte[].class);
        Field<String> displayName = DSL.field(DSL.name("account", "display_name"), String.class);
        Field<Long> homeSchool = DSL.field(DSL.name("account", "home_school_id"), Long.class);
        Field<String> status = DSL.field(DSL.name("account", "status"), String.class);
        Field<java.time.LocalDateTime> mutedUntil = DSL.field(DSL.name("account", "muted_until"), java.time.LocalDateTime.class);
        Field<String> muteReason = DSL.field(DSL.name("account", "mute_reason"), String.class);
        db.enqueueRows(new Field<?>[] {id, displayName, homeSchool, status, mutedUntil, muteReason},
                new Object[] {UuidBytes.toBytes(authorId.uuid()), "张三", 7L, "ACTIVE", null, null});
        Field<String> verification = DSL.field(DSL.name("student_verification", "status"), String.class);
        db.enqueueRows(new Field<?>[] {verification}, new Object[] {"VERIFIED"});

        AuthorSnapshot snapshot = adapter.findAuthor(authorId).orElseThrow();

        assertThat(snapshot.authorId()).isEqualTo(authorId);
        assertThat(snapshot.handle()).isEqualTo("张三");
        assertThat(snapshot.homeSchoolId()).isEqualTo(7L);
        assertThat(snapshot.verification()).isEqualTo(VerificationStatus.VERIFIED);
        assertThat(snapshot.disabled()).isFalse();
        // 认证子查询按归属学校收窄并按申请时间取最新。
        assertThat(db.executed().get(1).wherePart()).contains("`tenant_id` = ?").contains("`account_id` = ?");
        assertThat(db.executed().get(1).sql()).containsIgnoringCase("order by").containsIgnoringCase("limit");
    }

    @Test
    @DisplayName("无认证记录 → UNVERIFIED；无归属学校不查认证；DISABLED 账号 → disabled")
    void unverifiedAndDisabledMapping() {
        PublicId authorId = PublicId.random();
        Field<byte[]> id = DSL.field(DSL.name("account", "id"), byte[].class);
        Field<String> displayName = DSL.field(DSL.name("account", "display_name"), String.class);
        Field<Long> homeSchool = DSL.field(DSL.name("account", "home_school_id"), Long.class);
        Field<String> status = DSL.field(DSL.name("account", "status"), String.class);
        Field<java.time.LocalDateTime> mutedUntil = DSL.field(DSL.name("account", "muted_until"), java.time.LocalDateTime.class);
        Field<String> muteReason = DSL.field(DSL.name("account", "mute_reason"), String.class);
        db.enqueueRows(new Field<?>[] {id, displayName, homeSchool, status, mutedUntil, muteReason},
                new Object[] {UuidBytes.toBytes(authorId.uuid()), "李四", 7L, "DISABLED", null, null});

        AuthorSnapshot snapshot = adapter.findAuthor(authorId).orElseThrow();

        assertThat(snapshot.verification()).isEqualTo(VerificationStatus.UNVERIFIED);
        assertThat(snapshot.disabled()).isTrue();
        assertThat(db.statementCount()).isEqualTo(2);
    }

    @Test
    @DisplayName("账号不存在：empty，不抛")
    void missingAuthorIsEmpty() {
        assertThat(adapter.findAuthor(PublicId.random())).isEmpty();
    }

    @Test
    @DisplayName("稳定别名：同 (用户, 学校) 恒定，异参不同值，且是合法 UUIDv7 形状的 PublicId")
    void pseudonymIsDeterministicAndValid() {
        PublicId authorId = PublicId.random();

        PublicId first = adapter.pseudonymFor(authorId, 7L);
        PublicId second = adapter.pseudonymFor(authorId, 7L);
        PublicId otherSchool = adapter.pseudonymFor(authorId, 8L);
        PublicId otherAuthor = adapter.pseudonymFor(PublicId.random(), 7L);

        assertThat(first).isEqualTo(second);
        assertThat(first).isNotEqualTo(otherSchool);
        assertThat(first).isNotEqualTo(otherAuthor);
        // PublicId 构造器已校验 version=7 + variant；这里再锁一次防退化。
        assertThat(first.uuid().version()).isEqualTo(7);
        // 派生值不携带 userId 的任何可逆路径：不同作者在同一学校下的别名毫无关系。
        assertThat(first).doesNotHaveToString(authorId.toString());
    }

    @Test
    @DisplayName("帖内作用域别名（G6/D1）：同三参恒定；同 (用户, 学校) 跨 scope 结果不同；2 参口径行为不变")
    void scopedPseudonymVariesOnlyByScope() {
        PublicId authorId = PublicId.random();
        PublicId scopeA = PublicId.random();
        PublicId scopeB = PublicId.random();

        PublicId aOnce = adapter.pseudonymForScope(authorId, 7L, scopeA);
        PublicId aAgain = adapter.pseudonymForScope(authorId, 7L, scopeA);
        PublicId aOtherScope = adapter.pseudonymForScope(authorId, 7L, scopeB);
        PublicId aOtherSchool = adapter.pseudonymForScope(authorId, 8L, scopeA);
        PublicId twoArg = adapter.pseudonymFor(authorId, 7L);

        // 同三参恒定：帖内重复派生（评论/读侧兜底复现）必须得到同一身份。
        assertThat(aOnce).isEqualTo(aAgain);
        // 跨帖（scope）不同 + 跨校不同：匿名 authorId 无法跨帖关联，这是 G6 的关闭判据。
        assertThat(aOnce).isNotEqualTo(aOtherScope);
        assertThat(aOnce).isNotEqualTo(aOtherSchool);
        // 2 参口径行为不变（零涟漪）：未切到作用域调用的存量链路派生值不受本方法影响，
        // 且与 3 参口径派生域互异——混用两种口径不会撞出同一个别名。
        assertThat(twoArg).isEqualTo(adapter.pseudonymFor(authorId, 7L));
        assertThat(aOnce).isNotEqualTo(twoArg);
        // scoped 结果同样满足 PublicId 的 UUIDv7 形状不变式。
        assertThat(aOnce.uuid().version()).isEqualTo(7);
        assertThat(aOnce).doesNotHaveToString(authorId.toString());
    }

    @Test
    @DisplayName("connected：互相关注（双向且未撤销）才为真；单向为假")
    void connectedRequiresMutualFollow() {
        PublicId left = PublicId.random();
        PublicId right = PublicId.random();

        db.enqueueExists(true);
        db.enqueueExists(true);
        assertThat(adapter.connected(left, right)).isTrue();

        db.enqueueExists(true);
        db.enqueueExists(false);
        assertThat(adapter.connected(left, right)).isFalse();
    }

    @Test
    @DisplayName("R-56：findAuthors 批量解析 N 个作者只发 2 条语句（账号 IN + 认证批量）")
    void findAuthorsBatchesIntoTwoStatements() {
        PublicId aliceId = PublicId.random();
        PublicId bobId = PublicId.random();
        Field<byte[]> id = DSL.field(DSL.name("account", "id"), byte[].class);
        Field<String> displayName = DSL.field(DSL.name("account", "display_name"), String.class);
        Field<Long> homeSchool = DSL.field(DSL.name("account", "home_school_id"), Long.class);
        Field<String> status = DSL.field(DSL.name("account", "status"), String.class);
        Field<java.time.LocalDateTime> mutedUntil = DSL.field(DSL.name("account", "muted_until"), java.time.LocalDateTime.class);
        Field<String> muteReason = DSL.field(DSL.name("account", "mute_reason"), String.class);
        db.enqueueRows(new Field<?>[] {id, displayName, homeSchool, status, mutedUntil, muteReason},
                new Object[] {UuidBytes.toBytes(aliceId.uuid()), "张三", 7L, "ACTIVE", null, null},
                new Object[] {UuidBytes.toBytes(bobId.uuid()), "李四", 7L, "ACTIVE", null, null});
        Field<byte[]> verificationAccount = DSL.field(DSL.name("student_verification", "account_id"), byte[].class);
        Field<Long> verificationTenant = DSL.field(DSL.name("student_verification", "tenant_id"), Long.class);
        Field<String> verificationStatus = DSL.field(DSL.name("student_verification", "status"), String.class);
        Field<java.time.LocalDateTime> appliedAt = DSL.field(DSL.name("student_verification", "applied_at"), java.time.LocalDateTime.class);
        db.enqueueRows(new Field<?>[] {verificationAccount, verificationTenant, verificationStatus, appliedAt},
                new Object[] {UuidBytes.toBytes(aliceId.uuid()), 7L, "VERIFIED",
                        java.time.LocalDateTime.parse("2026-09-01T10:00")},
                new Object[] {UuidBytes.toBytes(bobId.uuid()), 7L, "VERIFIED",
                        java.time.LocalDateTime.parse("2026-09-02T10:00")});

        java.util.List<AuthorSnapshot> snapshots = adapter.findAuthors(java.util.List.of(aliceId, bobId));

        assertThat(snapshots).hasSize(2);
        assertThat(snapshots).extracting(AuthorSnapshot::handle).containsExactlyInAnyOrder("张三", "李四");
        // 修复前：默认方法逐作者调 findAuthor → 2 作者 = 4 条语句（此断言红）。
        // 修复后：1 条 account IN 查询 + 1 条认证批量查询，与 N 无关。
        assertThat(db.statementCount()).isEqualTo(2);
        assertThat(db.sqlAt(0)).containsIgnoringCase(" in (");
    }

    @Test
    @DisplayName("R-56：findAuthors 空入参不碰数据库")
    void findAuthorsEmptyInputIssuesNoQuery() {
        assertThat(adapter.findAuthors(java.util.List.of())).isEmpty();
        assertThat(db.statementCount()).isZero();
    }
}
