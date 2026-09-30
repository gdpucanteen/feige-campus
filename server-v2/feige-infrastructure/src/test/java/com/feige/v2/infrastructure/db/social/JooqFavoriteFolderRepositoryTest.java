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

import com.feige.v2.contracts.tenant.ActiveTenant;
import com.feige.v2.contracts.tenant.ActorRole;
import com.feige.v2.infrastructure.db.UuidBytes;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.error.V2Exception;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.time.TimeProvider;
import com.feige.v2.social.domain.FavoriteFolder;

/**
 * {@link JooqFavoriteFolderRepository} 的 SQL 与映射断言：条目计数实时推导、软删清理条目指针、
 * 移动的有界解析与幂等。
 */
class JooqFavoriteFolderRepositoryTest {

    private static final Field<byte[]> ID = field(name("id"), byte[].class);
    private static final Field<Long> TENANT_ID = field(name("tenant_id"), Long.class);
    private static final Field<byte[]> ACCOUNT_ID = field(name("account_id"), byte[].class);
    private static final Field<String> NAME = field(name("name"), String.class);
    private static final Field<String> VISIBILITY = field(name("visibility"), String.class);
    private static final Field<LocalDateTime> CREATED_AT = field(name("created_at"), LocalDateTime.class);
    private static final Field<LocalDateTime> DELETED_AT = field(name("deleted_at"), LocalDateTime.class);
    private static final Field<Long> VERSION = field(name("version"), Long.class);
    private static final Field<Integer> ITEM_COUNT = field(name("item_count"), Integer.class);

    private static final Field<?>[] ROW = {ID, TENANT_ID, ACCOUNT_ID, NAME, VISIBILITY, CREATED_AT, DELETED_AT,
            VERSION, ITEM_COUNT};

    private static final Instant T0 = Instant.parse("2026-09-19T02:00:00Z");
    private static final LocalDateTime UTC_T0 = LocalDateTime.ofInstant(T0, ZoneOffset.UTC);
    private static final long TENANT = 7301L;

    private final RecordingDatabase db = new RecordingDatabase(SQLDialect.MYSQL);
    private final TimeProvider time = TimeProvider.fixed(T0);
    private final JooqFavoriteFolderRepository repository = new JooqFavoriteFolderRepository(db.dsl(),
            new JooqReactionRepository(db.dsl()), time);

    private FavoriteFolder folder() {
        return FavoriteFolder.create(PublicId.random(),
                new ActiveTenant(PublicId.random(), TENANT, TENANT, ActorRole.STUDENT, 1L, java.util.Set.of()),
                PublicId.random(), "默认收藏夹", T0);
    }

    @Test
    @DisplayName("findById 不回软删夹：读路径带 deleted_at IS NULL 谓词（论坛 P1-N4④）")
    void findByIdSkipsSoftDeleted() {
        // RecordingDatabase 不评估 WHERE 谓词：这里断言语句形状（软删过滤必须落在 SQL 里），
        // 谓词的真实行为由真库集成测试负责
        db.enqueueEmptySelect();

        assertThat(repository.findById(folder().folderId())).isEmpty();
        assertThat(db.last().normalised()).as("读路径必须带 deleted_at IS NULL 谓词")
                .contains("`deleted_at` is null");
    }

    @Test
    @DisplayName("插入：全列绑定 PRIVATE，条目计数不入列（由 favorite_item 推导）")
    void insertBindsFolderColumns() {
        FavoriteFolder folder = folder();
        repository.insert(folder);
        Object[] bindings = db.lastBindings();
        assertThat(bindings[4]).isEqualTo("PRIVATE");
        assertThat(bindings[6]).as("deleted_at 建夹时必须为 NULL").isNull();
        assertThat(bindings[7]).isEqualTo(1L);
    }

    @Test
    @DisplayName("更新 CAS：WHERE id + version + 未删除谓词，0 行即冲突")
    void updateIsCas() {
        FavoriteFolder folder = folder();
        FavoriteFolder renamed = folder.rename("新名字", folder.ownerId(), T0.plusSeconds(1));
        db.enqueueUpdateCount(1);

        repository.update(renamed, 1L);

        assertThat(db.wherePart()).contains("`version` = ?").contains("`deleted_at` is null");
        assertThat(db.setPart()).contains("`name` = ?").contains("`visibility` = ?");

        db.enqueueUpdateCount(0);
        assertThatExceptionOfType(V2Exception.class)
                .isThrownBy(() -> repository.update(renamed, 1L))
                .satisfies(error -> assertThat(error.errorCode()).isEqualTo(ErrorCode.OPTIMISTIC_LOCK_CONFLICT));
    }

