package com.feige.v2.infrastructure.db.social;

import static org.assertj.core.api.Assertions.assertThat;
import static org.jooq.impl.DSL.field;
import static org.jooq.impl.DSL.name;

import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.Locale;
import java.util.Set;

import org.jooq.Field;
import org.jooq.SQLDialect;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.feige.v2.contracts.tenant.ActorRole;
import com.feige.v2.infrastructure.db.UuidBytes;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.social.domain.Reaction;
import com.feige.v2.social.domain.ReactionKind;
import com.feige.v2.social.domain.ReactionTargetType;

/**
 * {@link JooqReactionRepository} 的 SQL 与映射断言：uk_reaction 幂等、撤销的状态 CAS、
 * 计数推导、FAVORITE 反应与 favorite_item 的双写/清理。
 */
class JooqReactionRepositoryTest {

    private static final Field<Long> TENANT_ID = field(name("tenant_id"), Long.class);
    private static final Field<byte[]> ACCOUNT_ID = field(name("account_id"), byte[].class);
    private static final Field<String> TARGET_TYPE = field(name("target_type"), String.class);
    private static final Field<byte[]> TARGET_ID = field(name("target_id"), byte[].class);
    private static final Field<String> KIND = field(name("kind"), String.class);
    private static final Field<String> IDEMPOTENCY_KEY = field(name("idempotency_key"), String.class);
    private static final Field<LocalDateTime> CREATED_AT = field(name("created_at"), LocalDateTime.class);
    private static final Field<LocalDateTime> REVOKED_AT = field(name("revoked_at"), LocalDateTime.class);
    private static final Field<byte[]> FOLDER_ID = field(name("folder_id"), byte[].class);

    private static final Field<?>[] ROW = {TENANT_ID, ACCOUNT_ID, TARGET_TYPE, TARGET_ID, KIND, IDEMPOTENCY_KEY,
            CREATED_AT, REVOKED_AT, FOLDER_ID};

    private static final Instant T0 = Instant.parse("2026-09-19T02:00:00Z");
    private static final LocalDateTime UTC_T0 = LocalDateTime.ofInstant(T0, ZoneOffset.UTC);
    private static final long TENANT = 7301L;

    private final RecordingDatabase db = new RecordingDatabase(SQLDialect.MYSQL);
    private final JooqReactionRepository repository = new JooqReactionRepository(db.dsl());

    @Test
    @DisplayName("公开表态总数使用单条 SQL，并限定租户、目标类型与有效公开档位")
    void publicCountAggregatesInOneTenantScopedQuery() {
        db.enqueueRows(new Field<?>[] {field(name("count"), Long.class)}, new Object[] {4L});
        long count = repository.publicCount(TENANT, PublicId.random(), ReactionTargetType.COMMENT);
        assertThat(count).isEqualTo(4L);
        assertThat(db.statementCount()).isEqualTo(1);
        assertThat(db.last().normalised()).contains("target_type", "tenant_id", "revoked_at", "kind` in");
        assertThat(db.lastBindings()).contains(TENANT, "COMMENT", "LIKE", "THANKS", "AGREE", "INSIGHTFUL", "FUNNY", "SAD");
    }

    private Reaction like() {
        return Reaction.apply(PublicId.random(), PublicId.random(), ReactionTargetType.CONTENT,
                tenant(), TENANT, PublicId.random(), ReactionKind.LIKE, null, "actor:react:like:key-1", T0);
    }

    private static com.feige.v2.contracts.tenant.ActiveTenant tenant() {
        return new com.feige.v2.contracts.tenant.ActiveTenant(PublicId.random(), TENANT, TENANT, ActorRole.STUDENT,
                1L, Set.of());
    }

    @Test
    @DisplayName("insertIfNew：8 列绑定（无 id 列），幂等键落 idempotency_key 主键")
    void insertBindsFactColumns() {
        Reaction reaction = like();

        assertThat(repository.insertIfNew(reaction)).contains(reaction);
        assertThat(db.lastSql().toLowerCase(Locale.ROOT)).startsWith("insert into `content_reaction`");
        Object[] bindings = db.lastBindings();
        assertThat(bindings[2]).isEqualTo("CONTENT");
        assertThat(bindings[4]).isEqualTo("LIKE");
        assertThat(bindings[5]).isEqualTo("actor:react:like:key-1");
        assertThat(bindings[6]).isEqualTo(UTC_T0);
    }

