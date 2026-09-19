package com.feige.v2.infrastructure.db.social;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;
import static org.jooq.impl.DSL.field;
import static org.jooq.impl.DSL.name;

import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.Locale;

import org.jooq.Field;
import org.jooq.SQLDialect;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.feige.v2.infrastructure.db.UuidBytes;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.error.V2Exception;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.social.domain.FollowFact;

/**
 * {@link JooqFollowRepository} 的 SQL 与映射断言：主键 (follower, followee) 下的
 * 插入/重放/CAS 复活/取关，以及 followId 的确定性合成。
 */
class JooqFollowRepositoryTest {

    private static final Field<Long> TENANT_ID = field(name("tenant_id"), Long.class);
    private static final Field<byte[]> FOLLOWER_ID = field(name("follower_id"), byte[].class);
    private static final Field<byte[]> FOLLOWEE_ID = field(name("followee_id"), byte[].class);
    private static final Field<LocalDateTime> CREATED_AT = field(name("created_at"), LocalDateTime.class);
    private static final Field<LocalDateTime> REVOKED_AT = field(name("revoked_at"), LocalDateTime.class);

    private static final Field<?>[] ROW = {TENANT_ID, FOLLOWER_ID, FOLLOWEE_ID, CREATED_AT, REVOKED_AT};

    private static final Instant T0 = Instant.parse("2026-09-19T02:00:00Z");
    private static final LocalDateTime UTC_T0 = LocalDateTime.ofInstant(T0, ZoneOffset.UTC);
    private static final long TENANT = 7301L;

    private final RecordingDatabase db = new RecordingDatabase(SQLDialect.MYSQL);
    private final JooqFollowRepository repository = new JooqFollowRepository(db.dsl());

    private FollowFact fact() {
        return FollowFact.follow(PublicId.random(), PublicId.random(), PublicId.random(), TENANT, T0, "profile");
    }

    @Test
    @DisplayName("insertIfNew：4 列绑定（无 followId/source 列），首插返回事实本身")
    void insertIfNewBindsNaturalKey() {
        FollowFact fact = fact();

        assertThat(repository.insertIfNew(fact)).contains(fact);

        assertThat(db.lastSql().toLowerCase(Locale.ROOT)).startsWith("insert into `follow_fact`");
        Object[] bindings = db.lastBindings();
        assertThat(bindings[0]).isEqualTo(TENANT);
        assertThat(bindings[1]).isEqualTo(UuidBytes.toBytes(fact.followerId().uuid()));
        assertThat(bindings[2]).isEqualTo(UuidBytes.toBytes(fact.followeeId().uuid()));
        assertThat(bindings[3]).isEqualTo(UTC_T0);
    }

    @Test
    @DisplayName("撞主键且关系生效中：返回 empty（幂等重放），不重复计数")
    void duplicateActiveRelationMeansReplay() {
        FollowFact fact = fact();
        db.enqueueDuplicateKey("PRIMARY");
        db.enqueueRows(ROW, new Object[] {TENANT, UuidBytes.toBytes(fact.followerId().uuid()),
                UuidBytes.toBytes(fact.followeeId().uuid()), UTC_T0, null});

        assertThat(repository.insertIfNew(fact)).isEmpty();
        assertThat(db.statementCount()).as("重读后即返回，不再写库").isEqualTo(2);
    }

    @Test
    @DisplayName("撞主键且已取关：CAS 复活（WHERE revoked_at IS NOT NULL），保持原 createdAt")
    void revokedRelationIsReactivatedViaCas() {
        FollowFact fact = fact();
        db.enqueueDuplicateKey("PRIMARY");
        db.enqueueRows(ROW, new Object[] {TENANT, UuidBytes.toBytes(fact.followerId().uuid()),
                UuidBytes.toBytes(fact.followeeId().uuid()), UTC_T0,
                LocalDateTime.ofInstant(T0.minusSeconds(60), ZoneOffset.UTC)});
        db.enqueueUpdateCount(1);

        FollowFact reactivated = repository.insertIfNew(fact).orElseThrow();

        assertThat(reactivated.active()).isTrue();
        assertThat(reactivated.revokedAt()).isNull();
        assertThat(reactivated.createdAt()).as("复活保持行的原始 createdAt").isEqualTo(T0);
        assertThat(db.wherePart()).contains("`revoked_at` is not null");
        assertThat(db.setPart()).contains("`revoked_at` = ?");
    }

    @Test
    @DisplayName("取关：按自然键 CAS（revoked_at IS NULL 谓词），0 行即冲突")
    void unfollowIsCasOnActiveState() {
        FollowFact active = fact();
        db.enqueueUpdateCount(0);

        assertThatExceptionOfType(V2Exception.class)
                .isThrownBy(() -> repository.update(active.followId(), active.unfollow(T0)))
                .satisfies(error -> assertThat(error.errorCode()).isEqualTo(ErrorCode.OPTIMISTIC_LOCK_CONFLICT));

        db.enqueueUpdateCount(1);
        FollowFact unfollowed = active.unfollow(T0.plusSeconds(30));
        repository.update(active.followId(), unfollowed);
        assertThat(db.wherePart()).contains("`revoked_at` is null");
        assertThat(db.lastBindings()[0])
                .isEqualTo(LocalDateTime.ofInstant(T0.plusSeconds(30), ZoneOffset.UTC));
    }

    @Test
    @DisplayName("connected：双向 EXISTS（left→right 或 right→left），只认未撤销事实")
    void connectedChecksBothDirections() {
        db.enqueueExists(false);
        assertThat(repository.connected(PublicId.random(), PublicId.random())).isFalse();
        assertThat(db.last().normalised()).contains("exists")
                .contains("`revoked_at` is null");
    }

    @Test
    @DisplayName("followersOf：followee 过滤 + follower keyset 游标 + limit+1；映射合成 followId")
    void followersPageKeysetOnFollower() {
        db.enqueueEmptySelect();
        String cursor = PublicId.random().value();
        var page = repository.followersOf(PublicId.random(), TENANT, cursor, 3);
        assertThat(page.items()).isEmpty();
        String sql = db.last().normalised();
        assertThat(sql).contains("`followee_id` = ?").contains("`follower_id` > ?");
        assertThat(db.lastBindings()[3]).isEqualTo(4L);
    }

    @Test
    @DisplayName("followerIdsOf：扇出批次有界（LIMIT 绑定调用方请求值）")
    void followerIdsAreBounded() {
        db.enqueueEmptySelect();
        assertThat(repository.followerIdsOf(PublicId.random(), 200)).isEmpty();
        assertThat(db.last().normalised()).contains("limit ?");
        assertThat(db.lastBindings()[1]).isEqualTo(200L);
    }

    @Test
    @DisplayName("合成 followId：同一自然键同一时刻恒等，不同时刻不同")
    void syntheticFollowIdIsDeterministic() {
        PublicId follower = PublicId.random();
        PublicId followee = PublicId.random();
        PublicId first = JooqFollowRepository.syntheticFollowId(follower, followee, T0);
        PublicId second = JooqFollowRepository.syntheticFollowId(follower, followee, T0);
        PublicId other = JooqFollowRepository.syntheticFollowId(follower, followee, T0.plusSeconds(1));

        assertThat(first).isEqualTo(second);
        assertThat(first).isNotEqualTo(other);
        assertThat(first.uuid().version()).isEqualTo(7);
    }
}
