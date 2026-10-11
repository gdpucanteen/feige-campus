package com.feige.v2.infrastructure.db.social;

import static com.feige.v2.infrastructure.db.social.SocialValues.bytes;
import static com.feige.v2.infrastructure.db.social.SocialValues.id;
import static com.feige.v2.infrastructure.db.social.SocialValues.isDuplicateKey;
import static com.feige.v2.infrastructure.db.social.SocialValues.requireColumn;
import static com.feige.v2.infrastructure.db.social.SocialValues.requireInstant;
import static com.feige.v2.infrastructure.db.social.SocialValues.utc;
import static org.jooq.impl.DSL.field;
import static org.jooq.impl.DSL.name;
import static org.jooq.impl.DSL.table;

import java.time.Instant;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

import com.feige.v2.infrastructure.db.UuidBytes;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.pagination.CursorPage;
import com.feige.v2.social.domain.CommentStatus;
import com.feige.v2.social.domain.Reaction;
import com.feige.v2.social.domain.ReactionKind;
import com.feige.v2.social.domain.ReactionTargetType;
import com.feige.v2.social.port.ReactionRepository;
import org.jooq.Condition;
import org.jooq.DSLContext;
import org.jooq.Field;
import org.jooq.Record;
import org.jooq.Table;

/**
 * {@code content_reaction}（V1）的 jOOQ 仓储。
 *
 * <p>幂等与计数：主键是 {@code idempotency_key}，另有
 * {@code uk_reaction (account_id, target_type, target_id, kind)}——"每 (actor, target, kind) 一行"。
 * 因此并发重复提交只有一条生效（1062 → 返回 empty）；取消/再反应都在同一行上以
 * {@code revoked_at} 的状态 CAS 完成（查影响行数），计数永远由
 * {@code COUNT(*) WHERE revoked_at IS NULL} 推导，不做读改写。
 *
 * <p>与领域模型的差异（已登记进端口/表不匹配清单）：聚合注释说"取消追加一条 active=false 的事实"，
 * V1 表的唯一键只允许每 (actor, target, kind) 一行，追加会被数据库拒绝——适配器退化为
 * 同行状态翻转，历史时刻仍由 {@code created_at/revoked_at} 保留。
 *
 * <p>{@code reactionId} 无列：按 {@link SocialValues#syntheticId} 从
 * (account, targetType, targetId, kind, createdAt) 确定性派生。FAVORITE 反应的 {@code folderId}
 * 由 {@code favorite_item × favorite_folder} 的相关子查询回读（按所有者过滤，LIMIT 1，
 * 同一内容被同一人收进多个文件夹时任取其一，条目归属仍以 favorite_item 行为准）。
 */
public final class JooqReactionRepository implements ReactionRepository {

    private static final Table<?> REACTION = table(name("content_reaction"));

    private static final Field<Long> TENANT_ID = field(name("content_reaction", "tenant_id"), Long.class);
    private static final Field<byte[]> ACCOUNT_ID = field(name("content_reaction", "account_id"), byte[].class);
    private static final Field<String> TARGET_TYPE = field(name("content_reaction", "target_type"), String.class);
    private static final Field<byte[]> TARGET_ID = field(name("content_reaction", "target_id"), byte[].class);
    private static final Field<String> KIND = field(name("content_reaction", "kind"), String.class);
    private static final Field<String> IDEMPOTENCY_KEY =
            field(name("content_reaction", "idempotency_key"), String.class);
    private static final Field<LocalDateTime> CREATED_AT =
            field(name("content_reaction", "created_at"), LocalDateTime.class);
    private static final Field<LocalDateTime> REVOKED_AT =
            field(name("content_reaction", "revoked_at"), LocalDateTime.class);

