package com.feige.v2.infrastructure.db.social;

import static org.assertj.core.api.Assertions.assertThat;
import static org.jooq.impl.DSL.field;
import static org.jooq.impl.DSL.name;

import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;

import org.jooq.Field;
import org.jooq.SQLDialect;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.feige.v2.contracts.access.VerificationStatus;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.time.TimeProvider;

/**
 * {@link JooqSocialActorQuery}：account + 最新认证行的只读投影、到期降级与确定性别名。
 */
class JooqSocialActorQueryTest {

    private static final Field<byte[]> ACCOUNT_ID = field(name("id"), byte[].class);
    private static final Field<String> STATUS = field(name("status"), String.class);
    private static final Field<String> DISPLAY_NAME = field(name("display_name"), String.class);
    private static final Field<Long> HOME_SCHOOL_ID = field(name("home_school_id"), Long.class);
    private static final Field<LocalDateTime> MUTED_UNTIL = field(name("muted_until"), LocalDateTime.class);
    private static final Field<String> MUTE_REASON = field(name("mute_reason"), String.class);
    private static final Field<String> LATEST_STATUS = field(name("latest_verification_status"), String.class);
    private static final Field<LocalDateTime> LATEST_EXPIRES = field(name("latest_verification_expires_at"),
            LocalDateTime.class);

    private static final Instant T0 = Instant.parse("2026-09-19T02:00:00Z");

    private final RecordingDatabase db = new RecordingDatabase(SQLDialect.MYSQL);
    private final JooqSocialActorQuery query = new JooqSocialActorQuery(db.dsl(), TimeProvider.fixed(T0));

    @Test
    @DisplayName("findActor：投影含最新认证子查询，handle/归属/启停逐列映射")
    void findActorMapsSnapshot() {
        PublicId actorId = PublicId.random();
        db.enqueueRows(new Field<?>[] {ACCOUNT_ID, STATUS, DISPLAY_NAME, HOME_SCHOOL_ID, MUTED_UNTIL, MUTE_REASON, LATEST_STATUS,
                        LATEST_EXPIRES},
                new Object[] {com.feige.v2.infrastructure.db.UuidBytes.toBytes(actorId.uuid()), "ACTIVE",
                        "认证同学", 7301L, null, null, "VERIFIED", LocalDateTime.ofInstant(T0.plusSeconds(3600), ZoneOffset.UTC)});

        var snapshot = query.findActor(actorId).orElseThrow();
        assertThat(snapshot.authorId()).isEqualTo(actorId);
        assertThat(snapshot.handle()).isEqualTo("认证同学");
        assertThat(snapshot.homeSchoolId()).isEqualTo(7301L);
        assertThat(snapshot.verification()).isEqualTo(VerificationStatus.VERIFIED);
        assertThat(snapshot.active()).isTrue();

        String sql = db.last().normalised();
        assertThat(sql).contains("latest_verification_status").contains("student_verification");
    }

    @Test
    @DisplayName("VERIFIED 但 expires_at 已过：读取路径降级为 EXPIRED，不再固化有效快照")
    void expiredVerificationDegrades() {
        PublicId actorId = PublicId.random();
        db.enqueueRows(new Field<?>[] {ACCOUNT_ID, STATUS, DISPLAY_NAME, HOME_SCHOOL_ID, MUTED_UNTIL, MUTE_REASON, LATEST_STATUS,
                        LATEST_EXPIRES},
                new Object[] {com.feige.v2.infrastructure.db.UuidBytes.toBytes(actorId.uuid()), "ACTIVE",
                        "过期同学", 7301L, null, null, "VERIFIED", LocalDateTime.ofInstant(T0.minusSeconds(1), ZoneOffset.UTC)});

        assertThat(query.findActor(actorId).orElseThrow().verification()).isEqualTo(VerificationStatus.EXPIRED);
    }

    @Test
    @DisplayName("无认证历史 = UNVERIFIED；DISABLED 账号 active=false")
    void noVerificationAndDisabledAccount() {
        PublicId actorId = PublicId.random();
        db.enqueueRows(new Field<?>[] {ACCOUNT_ID, STATUS, DISPLAY_NAME, HOME_SCHOOL_ID, MUTED_UNTIL, MUTE_REASON, LATEST_STATUS,
                LATEST_EXPIRES},
                new Object[] {com.feige.v2.infrastructure.db.UuidBytes.toBytes(actorId.uuid()), "DISABLED",
                        "封禁同学", 7301L, null, null, null, null});

        var snapshot = query.findActor(actorId).orElseThrow();
        assertThat(snapshot.verification()).isEqualTo(VerificationStatus.UNVERIFIED);
        assertThat(snapshot.active()).isFalse();
        assertThat(query.active(actorId)).isFalse();
    }

    @Test
    @DisplayName("账号不存在：empty（端口默认 active()=false 封死匿名写入）")
    void missingAccountIsEmpty() {
        assertThat(query.findActor(PublicId.random())).isEmpty();
    }

    @Test
    @DisplayName("pseudonymFor：按 (用户, 学校) 确定性派生，跨实例/重启稳定，不同学校不同")
    void pseudonymIsDeterministicPerSchool() {
        PublicId actor = PublicId.random();
        PublicId a = query.pseudonymFor(actor, 100L);
        PublicId b = query.pseudonymFor(actor, 100L);
        PublicId c = query.pseudonymFor(actor, 200L);

        assertThat(a).isEqualTo(b);
        assertThat(a).isNotEqualTo(c);
        assertThat(a.uuid().version()).isEqualTo(7);
    }
}
