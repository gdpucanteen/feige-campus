package com.feige.v2.infrastructure.db.platform;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;

import com.feige.v2.infrastructure.security.AesGcmCipher;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.platform.operation.Activity;
import org.jooq.Field;
import org.jooq.SQLDialect;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.jooq.impl.DSL.field;
import static org.jooq.impl.DSL.name;

/**
 * V155 活动地点的仓储形状断言：INSERT 必须真写 {@code location} 列，SELECT 必须真读回来。
 *
 * <p>只看领域层的用例会漏掉这一类"半截活"：聚合里有字段、应用服务传了值，但仓储的
 * {@code COLUMNS} 与 {@code map} 没跟上——写进去的值读出来是 null，页面上就是"设置完不生效"。
 */
@DisplayName("活动仓储：location 列的写入与读取（V155）")
class JooqActivityRepositoryTest {

    private static final byte[] KEY_32 =
            "0123456789abcdef0123456789abcdef".getBytes(StandardCharsets.UTF_8);
    private static final Instant T0 = Instant.parse("2026-11-07T00:00:00Z");

    private RecordingDatabase db;
    private JooqActivityRepository repository;

    @BeforeEach
    void setUp() {
        db = new RecordingDatabase(SQLDialect.MYSQL);
        repository = new JooqActivityRepository(db.dsl(), new AesGcmCipher(KEY_32));
    }

    @Test
    @DisplayName("insert：location 落进 SET 子句并作为绑定值，不是被静默丢弃")
    void insertWritesLocation() {
        Activity activity = Activity.create(PublicId.random(), 100L, "社团之夜", "本周五晚", "大学生活动中心 301",
                50, 0, com.feige.v2.kernel.money.Money.ofMinor(0L, "CNY"),
                T0.plusSeconds(86_400), T0.plusSeconds(90_000), null, T0, null);

        repository.insert(activity);

        assertThat(db.lastSql()).as("location 必须在 INSERT 的列集里").contains("`location`");
        assertThat(db.lastBindings()).contains("大学生活动中心 301");
    }

    @Test
    @DisplayName("findById：SELECT 投影含 location，map 读回聚合字段（读侧不落空）")
    void findByIdReadsLocation() {
        PublicId id = PublicId.random();
        PublicId cover = PublicId.random();
        Field<?>[] fields = RecordingDatabase.fields(
                field(name("id"), byte[].class),
                field(name("tenant_id"), Long.class),
                field(name("title"), String.class),
                field(name("body_ciphertext"), byte[].class),
                field(name("location"), String.class),
                field(name("cover_media_id"), byte[].class),
                field(name("kind"), String.class),
                field(name("capacity"), Integer.class),
                field(name("waitlist_capacity"), Integer.class),
                field(name("signed_up_count"), Integer.class),
                field(name("fee_minor"), Long.class),
                field(name("currency"), String.class),
                field(name("start_at"), LocalDateTime.class),
                field(name("end_at"), LocalDateTime.class),
                field(name("signup_deadline_at"), LocalDateTime.class),
                field(name("state"), String.class),
                field(name("version"), Long.class),
                field(name("settled_at"), LocalDateTime.class));
        db.enqueueRows(fields, new Object[] {PlatformValues.bytes(id), 100L, "社团之夜", null,
                "大学生活动中心 301", PlatformValues.bytes(cover), Activity.KIND_SIGNUP, 50, 0, 0, 0L, "CNY",
                LocalDateTime.ofInstant(T0.plusSeconds(86_400), ZoneOffset.UTC),
                LocalDateTime.ofInstant(T0.plusSeconds(90_000), ZoneOffset.UTC), null,
                Activity.STATE_OPEN, 1L, null});

        Activity read = repository.findById(id).orElseThrow();

        assertThat(db.lastSql()).as("SELECT 投影必须包含 location/cover_media_id 列")
                .contains("`location`").contains("`cover_media_id`");
        assertThat(read.location()).isEqualTo("大学生活动中心 301");
        assertThat(read.coverMediaId()).isEqualTo(cover);
    }

    @Test
    @DisplayName("updateCopy：只写 title/body_ciphertext/location/cover_media_id + version，UPDATE 带 id 与 expectedVersion")
    void updateCopyWritesOnlyTextFieldsUnderVersionLock() {
        PublicId id = PublicId.random();
        PublicId cover = PublicId.random();
        Activity current = Activity.create(id, 100L, "旧标题", "旧介绍", "旧地点", 50, 0,
                com.feige.v2.kernel.money.Money.ofMinor(0L, "CNY"),
                T0.plusSeconds(86_400), T0.plusSeconds(90_000), null, T0, null);

        assertThat(repository.updateCopy(current.withCopy("新标题", "新介绍", "新地点", cover), current.version()))
                .isTrue();

        assertThat(db.lastSql())
                .contains("`title`").contains("`body_ciphertext`").contains("`location`")
                .contains("`cover_media_id`").contains("`version`")
                .doesNotContain("`capacity`").doesNotContain("`fee_minor`").doesNotContain("`start_at`")
                .contains("`version` = ?");
        assertThat(db.lastBindings()).contains("新标题").contains("新地点");
    }

    @Test
    @DisplayName("updateState：取消只写 state + settled_at + version，WHERE 带 id 与 expectedVersion")
    void updateStateWritesOnlyStateUnderVersionLock() {
        PublicId id = PublicId.random();
        Activity current = Activity.create(id, 100L, "社团之夜", "本周五晚", "301", 50, 0,
                com.feige.v2.kernel.money.Money.ofMinor(0L, "CNY"),
                T0.plusSeconds(86_400), T0.plusSeconds(90_000), null, T0, null);

        assertThat(repository.updateState(current.cancelled(), current.version())).isTrue();

        assertThat(db.lastSql())
                .contains("`state`").contains("`settled_at`").contains("`version`").contains("`id`")
                .doesNotContain("`title`").doesNotContain("`capacity`").doesNotContain("`signed_up_count`");
        assertThat(db.lastBindings()).contains(Activity.STATE_CANCELLED).contains(current.version() + 1);
    }

    @Test
    @DisplayName("updateState：结算同语句写 settled_at，状态与封账时刻不拆成两条 UPDATE")
    void updateStateWritesSettledAtForSettlement() {
        PublicId id = PublicId.random();
        Activity current = Activity.create(id, 100L, "社团之夜", "本周五晚", "301", 50, 0,
                com.feige.v2.kernel.money.Money.ofMinor(0L, "CNY"),
                T0.plusSeconds(86_400), T0.plusSeconds(90_000), null, T0, null);
        Instant settledAt = T0.plusSeconds(95_000);

        assertThat(repository.updateState(current.settled(settledAt), current.version())).isTrue();

        assertThat(db.lastSql())
                .contains("`state`").contains("`settled_at`").contains("`version`").contains("`id`")
                .doesNotContain("`title`").doesNotContain("`capacity`");
        assertThat(db.lastBindings()).contains(Activity.STATE_SETTLED)
                .contains(LocalDateTime.ofInstant(settledAt, ZoneOffset.UTC));
    }
}
