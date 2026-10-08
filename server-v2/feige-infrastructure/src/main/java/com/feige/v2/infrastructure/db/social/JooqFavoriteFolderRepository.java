package com.feige.v2.infrastructure.db.social;

import static com.feige.v2.infrastructure.db.social.SocialValues.bytes;
import static com.feige.v2.infrastructure.db.social.SocialValues.duplicateKeyDetail;
import static com.feige.v2.infrastructure.db.social.SocialValues.id;
import static com.feige.v2.infrastructure.db.social.SocialValues.isDuplicateKey;
import static com.feige.v2.infrastructure.db.social.SocialValues.requireColumn;
import static com.feige.v2.infrastructure.db.social.SocialValues.requireFreshVersion;
import static com.feige.v2.infrastructure.db.social.SocialValues.requireInstant;
import static com.feige.v2.infrastructure.db.social.SocialValues.requireNextVersion;
import static com.feige.v2.infrastructure.db.social.SocialValues.requireWidth;
import static com.feige.v2.infrastructure.db.social.SocialValues.utc;
import static org.jooq.impl.DSL.field;
import static org.jooq.impl.DSL.name;
import static org.jooq.impl.DSL.table;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

import com.feige.v2.infrastructure.db.UuidBytes;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.social.domain.FavoriteFolder;
import com.feige.v2.social.domain.Reaction;
import com.feige.v2.social.domain.ReactionKind;
import com.feige.v2.social.domain.ReactionTargetType;
import com.feige.v2.social.port.FavoriteRepository;
import org.jooq.Condition;
import org.jooq.DSLContext;
import org.jooq.Field;
import org.jooq.Record;
import org.jooq.Table;

/**
 * {@code favorite_folder} + {@code favorite_item}（V1）的 jOOQ 仓储。
 *
 * <p>item_count / updated_at 没有列：item_count 由 favorite_item 实时 COUNT（删除夹内条目即回退，
 * 与聚合 removeItem 的算术一致），updated_at 以 created_at 还原（已登记进端口/表不匹配清单）。
 *
 * <p>删除是软删（deleted_at），条目指针随夹清空——favorite_item 的行只在夹语义内有效，
 * 留着它们会让"已删除收藏夹"仍可通过历史内容引用被探测。
 *
 * <p>{@link #moveToFolder}：favorite_item 没有反应引用列，因此先经
 * {@link JooqReactionRepository#favoritesInFolder}（有界：条目数 + 批次上限）解析出该反应指向的内容，
 * 再以 (from, content) DELETE + (to, content) INSERT 完成"移动"，PK 撞行即目标夹已含该条目，
 * 幂等返回 true。
 */
public final class JooqFavoriteFolderRepository implements FavoriteRepository {

    private static final Table<?> FOLDER = table(name("favorite_folder"));
    private static final Table<?> ITEM = table(name("favorite_item"));

    private static final Field<byte[]> ID = field(name("favorite_folder", "id"), byte[].class);
    private static final Field<Long> TENANT_ID = field(name("favorite_folder", "tenant_id"), Long.class);
    private static final Field<byte[]> ACCOUNT_ID = field(name("favorite_folder", "account_id"), byte[].class);
    private static final Field<String> NAME = field(name("favorite_folder", "name"), String.class);
    private static final Field<String> VISIBILITY = field(name("favorite_folder", "visibility"), String.class);
    private static final Field<LocalDateTime> CREATED_AT =
            field(name("favorite_folder", "created_at"), LocalDateTime.class);
    private static final Field<LocalDateTime> DELETED_AT =
            field(name("favorite_folder", "deleted_at"), LocalDateTime.class);
    private static final Field<Long> VERSION = field(name("favorite_folder", "version"), Long.class);

    private static final Field<Integer> ITEM_COUNT = field(
            "(select count(*) from favorite_item item where item.folder_id = {0})", Integer.class, ID);

    private static final Field<?>[] COLUMNS = {ID, TENANT_ID, ACCOUNT_ID, NAME, VISIBILITY, CREATED_AT, DELETED_AT,
            VERSION, ITEM_COUNT};