    @Test
    @DisplayName("FAVORITE 反应：反应行写入后同步登记 favorite_item（folder_id, content_id）")
    void favoriteAlsoRegistersItem() {
        PublicId folderId = PublicId.random();
        Reaction favorite = Reaction.apply(PublicId.random(), PublicId.random(), ReactionTargetType.CONTENT,
                tenant(), TENANT, PublicId.random(), ReactionKind.FAVORITE, folderId, "actor:react:favorite:key-1",
                T0);

        assertThat(repository.insertIfNew(favorite)).contains(favorite);

        // 语句序：insert 事实 / 清本人其它夹的同目标条目（移动语义）/ 登记条目
        assertThat(db.statementCount()).isEqualTo(3);
        String purge = db.executed().get(1).normalised();
        assertThat(purge).as("移动语义：登记前必须清掉旧夹的行，否则条目变成 2 行而事实只有 1 条")
                .startsWith("delete from `favorite_item`");
        // favorite_item 没有所有者列，归属只能经 favorite_folder.account_id 定位——少这层 join 就是越权删。
        assertThat(purge).contains("`favorite_folder`").contains("`account_id`").contains("`folder_id` <> ?");
        // 绑定序：content_id / target_type / 所有者 account_id（子查询）/ 保留的那个夹
        Object[] purgeBindings = db.executed().get(1).bindings();
        assertThat(purgeBindings).as("四条绑定：目标、类型、所有者、保留夹").hasSize(4);
        assertThat(purgeBindings[0]).isEqualTo(UuidBytes.toBytes(favorite.targetId().uuid()));
        assertThat(purgeBindings[1]).isEqualTo("CONTENT");
        assertThat(purgeBindings[3]).as("folder_id <> ? 绑的正是请求指定的那个夹（只清其它夹）")
                .isEqualTo(UuidBytes.toBytes(folderId.uuid()));
        assertThat(db.executed().get(2).normalised()).startsWith("insert into `favorite_item`");
        Object[] itemBindings = db.executed().get(2).bindings();
        assertThat(itemBindings[0]).isEqualTo(UuidBytes.toBytes(folderId.uuid()));
        assertThat(itemBindings[2]).isEqualTo(UuidBytes.toBytes(favorite.targetId().uuid()));
    }

    @Test
    @DisplayName("撞 uk_reaction 且生效中：返回 empty（幂等重放），不再登记收藏条目")
    void duplicateActiveReactionMeansReplay() {
        Reaction reaction = like();
        db.enqueueDuplicateKey("uk_reaction");
        db.enqueueRows(ROW, rowOf(reaction, null));

        assertThat(repository.insertIfNew(reaction)).isEmpty();
        assertThat(db.statementCount()).isEqualTo(2);
    }

    @Test
    @DisplayName("撞 uk_reaction 且已撤销：状态 CAS 复活并回读该行")
    void revokedReactionIsReactivated() {
        Reaction reaction = like();
        db.enqueueDuplicateKey("uk_reaction");
        db.enqueueRows(ROW, rowOf(reaction, T0.minusSeconds(30)));
        db.enqueueUpdateCount(1);
        db.enqueueRows(ROW, rowOf(reaction, null));

        Reaction reactivated = repository.insertIfNew(reaction).orElseThrow();
        assertThat(reactivated.active()).isTrue();
        assertThat(db.executed().get(2).normalised()).contains("`revoked_at` is not null");
        assertThat(db.statementCount()).as("insert/重读/CAS/回读").isEqualTo(4);
    }

    @Test
    @DisplayName("撞 uk_reaction 且 FAVORITE 已生效：幂等重放同时补登记收藏条目（删夹→重建，论坛 P1-N4②）")
    void activeFavoriteReplayReRegistersItem() {
        PublicId folderId = PublicId.random();
        Reaction favorite = Reaction.apply(PublicId.random(), PublicId.random(), ReactionTargetType.CONTENT,
                tenant(), TENANT, PublicId.random(), ReactionKind.FAVORITE, folderId, "k-replay", T0);
        db.enqueueDuplicateKey("uk_reaction");
        db.enqueueRows(ROW, rowOf(favorite, null));

        assertThat(repository.insertIfNew(favorite)).isEmpty();
        assertThat(db.statementCount()).as("insert/重读/清旧夹/条目补登记").isEqualTo(4);
        assertThat(db.executed().get(2).normalised()).as("补登记前同样走移动语义")
                .startsWith("delete from `favorite_item`");
        assertThat(db.last().normalised()).as("重放路径也必须补写 favorite_item")
                .startsWith("insert into `favorite_item`");
    }