    @Test
    @DisplayName("ownedBy：所有者 + 租户 + 未删除过滤；映射的 itemCount 来自子查询列")
    void ownedByMapsDerivedItemCount() {
        db.enqueueRows(ROW, new Object[] {UuidBytes.toBytes(PublicId.random().uuid()), TENANT,
                UuidBytes.toBytes(PublicId.random().uuid()), "夹一", "PRIVATE", UTC_T0, null, 2L, 12});

        var folders = repository.ownedBy(PublicId.random(), TENANT);
        assertThat(folders).hasSize(1);
        assertThat(folders.get(0).itemCount()).isEqualTo(12);
        assertThat(db.last().normalised()).contains("`deleted_at` is null");
    }

    @Test
    @DisplayName("删除：先清 favorite_item 指针再软删夹，软删带 CAS（未删除谓词）")
    void deleteClearsItemsThenSoftDeletes() {
        FavoriteFolder folder = folder();
        db.enqueueUpdateCount(1);

        repository.delete(folder.folderId());

        assertThat(db.statementCount()).isEqualTo(2);
        assertThat(db.executed().get(0).normalised()).startsWith("delete from `favorite_item`");
        assertThat(db.executed().get(1).normalised()).startsWith("update `favorite_folder`");
        assertThat(db.executed().get(1).bindings()[0])
                .isEqualTo(LocalDateTime.ofInstant(T0, ZoneOffset.UTC));

        db.enqueueUpdateCount(0);
        db.enqueueUpdateCount(0);
        assertThatExceptionOfType(V2Exception.class)
                .isThrownBy(() -> repository.delete(folder.folderId()))
                .satisfies(error -> assertThat(error.errorCode()).isEqualTo(ErrorCode.RESOURCE_NOT_FOUND));
    }

    @Test
    @DisplayName("moveToFolder：反应解析不到（目标夹为空）返回 false，不写任何行")
    void moveToFolderReturnsFalseWhenReactionNotFound() {
        db.enqueueEmptySelect();
        assertThat(repository.moveToFolder(PublicId.random(), PublicId.random(), PublicId.random())).isFalse();
        assertThat(db.statementCount()).as("解析 SELECT 后即返回").isEqualTo(1);
    }

    @Test
    @DisplayName("moveToFolder：解析到反应后 按 (from, content) 删 + (to, content) 插")
    void moveToFolderMovesItemRow() {
        PublicId fromFolder = PublicId.random();
        PublicId toFolder = PublicId.random();
        PublicId owner = PublicId.random();
        PublicId content = PublicId.random();
        // favoritesInFolder 的投影顺序 = 反应事实 8 列（无 folder 子查询列）
        db.enqueueRows(new Field<?>[] {TENANT_ID, field(name("account_id"), byte[].class),
                        field(name("target_type"), String.class), field(name("target_id"), byte[].class),
                        field(name("kind"), String.class), field(name("idempotency_key"), String.class),
                        field(name("created_at"), LocalDateTime.class), field(name("revoked_at"), LocalDateTime.class)},
                new Object[] {TENANT, UuidBytes.toBytes(owner.uuid()), "CONTENT", UuidBytes.toBytes(content.uuid()),
                        "FAVORITE", "actor:react:favorite:key-1", UTC_T0, null});
        db.enqueueUpdateCount(1);
        db.enqueueUpdateCount(1);

        PublicId reactionId = SocialValues.syntheticId("social-reaction:" + owner.value() + ":FAVORITE:"
                + content.value(), T0);
        boolean moved = repository.moveToFolder(reactionId, fromFolder, toFolder);

        assertThat(moved).isTrue();
        assertThat(db.executed().get(1).normalised()).startsWith("delete from `favorite_item`");
        assertThat(db.executed().get(2).normalised()).startsWith("insert into `favorite_item`");
    }

    @Test
    @DisplayName("同名夹插入撞唯一键：显式 1062 转 CONFLICT")
    void insertDuplicateSurfacesConflict() {
        db.enqueueDuplicateKey("PRIMARY");
        assertThatExceptionOfType(V2Exception.class)
                .isThrownBy(() -> repository.insert(folder()))
                .satisfies(error -> assertThat(error.errorCode()).isEqualTo(ErrorCode.CONFLICT));
    }
}