    static final int NAME_WIDTH = 64;
    /** 单次移动解析的反应扫描上限：收藏夹条目远达不到这个量，超出即拒绝而不是悄悄扫全表。 */
    static final int MOVE_SCAN_LIMIT = 500;

    private final DSLContext dsl;
    private final JooqReactionRepository reactions;
    private final com.feige.v2.kernel.time.TimeProvider time;

    public JooqFavoriteFolderRepository(DSLContext dsl, JooqReactionRepository reactions,
                                        com.feige.v2.kernel.time.TimeProvider time) {
        this.dsl = Objects.requireNonNull(dsl, "dsl");
        this.reactions = Objects.requireNonNull(reactions, "reactions");
        this.time = Objects.requireNonNull(time, "time");
    }

    @Override
    public void insert(FavoriteFolder folder) {
        Objects.requireNonNull(folder, "folder");
        requireFreshVersion(folder.lockVersion(), "收藏夹", folder.folderId());
        try {
            dsl.insertInto(FOLDER)
                    .set(ID, bytes(folder.folderId()))
                    .set(TENANT_ID, folder.tenantId())
                    .set(ACCOUNT_ID, bytes(folder.ownerId()))
                    .set(NAME, requireWidth(folder.name(), NAME_WIDTH, "name", "收藏夹"))
                    .set(VISIBILITY, folder.visibility().name())
                    .set(CREATED_AT, utc(folder.createdAt()))
                    .set(DELETED_AT, utc(null))
                    .set(VERSION, folder.lockVersion())
                    .execute();
        } catch (RuntimeException ex) {
            if (!isDuplicateKey(ex)) {
                throw ex;
            }
            throw ErrorCode.CONFLICT.of("收藏夹 " + folder.folderId() + " 已存在：" + duplicateKeyDetail(ex));
        }
    }

    @Override
    public void update(FavoriteFolder folder, long expectedLockVersion) {
        Objects.requireNonNull(folder, "folder");
        requireNextVersion(folder.lockVersion(), expectedLockVersion + 1, "收藏夹", folder.folderId());
        int affected = dsl.update(FOLDER)
                .set(NAME, requireWidth(folder.name(), NAME_WIDTH, "name", "收藏夹"))
                .set(VISIBILITY, folder.visibility().name())
                .set(VERSION, expectedLockVersion + 1)
                .where(ID.eq(bytes(folder.folderId())))
                .and(VERSION.eq(expectedLockVersion))
                .and(DELETED_AT.isNull())
                .execute();
        if (affected == 0) {
            throw ErrorCode.OPTIMISTIC_LOCK_CONFLICT.of("收藏夹 " + folder.folderId()
                    + " 乐观锁冲突：期望 version=" + expectedLockVersion);
        }
    }

    @Override
    public Optional<FavoriteFolder> findById(PublicId folderId) {
        Objects.requireNonNull(folderId, "folderId");
        // 软删夹一律不可读：ownedBy/update 都带 deleted_at 谓词，findById 是唯一漏网路径，
        // 导致已删夹 items 照常 200、收藏照常写入（论坛审查 2026-10-01 P1-N4④）。
        return fetchOne(ID.eq(bytes(folderId)).and(DELETED_AT.isNull()));
    }

    @Override
    public List<FavoriteFolder> ownedBy(PublicId ownerId, long tenantId) {
        Objects.requireNonNull(ownerId, "ownerId");
        return dsl.select(COLUMNS).from(FOLDER)
                .where(ACCOUNT_ID.eq(bytes(ownerId)))
                .and(TENANT_ID.eq(tenantId))
                .and(DELETED_AT.isNull())
                .orderBy(ID.asc())
                .fetch(this::map);
    }