    @Test
    @DisplayName("撞 uk_reaction 且 FAVORITE 已撤销：复活后条目必须回到指定夹（论坛 P1-N4①）")
    void revokedFavoriteReactivationReRegistersItem() {
        PublicId folderId = PublicId.random();
        Reaction favorite = Reaction.apply(PublicId.random(), PublicId.random(), ReactionTargetType.CONTENT,
                tenant(), TENANT, PublicId.random(), ReactionKind.FAVORITE, folderId, "k-revive", T0);
        db.enqueueDuplicateKey("uk_reaction");
        db.enqueueRows(ROW, rowOf(favorite, T0.minusSeconds(30)));
        db.enqueueUpdateCount(1);
        // 队列对任何语句都消费：CAS 之后、回读之前的"清旧夹 + 条目登记"要显式各喂一个影响行数
        db.enqueueUpdateCount(1);
        db.enqueueUpdateCount(1);
        db.enqueueRows(ROW, rowOf(favorite, null));

        assertThat(repository.insertIfNew(favorite)).isPresent();
        // 语句序：insert / 重读 / CAS / 清旧夹 / 条目登记 / 回读——条目登记夹在 CAS 与回读之间
        assertThat(db.executed().get(3).normalised()).as("复活前按移动语义清旧夹")
                .startsWith("delete from `favorite_item`");
        assertThat(db.executed().get(4).normalised()).as("复活路径必须补写 favorite_item")
                .startsWith("insert into `favorite_item`");
        assertThat(db.executed().get(4).bindings()[0]).as("条目落调用方指定的夹")
                .isEqualTo(UuidBytes.toBytes(folderId.uuid()));
        assertThat(db.statementCount()).isEqualTo(6);
    }

    @Test
    @DisplayName("revoke：CAS 谓词 revoked_at IS NULL，0 行返回 false 且不动收藏条目")
    void revokeIsCasOnActiveState() {
        Reaction active = like();
        db.enqueueUpdateCount(0);
        assertThat(repository.revoke(active.targetId(), ReactionTargetType.CONTENT, active.actorId(),
                ReactionKind.LIKE, active.revoked(T0.plusSeconds(5)))).isFalse();

        Reaction favorite = Reaction.apply(PublicId.random(), PublicId.random(), ReactionTargetType.CONTENT,
                tenant(), TENANT, active.actorId(), ReactionKind.FAVORITE, PublicId.random(), "k2", T0);
        db.enqueueUpdateCount(1);
        assertThat(repository.revoke(favorite.targetId(), ReactionTargetType.CONTENT, favorite.actorId(),
                ReactionKind.FAVORITE, favorite.revoked(T0.plusSeconds(5)))).isTrue();
        assertThat(db.statementCount()).as("撤销成功后清理 favorite_item").isEqualTo(3);
        assertThat(db.last().normalised()).startsWith("delete from `favorite_item`");
    }

    @Test
    @DisplayName("tally 由事实推导：COUNT WHERE revoked_at IS NULL")
    void tallyCountsActiveFacts() {
        db.enqueueRows(new Field<?>[] {field(name("count(*)"), Integer.class)}, new Object[] {6});
        assertThat(repository.tally(PublicId.random(), ReactionTargetType.CONTENT, ReactionKind.LIKE)).isEqualTo(6L);
        assertThat(db.last().normalised()).contains("`revoked_at` is null");
    }

    @Test
    @DisplayName("读取映射：reactionId 按 (actor, target, kind, createdAt) 确定性合成，FAVORITE 回读收藏夹")
    void mapSynthesizesDeterministicId() {
        Reaction like = like();
        db.enqueueRows(ROW, rowOf(like, null));
        Reaction mapped = repository.findByTargetAndActor(like.targetId(), ReactionTargetType.CONTENT,
                like.actorId(), ReactionKind.LIKE).orElseThrow();
        assertThat(mapped.reactionId()).isEqualTo(expectedSyntheticId(like));
        assertThat(mapped.active()).isTrue();
        assertThat(mapped.folderId()).isNull();

        PublicId folderId = PublicId.random();
        Reaction favorite = Reaction.apply(PublicId.random(), PublicId.random(), ReactionTargetType.CONTENT,
                tenant(), TENANT, like.actorId(), ReactionKind.FAVORITE, folderId, "k-fav", T0);
        db.enqueueRows(ROW, rowOf(favorite, null));
        Reaction mappedFavorite = repository.findByTargetAndActor(favorite.targetId(), ReactionTargetType.CONTENT,
                favorite.actorId(), ReactionKind.FAVORITE).orElseThrow();
        assertThat(mappedFavorite.folderId()).isEqualTo(folderId);
    }

    private static PublicId expectedSyntheticId(Reaction reaction) {
        return SocialValues.syntheticId("social-reaction:" + reaction.actorId().value() + ":"
                + reaction.kind().name() + ":" + reaction.targetId().value(), reaction.createdAt());
    }