    /**
     * FAVORITE 反应回读收藏夹归属：必须按所有者过滤，否则会把别人文件夹里的同名内容算进来。
     *
     * <p>{@code order by} 是**承重**的，不是修饰：{@code favorite_item} 里同一目标可能因历史数据
     * 残留多行（换夹收藏旧缺陷，T8），没有排序的 {@code limit 1} 让归属变成 MySQL 的执行计划巧合——
     * 同一份数据两次读可以归到不同夹，取消收藏删哪一行也随之不定。移动语义把不变量收窄成
     * "本人该目标只有一行"之后，这一条排序是残留数据下的兜底确定性。
     */
    private static final Field<byte[]> FOLDER_ID = field(
            "(select i.folder_id from favorite_item i join favorite_folder f on f.id = i.folder_id "
                    + "and f.account_id = {0} where i.content_id = {1} "
                    + "order by i.created_at desc, i.folder_id desc limit 1)", byte[].class, ACCOUNT_ID,
            TARGET_ID).as("folder_id");

    private static final Field<?>[] COLUMNS = {TENANT_ID, ACCOUNT_ID, TARGET_TYPE, TARGET_ID, KIND,
            IDEMPOTENCY_KEY, CREATED_AT, REVOKED_AT, FOLDER_ID};

    private static final Table<?> FAVORITE_ITEM = table(name("favorite_item"));

    private final DSLContext dsl;

    public JooqReactionRepository(DSLContext dsl) {
        this.dsl = Objects.requireNonNull(dsl, "dsl");
    }

    @Override
    public Optional<Reaction> insertIfNew(Reaction reaction) {
        Objects.requireNonNull(reaction, "reaction");
        try {
            dsl.insertInto(REACTION)
                    .set(TENANT_ID, reaction.tenantId())
                    .set(ACCOUNT_ID, bytes(reaction.actorId()))
                    .set(TARGET_TYPE, reaction.targetType().name())
                    .set(TARGET_ID, bytes(reaction.targetId()))
                    .set(KIND, reaction.kind().name())
                    .set(IDEMPOTENCY_KEY, requireKey(reaction.scopedIdempotencyKey()))
                    .set(CREATED_AT, utc(reaction.createdAt()))
                    .set(REVOKED_AT, utc(reaction.revokedAt()))
                    .execute();
        } catch (RuntimeException ex) {
            if (!isDuplicateKey(ex)) {
                throw ex;
            }
            // (actor, target, kind) 已有行：生效中 = 幂等重放（empty）；已撤销 = CAS 复活。
            return reactivateOrReplay(reaction);
        }
        registerFavoriteItem(reaction);
        return Optional.of(reaction);
    }

    /** 生效中=幂等重放并补登记条目；已撤销则状态 CAS 复活、回读该行并补登记条目。 */
    private Optional<Reaction> reactivateOrReplay(Reaction reaction) {
        Record existing = selectByKey(reaction.actorId(), reaction.targetType(), reaction.targetId(),
                reaction.kind());
        if (existing == null) {
            throw ErrorCode.INTERNAL_ERROR.of("反应 " + reaction.reactionId() + " 报唯一键冲突后重读不到行："
                    + "数据库状态异常");
        }
        if (existing.get(REVOKED_AT) == null) {
            // 幂等重放（行仍生效）也要补登记条目：删夹→重建→再收藏时 reaction 行从未撤销，
            // 而 favorite_item 已随删夹清空——不补登记，条目永远不进新夹（论坛审查 2026-10-01 P1-N4②）。
            // registerFavoriteItem 幂等：条目仍在时撞条目唯一键→确认存在→no-op。
            registerFavoriteItem(reaction);
            return Optional.empty();
        }
        int affected = dsl.update(REACTION)
                .set(REVOKED_AT, (LocalDateTime) null)
                .where(ACCOUNT_ID.eq(bytes(reaction.actorId())))
                .and(TARGET_TYPE.eq(reaction.targetType().name()))
                .and(TARGET_ID.eq(bytes(reaction.targetId())))
                .and(KIND.eq(reaction.kind().name()))
                .and(REVOKED_AT.isNotNull())
                .execute();
        if (affected == 0) {
            throw ErrorCode.OPTIMISTIC_LOCK_CONFLICT.of("反应 " + reaction.reactionId()
                    + " 复活冲突：并发方先行变更");
        }
        // 复活必须回到调用方指定的夹：revoke 时条目已随之清理，复活不补登记 = 再收藏"成功"
        // 但条目从收藏夹消失（论坛审查 2026-10-01 P1-N4①）。
        registerFavoriteItem(reaction);
        return Optional.ofNullable(selectByKey(reaction.actorId(), reaction.targetType(), reaction.targetId(),
                reaction.kind())).map(JooqReactionRepository::map);
    }