    @Override
    public boolean moveToFolder(PublicId reactionId, PublicId fromFolderId, PublicId toFolderId) {
        Objects.requireNonNull(reactionId, "reactionId");
        Objects.requireNonNull(fromFolderId, "fromFolderId");
        Objects.requireNonNull(toFolderId, "toFolderId");
        if (fromFolderId.equals(toFolderId)) {
            return true;
        }
        // 有界解析：该夹（所有者）条目对应的 FAVORITE 反应，批次上限见 MOVE_SCAN_LIMIT。
        for (Reaction reaction : reactions.favoritesInFolder(fromFolderId, MOVE_SCAN_LIMIT)) {
            if (!reactionId.equals(reaction.reactionId())) {
                continue;
            }
            if (!reaction.active()) {
                return false;
            }
            int moved = dsl.deleteFrom(ITEM)
                    .where(field(name("folder_id"), byte[].class).eq(bytes(fromFolderId)))
                    .and(field(name("content_id"), byte[].class).eq(bytes(reaction.targetId())))
                    .and(field(name("target_type"), String.class).eq(reaction.targetType().name()))
                    .execute();
            try {
                dsl.insertInto(ITEM)
                        .set(field(name("folder_id"), byte[].class), bytes(toFolderId))
                        .set(field(name("tenant_id"), Long.class), reaction.tenantId())
                        .set(field(name("content_id"), byte[].class), bytes(reaction.targetId()))
                        .set(field(name("target_type"), String.class), reaction.targetType().name())
                        .set(field(name("created_at"), LocalDateTime.class), utc(time.now()))
                        .execute();
            } catch (RuntimeException ex) {
                // 目标夹已含该内容 = 移动幂等成立；其余写入失败照抛。
                if (!isDuplicateKey(ex)) {
                    throw ex;
                }
            }
            return moved > 0 || existsItem(toFolderId, reaction.targetId(), reaction.targetType());
        }
        return false;
    }

    @Override
    public void delete(PublicId folderId) {
        Objects.requireNonNull(folderId, "folderId");
        // 先清条目指针再软删夹：两步之间夹仍可见但已为空，不会出现"夹没了条目还在"。
        dsl.deleteFrom(ITEM).where(field(name("folder_id"), byte[].class).eq(bytes(folderId))).execute();
        int affected = dsl.update(FOLDER)
                .set(DELETED_AT, utc(time.now()))
                .set(VERSION, VERSION.add(1L))
                .where(ID.eq(bytes(folderId)))
                .and(DELETED_AT.isNull())
                .execute();
        if (affected == 0) {
            throw ErrorCode.RESOURCE_NOT_FOUND.of("收藏夹 " + folderId + " 不存在或已删除");
        }
    }

    private boolean existsItem(PublicId folderId, PublicId contentId, ReactionTargetType targetType) {
        return dsl.fetchExists(dsl.selectOne().from(ITEM)
                .where(field(name("folder_id"), byte[].class).eq(bytes(folderId)))
                .and(field(name("content_id"), byte[].class).eq(bytes(contentId)))
                .and(field(name("target_type"), String.class).eq(targetType.name())));
    }

    FavoriteFolder map(Record row) {
        PublicId folderId = requireColumn(id(row.get(ID)), "id", "收藏夹", null);
        return FavoriteFolder.restore(folderId,
                requireColumn(id(row.get(ACCOUNT_ID)), "account_id", "收藏夹", folderId),
                requireColumn(row.get(TENANT_ID), "tenant_id", "收藏夹", folderId),
                requireColumn(row.get(NAME), "name", "收藏夹", folderId),
                FavoriteFolder.Visibility.valueOf(requireColumn(row.get(VISIBILITY), "visibility", "收藏夹",
                        folderId)),
                row.get(ITEM_COUNT) == null ? 0 : row.get(ITEM_COUNT),
                requireInstant(row.get(CREATED_AT), "created_at", "收藏夹", folderId),
                // 表无 updated_at 列：以 created_at 还原。
                requireInstant(row.get(CREATED_AT), "created_at", "收藏夹", folderId),
                requireColumn(row.get(VERSION), "version", "收藏夹", folderId));
    }

    private Optional<FavoriteFolder> fetchOne(Condition condition) {
        return dsl.select(COLUMNS).from(FOLDER).where(condition).limit(1)
                .fetch(this::map).stream().findFirst();
    }
}