    @Test
    @DisplayName("收藏夹分页：以 favorite_item 为主表 join 反应事实，游标走 (created_at, content_id) 复合 keyset（B2）")
    void pageOfFolderJoinsItemTable() {
        db.enqueueEmptySelect();
        PublicId folderId = PublicId.random();
        PublicId tail = PublicId.random();
        // 收藏时间序与目标 ID 序无关，纯 content_id 游标会漏条目——复合 keyset（B2）
        String cursor = T0.plusSeconds(5).toEpochMilli() * 1000 + ":" + tail.value();
        var page = repository.pageOfFolder(folderId, PublicId.random(), cursor, 5);
        assertThat(page.items()).isEmpty();
        String sql = db.last().normalised();
        assertThat(sql).contains("from `favorite_item`").contains("join `content_reaction`");
        assertThat(sql).as("复合 keyset：created_at > ? OR (created_at = ? AND content_id > ?)")
                .contains("`i`.`created_at` > ?")
                .contains("`i`.`created_at` = ?")
                .contains("`i`.`content_id` > ?");
        Object[] bindings = db.lastBindings();
        assertThat(bindings[bindings.length - 1]).as("LIMIT 绑定").isEqualTo(6L);
        // 绑定序按 SQL 渲染顺序（ON 的 actor/target/kind 在 WHERE 前）——按值断言不钉位置
        assertThat(java.util.Arrays.stream(bindings).anyMatch(
                (Object b) -> b instanceof byte[] bytes && java.util.Arrays.equals(bytes, UuidBytes.toBytes(folderId.uuid()))))
                .as("夹归属谓词绑定在列").isTrue();
        assertThat(java.util.Arrays.stream(bindings).anyMatch(
                (Object b) -> java.time.LocalDateTime.ofInstant(T0.plusSeconds(5), java.time.ZoneOffset.UTC).equals(b)))
                .as("游标收藏时间（升序 keyset，绑定两次：< 与 =）").isTrue();
        assertThat(java.util.Arrays.stream(bindings).anyMatch(
                (Object b) -> b instanceof byte[] bytes && java.util.Arrays.equals(bytes, UuidBytes.toBytes(tail.uuid()))))
                .as("游标末位条目 content_id").isTrue();
    }

    @Test
    @DisplayName("收藏夹翻页游标 = created_at微秒:contentId——下一页从收藏时间序无缝续传（B2）")
    void pageOfFolderNextCursorIsComposite() {
        PublicId first = PublicId.random();
        PublicId second = PublicId.random();
        PublicId owner = PublicId.random();
        PublicId holder = PublicId.random();
        Reaction r1 = Reaction.apply(PublicId.random(), first, ReactionTargetType.CONTENT,
                tenant(), TENANT, owner, ReactionKind.FAVORITE, holder, "k-c1", T0);
        Reaction r2 = Reaction.apply(PublicId.random(), second, ReactionTargetType.CONTENT,
                tenant(), TENANT, owner, ReactionKind.FAVORITE, holder, "k-c2", T0.plusSeconds(7));
        Reaction r3 = Reaction.apply(PublicId.random(), PublicId.random(), ReactionTargetType.CONTENT,
                tenant(), TENANT, owner, ReactionKind.FAVORITE, holder, "k-c3", T0.plusSeconds(9));
        // cursor null → 不带 keyset 谓词；limit=2 < 行数触发 hasMore，游标取截断前末行
        db.enqueueRows(ROW, rowOf(r1, null), rowOf(r2, null), rowOf(r3, null));

        var page = repository.pageOfFolder(holder, owner, null, 2);

        assertThat(page.items()).hasSize(2);
        assertThat(page.hasMore()).isTrue();
        assertThat(page.nextCursor()).as("游标必须携带截断前末行（r2）的收藏时间")
                .isEqualTo(T0.plusSeconds(7).toEpochMilli() * 1000 + ":" + second.value());
    }

    private Object[] rowOf(Reaction reaction, Instant revokedAt) {
        return new Object[] {reaction.tenantId(), UuidBytes.toBytes(reaction.actorId().uuid()),
                reaction.targetType().name(), UuidBytes.toBytes(reaction.targetId().uuid()),
                reaction.kind().name(), reaction.scopedIdempotencyKey(),
                LocalDateTime.ofInstant(reaction.createdAt(), ZoneOffset.UTC),
                revokedAt == null ? null : LocalDateTime.ofInstant(revokedAt, ZoneOffset.UTC),
                reaction.folderId() == null ? null : UuidBytes.toBytes(reaction.folderId().uuid())};
    }
}