    /**
     * FAVORITE 事实同步登记 favorite_item（收藏夹条目的唯一真源）。
     *
     * <p>V47 起条目带 target_type 维度：评论收藏同样是夹成员（论坛审查 2026-10-01 P1-N4③）。
     * 条目 PK (folder_id, target_type, content_id) 撞行说明"该夹已含该目标"——与本次反应一致，
     * 显式确认存在后按幂等成功处理。
     */
    private void registerFavoriteItem(Reaction reaction) {
        if (reaction.folderId() == null) {
            return;
        }
        // 移动语义（T8）：`uk_reaction` 不含 folder_id ⇒ 一个用户的一个目标只有一条生效 FAVORITE 事实，
        // 而条目表 PK 含 folder_id。不清旧夹就登记新夹，条目会变成"2 行 / 1 条事实"，取消收藏只删得掉
        // 一行，剩下那行既不在任何事实名下、又因为 existsInFolder 要求生效事实而永远删不掉。
        deleteFavoriteItems(reaction.actorId(), reaction.targetId(), reaction.targetType(),
                bytes(reaction.folderId()));
        try {
            dsl.insertInto(FAVORITE_ITEM)
                    .set(field(name("folder_id"), byte[].class), bytes(reaction.folderId()))
                    .set(field(name("tenant_id"), Long.class), reaction.tenantId())
                    .set(field(name("content_id"), byte[].class), bytes(reaction.targetId()))
                    .set(field(name("target_type"), String.class), reaction.targetType().name())
                    .set(field(name("created_at"), LocalDateTime.class), utc(reaction.createdAt()))
                    .execute();
        } catch (RuntimeException ex) {
            if (!isDuplicateKey(ex)) {
                throw ex;
            }
            if (!dsl.fetchExists(dsl.selectOne().from(FAVORITE_ITEM)
                    .where(field(name("folder_id"), byte[].class).eq(bytes(reaction.folderId())))
                    .and(field(name("content_id"), byte[].class).eq(bytes(reaction.targetId()))))) {
                throw ErrorCode.INTERNAL_ERROR.of("收藏条目 " + reaction.targetId() + " 报唯一键冲突后重读不到行："
                        + "数据库状态异常");
            }
        }
    }

    @Override
    public Optional<Reaction> findByTargetAndActor(PublicId targetId, ReactionTargetType targetType,
                                                   PublicId actorId, ReactionKind kind) {
        return Optional.ofNullable(selectByKey(actorId, targetType, targetId, kind))
                .map(JooqReactionRepository::map);
    }

    @Override
    public Optional<Reaction> findByTargetAndActorInFolder(PublicId targetId, ReactionTargetType targetType,
                                                           PublicId actorId, ReactionKind kind, PublicId folderId) {
        // FAVORITE 的收藏夹归属由调用方给定：条目表只登记 CONTENT，评论收藏走通用回读
        // 会在 map 里撞"FAVORITE 必须带收藏夹"不变量（论坛 P0-2 的根因）。
        return Optional.ofNullable(selectByKey(actorId, targetType, targetId, kind))
                .map(row -> map(row, folderId));
    }

    @Override
    public List<Reaction> activeBy(PublicId actorId, long tenantId, ReactionKind kind, int limit) {
        Objects.requireNonNull(actorId, "actorId");
        return dsl.select(COLUMNS).from(REACTION)
                .where(ACCOUNT_ID.eq(bytes(actorId)))
                .and(TENANT_ID.eq(tenantId))
                .and(KIND.eq(kind.name()))
                .and(REVOKED_AT.isNull())
                .orderBy(IDEMPOTENCY_KEY.asc())
                .limit(Math.max(1, limit))
                .fetch(JooqReactionRepository::map);
    }

    @Override
    public long tally(PublicId targetId, ReactionTargetType targetType, ReactionKind kind) {
        Objects.requireNonNull(targetId, "targetId");
        Integer count = dsl.selectCount().from(REACTION)
                .where(TARGET_TYPE.eq(targetType.name()))
                .and(TARGET_ID.eq(bytes(targetId)))
                .and(KIND.eq(kind.name()))
                .and(REVOKED_AT.isNull())
                .fetchOne(0, Integer.class);
        return count == null ? 0L : count;
    }

    @Override
    public boolean revoke(PublicId targetId, ReactionTargetType targetType, PublicId actorId, ReactionKind kind,
                          Reaction revoked) {
        Objects.requireNonNull(revoked, "revoked");
        int affected = dsl.update(REACTION)
                .set(REVOKED_AT, utc(revoked.revokedAt()))
                .where(ACCOUNT_ID.eq(bytes(actorId)))
                .and(TARGET_TYPE.eq(targetType.name()))
                .and(TARGET_ID.eq(bytes(targetId)))
                .and(KIND.eq(kind.name()))
                .and(REVOKED_AT.isNull())
                .execute();
        if (affected == 0) {
            return false;
        }
        unregisterFavoriteItem(revoked);
        return true;
    }

    private void unregisterFavoriteItem(Reaction revoked) {
        if (!revoked.kind().requiresFolder()) {
            return;
        }
        // 取消收藏按"本人 + 该目标"清，而不是按回读到的那一个 folder 清：回读的归属来自相关子查询，
        // 旧数据里同一个目标可能已经残留多行（T8），只删一行就是把孤儿留在夹里。全清同时也是自愈：
        // 修法上线前留下的孤儿，用户点一次"取消收藏"就干净了。
        deleteFavoriteItems(revoked.actorId(), revoked.targetId(), revoked.targetType(), null);
    }

    /**
     * 清掉该所有者在某一目标上的收藏条目；{@code keepFolderId} 非空时保留该夹（移动语义只清"其它夹"）。
     *
     * <p>必须经 {@code favorite_folder.account_id} 定位归属：{@code favorite_item} 没有 account_id 列，
     * 少了这层 join，删除条件就会命中**别人**收藏同一内容的那一行——那是越权删，不是清理。
     */
    private void deleteFavoriteItems(PublicId actorId, PublicId targetId, ReactionTargetType targetType,
                                     byte[] keepFolderId) {
        Field<byte[]> itemFolder = field(name("favorite_item", "folder_id"), byte[].class);
        Table<?> ownerFolder = table(name("favorite_folder")).as("f");
        Condition owned = itemFolder.in(dsl.select(field(name("f", "id"), byte[].class)).from(ownerFolder)
                .where(field(name("f", "account_id"), byte[].class).eq(bytes(actorId))));
        Condition predicate = field(name("favorite_item", "content_id"), byte[].class).eq(bytes(targetId))
                .and(field(name("favorite_item", "target_type"), String.class).eq(targetType.name()))
                .and(owned);
        if (keepFolderId != null) {
            predicate = predicate.and(itemFolder.ne(keepFolderId));
        }
        dsl.deleteFrom(FAVORITE_ITEM).where(predicate).execute();
    }

    @Override
    public boolean existsInFolder(PublicId folderId, PublicId targetId, ReactionTargetType targetType,
                                  PublicId actorId) {
        return dsl.fetchExists(dsl.selectOne().from(REACTION)
                .where(ACCOUNT_ID.eq(bytes(actorId)))
                .and(TARGET_TYPE.eq(targetType.name()))
                .and(TARGET_ID.eq(bytes(targetId)))
                .and(KIND.eq(ReactionKind.FAVORITE.name()))
                .and(REVOKED_AT.isNull())
                .andExists(dsl.selectOne().from(FAVORITE_ITEM)
                        .where(field(name("folder_id"), byte[].class).eq(bytes(folderId)))
                        .and(field(name("content_id"), byte[].class).eq(bytes(targetId)))
                        .and(field(name("target_type"), String.class).eq(targetType.name()))));
    }

    @Override
    public CursorPage<Reaction> pageOfFolder(PublicId folderId, PublicId actorId, String cursor, int limit) {
        Objects.requireNonNull(folderId, "folderId");
        byte[] folder = bytes(folderId);
        // 条目流以 favorite_item 为主表（文件夹成员资格的真源），反应事实按"所有者 + 目标内容"join；
        // FAVORITE 反应的 folderId 已知，不需要相关子查询回读。
        Condition inFolder = field(name("i", "folder_id"), byte[].class).eq(folder);
        Condition keyset = null;
        if (cursor != null && !cursor.isBlank()) {
            // 复合 keyset（B2）：条目按 (created_at, content_id) 升序，收藏时间与目标 ID 序无关，
            // 纯 content_id 游标在夹内条目超一页时漏条目。游标格式 epochMicros:contentId，对客户端不透明。
            int separator = cursor.indexOf(':');
            if (separator <= 0) {
                throw ErrorCode.VALIDATION_FAILED.of("收藏夹游标格式非法（应为 epochMicros:contentId）");
            }
            final java.time.Instant itemCreatedAt;
            try {
                itemCreatedAt = java.time.Instant.ofEpochSecond(
                        Long.parseLong(cursor.substring(0, separator)) / 1_000_000L,
                        Long.parseLong(cursor.substring(0, separator)) % 1_000_000L * 1_000L);
            } catch (NumberFormatException ex) {
                throw ErrorCode.VALIDATION_FAILED.of("收藏夹游标的收藏时间不是合法微秒时间戳");
            }
            PublicId tail = PublicId.parse(cursor.substring(separator + 1));
            Field<LocalDateTime> itemCreatedAtField =
                    field(name("i", "created_at"), LocalDateTime.class);
            Field<byte[]> itemContentId = field(name("i", "content_id"), byte[].class);
            keyset = itemCreatedAtField.gt(utc(itemCreatedAt))
                    .or(itemCreatedAtField.eq(utc(itemCreatedAt)).and(itemContentId.gt(UuidBytes.toBytes(tail.uuid()))));
        }
        if (keyset != null) {
            inFolder = inFolder.and(keyset);
        }
        int bounded = Math.max(1, limit);
        // 条目流以 favorite_item 为主表（文件夹成员资格的真源，V47 起带 target_type 维度），
        // 反应事实按"所有者 + 目标 + 类型"join；FAVORITE 反应的 folderId 已知，不需要相关子查询回读。
        // 评论条目要求评论本体可见（删除/举报折叠的评论不再出现在清单里）；内容条目无此谓词；
        // 商品条目（V65）无评论可 join，可见性闸在 FavoriteApplicationService 按
        // secondhand_listing 现状过滤，这里只负责放行行不落。
        List<Reaction> fetched = dsl.select(FOLDER_COLUMNS)
                .from(FAVORITE_ITEM.as("i"))
                .join(REACTION)
                .on(ACCOUNT_ID.eq(bytes(actorId)))
                .and(TARGET_ID.eq(field(name("i", "content_id"), byte[].class)))
                .and(TARGET_TYPE.eq(field(name("i", "target_type"), String.class)))
                .and(KIND.eq(ReactionKind.FAVORITE.name()))
                .and(REVOKED_AT.isNull())
                .leftJoin(table(name("content_comment")).as("c"))
                .on(field(name("c", "id"), byte[].class).eq(field(name("i", "content_id"), byte[].class)))
                .where(inFolder)
                .and(field(name("i", "target_type"), String.class).eq(ReactionTargetType.CONTENT.name())
                        .or(field(name("i", "target_type"), String.class)
                                .eq(ReactionTargetType.LISTING.name()))
                        .or(field(name("c", "status"), String.class).eq(CommentStatus.VISIBLE.name())))
                .orderBy(field(name("i", "created_at"), LocalDateTime.class).asc(),
                        field(name("i", "content_id"), byte[].class).asc())
                .limit(bounded + 1)
                .fetch(row -> mapWithFolder(row, folderId));
        // 游标带末行收藏时间：与 WHERE 复合谓词同一键序，下一页无缝续传（B2）。
        return SocialValues.pageOf(fetched, bounded,
                reaction -> reaction.createdAt().toEpochMilli() * 1000 + ":" + reaction.targetId().value());
    }

    @Override
    public CursorPage<Reaction> pageOfTarget(PublicId targetId, ReactionTargetType targetType, ReactionKind kind,
                                             String cursor, int limit) {
        Objects.requireNonNull(targetId, "targetId");
        Objects.requireNonNull(targetType, "targetType");
        Condition predicate = TARGET_ID.eq(bytes(targetId))
                .and(TARGET_TYPE.eq(targetType.name()))
                .and(REVOKED_AT.isNull());
        if (kind != null) {
            predicate = predicate.and(KIND.eq(kind.name()));
        }
        if (cursor != null && !cursor.isBlank()) {
            // 复合 keyset：流按 (created_at, account_id, kind) 倒序——同一行 (actor,target,kind) 唯一，
            // 三元组做键序可严格去重续传。游标格式 epochMicros:actorId:kind，对客户端不透明。
            String[] parts = cursor.split(":", 3);
            if (parts.length != 3) {
                throw ErrorCode.VALIDATION_FAILED.of("表态明细游标格式非法（应为 epochMicros:actorId:kind）");
            }
            final java.time.Instant tailCreatedAt;
            try {
                long micros = Long.parseLong(parts[0]);
                tailCreatedAt = java.time.Instant.ofEpochSecond(micros / 1_000_000L, micros % 1_000_000L * 1_000L);
            } catch (NumberFormatException ex) {
                throw ErrorCode.VALIDATION_FAILED.of("表态明细游标的时间不是合法微秒时间戳");
            }
            final PublicId tailActor;
            try {
                tailActor = PublicId.parse(parts[1]);
            } catch (RuntimeException ex) {
                throw ErrorCode.VALIDATION_FAILED.of("表态明细游标的操作者标识非法");
            }
            final ReactionKind tailKind;
            try {
                tailKind = ReactionKind.valueOf(parts[2]);
            } catch (IllegalArgumentException ex) {
                throw ErrorCode.VALIDATION_FAILED.of("表态明细游标的档位非法");
            }
            Field<LocalDateTime> createdAtField = CREATED_AT;
            Field<byte[]> actorField = ACCOUNT_ID;
            Field<String> kindField = KIND;
            predicate = predicate.and(createdAtField.lt(utc(tailCreatedAt))
                    .or(createdAtField.eq(utc(tailCreatedAt)).and(actorField.lt(UuidBytes.toBytes(tailActor.uuid()))))
                    .or(createdAtField.eq(utc(tailCreatedAt)).and(actorField.eq(UuidBytes.toBytes(tailActor.uuid())))
                            .and(kindField.lt(tailKind.name()))));
        }
        int bounded = Math.max(1, limit);
        List<Reaction> fetched = dsl.select(FOLDER_COLUMNS).from(REACTION)
                .where(predicate)
                .orderBy(CREATED_AT.desc(), ACCOUNT_ID.desc(), KIND.desc())
                .limit(bounded + 1)
                .fetch(row -> map(row, null));
        return SocialValues.pageOf(fetched, bounded,
                reaction -> reaction.createdAt().toEpochMilli() * 1000 + ":"
                        + reaction.actorId().value() + ":" + reaction.kind().name());
    }

    /** 折叠页投影：不含相关子查询列，folderId 由调用处以被分页的文件夹补齐。 */
    private static final Field<?>[] FOLDER_COLUMNS = {TENANT_ID, ACCOUNT_ID, TARGET_TYPE, TARGET_ID, KIND,
            IDEMPOTENCY_KEY, CREATED_AT, REVOKED_AT};

    /**
     * 包级可见：收藏夹"条目移动"用——解析指定夹（按所有者过滤）内条目对应的生效 FAVORITE 反应。
     * 有界：夹的条目数天然受限，再以 limit 硬兜底，绝不无界扫描。
     */
    java.util.List<Reaction> favoritesInFolder(PublicId folderId, int limit) {
        Objects.requireNonNull(folderId, "folderId");
        byte[] folder = bytes(folderId);
        return dsl.select(FOLDER_COLUMNS).from(REACTION)
                .where(ACCOUNT_ID.eq(field("(select f.account_id from favorite_folder f where f.id = {0})",
                        byte[].class, folder)))
                .and(KIND.eq(ReactionKind.FAVORITE.name()))
                .and(REVOKED_AT.isNull())
                .andExists(dsl.selectOne().from(FAVORITE_ITEM)
                        .where(field(name("folder_id"), byte[].class).eq(folder))
                        .and(field(name("content_id"), byte[].class).eq(TARGET_ID))
                        .and(field(name("target_type"), String.class).eq(TARGET_TYPE)))
                .orderBy(CREATED_AT.asc())
                .limit(Math.max(1, limit))
                .fetch(row -> mapWithFolder(row, folderId));
    }

    private Reaction mapWithFolder(Record row, PublicId folderId) {
        return map(row, folderId);
    }

    private Record selectByKey(PublicId actorId, ReactionTargetType targetType, PublicId targetId,
                               ReactionKind kind) {
        return dsl.select(COLUMNS).from(REACTION)
                .where(ACCOUNT_ID.eq(bytes(actorId)))
                .and(TARGET_TYPE.eq(targetType.name()))
                .and(TARGET_ID.eq(bytes(targetId)))
                .and(KIND.eq(kind.name()))
                .limit(1)
                .fetchOne();
    }

    static Reaction map(Record row) {
        return map(row, null);
    }

    /** @param presetFolderId 折叠页/条目移动等"文件夹已知"的读路径直接给定，免相关子查询列 */
    private static Reaction map(Record row, PublicId presetFolderId) {
        PublicId actorId = requireColumn(id(row.get(ACCOUNT_ID)), "account_id", "反应", null);
        PublicId targetId = requireColumn(id(row.get(TARGET_ID)), "target_id", "反应", actorId);
        String kindRaw = requireColumn(row.get(KIND), "kind", "反应", actorId);
        ReactionKind kind = ReactionKind.valueOf(kindRaw);
        Instant createdAt = requireInstant(row.get(CREATED_AT), "created_at", "反应", actorId);
        Instant revokedAt = SocialValues.instant(row.get(REVOKED_AT));
        byte[] folderRaw = null;
        if (kind.requiresFolder()) {
            folderRaw = presetFolderId != null ? bytes(presetFolderId) : row.get(FOLDER_ID);
        }
        return new Reaction(
                SocialValues.syntheticId("social-reaction:" + actorId.value() + ":" + kindRaw + ":"
                        + targetId.value(), createdAt),
                targetId,
                requireColumn(targetTypeOf(row.get(TARGET_TYPE)), "target_type", "反应", actorId),
                requireColumn(row.get(TENANT_ID), "tenant_id", "反应", actorId),
                actorId,
                kind,
                revokedAt == null,
                id(folderRaw),
                requireColumn(row.get(IDEMPOTENCY_KEY), "idempotency_key", "反应", actorId),
                createdAt,
                revokedAt);
    }

    private static ReactionTargetType targetTypeOf(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        return ReactionTargetType.valueOf(raw);
    }

    private static String requireKey(String key) {
        if (key == null || key.isBlank()) {
            throw ErrorCode.VALIDATION_FAILED.of("反应幂等键不得为空");
        }
        if (key.length() > 128) {
            throw ErrorCode.VALIDATION_FAILED.of("反应幂等键超过 128 字符列宽");
        }
        return key;
    }
}
