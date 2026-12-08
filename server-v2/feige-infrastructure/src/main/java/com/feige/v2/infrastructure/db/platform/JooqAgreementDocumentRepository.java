package com.feige.v2.infrastructure.db.platform;

import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.platform.operation.AgreementDirectory;
import com.feige.v2.platform.operation.AgreementDocument;
import com.feige.v2.platform.operation.AgreementDocumentPage;
import com.feige.v2.platform.operation.AgreementPublishedRevision;
import com.feige.v2.platform.operation.AgreementRevisionPage;
import com.feige.v2.platform.operation.AgreementStore;
import com.feige.v2.platform.operation.AgreementWithdrawn;
import com.feige.v2.platform.operation.AgreementImageReferences;
import com.feige.v2.kernel.tx.UnitOfWork;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.infrastructure.db.UuidBytes;

import org.jooq.DSLContext;
import org.jooq.Condition;
import org.jooq.Field;
import org.jooq.Record;
import org.jooq.impl.DSL;
import org.jooq.exception.DataAccessException;

import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Arrays;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

/**
 * {@code agreement_document}（V109，GLOBAL）的 jOOQ 存储。
 *
 * <p>正文更新与状态机迁移均校验期望状态和行修订号：0 行受影响 = 行不存在
 * 或并发改动，由应用层回读最新态抛 CONFLICT（不把"被抢跑"谎报成业务错）。
 * 发布经共享工作单元同时更新在线行与插入 agreement_revision，审计仍由外层工作单元提交。
 */
public final class JooqAgreementDocumentRepository implements AgreementStore {

    private static final Field<String> DOC_KEY = DSL.field(DSL.name("doc_key"), String.class);
    private static final Field<String> TITLE = DSL.field(DSL.name("title"), String.class);
    private static final Field<String> CONTENT = DSL.field(DSL.name("content"), String.class);
    private static final Field<String> VERSION = DSL.field(DSL.name("version"), String.class);
    private static final Field<String> STATUS = DSL.field(DSL.name("status"), String.class);
    private static final Field<String> UPDATED_BY = DSL.field(DSL.name("updated_by"), String.class);
    private static final Field<LocalDateTime> UPDATED_AT = DSL.field(DSL.name("updated_at"), LocalDateTime.class);
    private static final Field<LocalDateTime> CREATED_AT = DSL.field(DSL.name("created_at"), LocalDateTime.class);
    private static final Field<Long> EDIT_REVISION = DSL.field(DSL.name("edit_revision"), Long.class);
    private static final Field<byte[]> REVISION_ID = DSL.field(DSL.name("id"), byte[].class);
    private static final Field<String> DOC_VERSION = DSL.field(DSL.name("doc_version"), String.class);
    private static final Field<byte[]> CONTENT_SHA256 = DSL.field(DSL.name("content_sha256"), byte[].class);
    private static final Field<String> PUBLISHED_BY = DSL.field(DSL.name("published_by"), String.class);
    private static final Field<LocalDateTime> PUBLISHED_AT = DSL.field(DSL.name("published_at"), LocalDateTime.class);
    private static final Field<String> SUMMARY = DSL.field(DSL.name("directory_summary"), String.class);
    private static final Field<String> CATEGORY = DSL.field(DSL.name("directory_category"), String.class);
    private static final Field<Integer> DISPLAY_ORDER = DSL.field(DSL.name("directory_order"), Integer.class);
    private static final Field<Boolean> PINNED = DSL.field(DSL.name("directory_pinned"), Boolean.class);
    private static final Field<Boolean> LISTED = DSL.field(DSL.name("directory_listed"), Boolean.class);
    private static final Field<String> REPLACEMENT = DSL.field(DSL.name("replacement_doc_key"), String.class);
    private static final org.jooq.Table<?> DOCUMENT = DSL.table(DSL.name("agreement_document"));
    private static final org.jooq.Table<?> ONLINE_DRAFT = DSL.table(DSL.name("agreement_online_draft"));
    private static final org.jooq.Table<?> REVISION_IMAGE = DSL.table(DSL.name("agreement_revision_image"));
    private static final Field<byte[]> IMAGE_REVISION = DSL.field(DSL.name("revision_id"), byte[].class);
    private static final Field<byte[]> MEDIA_ID = DSL.field(DSL.name("media_id"), byte[].class);
    private static final Field<String> SHA256 = DSL.field(DSL.name("sha256"), String.class);

    private final DSLContext dsl;
    private final UnitOfWork unitOfWork;

    public JooqAgreementDocumentRepository(DSLContext dsl, UnitOfWork unitOfWork) {
        this.dsl = Objects.requireNonNull(dsl, "dsl");
        this.unitOfWork = Objects.requireNonNull(unitOfWork, "unitOfWork");
    }

    @Override
    public AgreementDocumentPage listSummaries(String before, boolean publishedOnly, int limit, String category) {
        Condition boundary = before == null || before.isBlank() ? DSL.noCondition()
                : publishedOnly ? afterDirectoryCursor(before) : DOC_KEY.gt(before);
        Condition condition = publishedOnly
                ? boundary.and(STATUS.eq(AgreementDocument.Status.PUBLISHED.name())).and(LISTED.isTrue())
                : boundary;
        if (publishedOnly && category != null) condition = condition.and(CATEGORY.eq(category));
        var order = publishedOnly ? List.of(PINNED.desc(), DISPLAY_ORDER.asc(), DOC_KEY.asc())
                : List.of(DOC_KEY.asc());
        List<AgreementDocument.Summary> fetched = dsl.select(DOC_KEY, TITLE, VERSION, STATUS, UPDATED_BY,
                        UPDATED_AT, EDIT_REVISION, SUMMARY, CATEGORY, DISPLAY_ORDER, PINNED, LISTED)
                .from(DOCUMENT)
                .where(condition)
                .orderBy(order)
                .limit(limit + 1)
                .fetch(this::toSummary);
        boolean hasMore = fetched.size() > limit;
        List<AgreementDocument.Summary> page = hasMore ? fetched.subList(0, limit) : fetched;
        if (publishedOnly) {
            return new AgreementDocumentPage(page, hasMore ? directoryCursor(page.getLast()) : null, hasMore);
        }
        java.util.Map<String, Long> draftRevisions = page.isEmpty() ? java.util.Map.of()
                : dsl.select(DOC_KEY, EDIT_REVISION).from(ONLINE_DRAFT)
                    .where(DOC_KEY.in(page.stream().map(AgreementDocument.Summary::docKey).toList()))
                    .fetchMap(DOC_KEY, EDIT_REVISION);
        List<AgreementDocument.Summary> items = page.stream()
                .map(row -> new AgreementDocument.Summary(row.docKey(), row.title(), row.version(),
                        row.status(), row.updatedBy(), row.updatedAt(), row.editRevision(),
                        draftRevisions.containsKey(row.docKey()), draftRevisions.get(row.docKey()), row.directory()))
                .toList();
        return new AgreementDocumentPage(items, hasMore ? items.get(items.size() - 1).docKey() : null, hasMore);
    }

    private static String directoryCursor(AgreementDocument.Summary row) {
        return (row.directory().pinned() ? "1" : "0") + "." + row.directory().displayOrder() + "." + row.docKey();
    }

    private Condition afterDirectoryCursor(String cursor) {
        String[] parts = cursor.split("\\.", -1);
        if (parts.length == 1) {
            // An existing client may still carry a cursor returned before directory ordering was enabled.
            cursor = findSummaryByKey(cursor).map(JooqAgreementDocumentRepository::directoryCursor)
                    .orElse("0." + AgreementDirectory.DEFAULT.displayOrder() + "." + cursor);
            parts = cursor.split("\\.", -1);
        }
        boolean pinned = parts[0].equals("1");
        int position = Integer.parseInt(parts[1]);
        return (pinned ? PINNED.isFalse() : DSL.falseCondition())
                .or(PINNED.eq(pinned).and(DISPLAY_ORDER.gt(position)
                        .or(DISPLAY_ORDER.eq(position).and(DOC_KEY.gt(parts[2])))));
    }

    private AgreementDocument.Summary toSummary(Record row) {
        return new AgreementDocument.Summary(row.get(DOC_KEY), row.get(TITLE), row.get(VERSION),
                AgreementDocument.Status.valueOf(row.get(STATUS)), row.get(UPDATED_BY),
                toInstant(row.get(UPDATED_AT)), row.get(EDIT_REVISION), false, null, directory(row));
    }

    private static AgreementDirectory directory(Record row) {
        return new AgreementDirectory(row.get(SUMMARY), row.get(CATEGORY), row.get(DISPLAY_ORDER),
                row.get(PINNED), row.get(LISTED));
    }

    @Override
    public Optional<AgreementDocument.Summary> findSummaryByKey(String docKey) {
        return dsl.select(DOC_KEY, TITLE, VERSION, STATUS, UPDATED_BY, UPDATED_AT, EDIT_REVISION,
                        SUMMARY, CATEGORY, DISPLAY_ORDER, PINNED, LISTED)
                .from(DOCUMENT)
                .where(DOC_KEY.eq(docKey))
                .limit(1)
                .fetchOptional(this::toSummary);
    }

    @Override
    public Optional<AgreementWithdrawn.Replacement> findPublishedReplacement(String withdrawnDocKey) {
        var sourceKey = DSL.field(DSL.name("source", "doc_key"), String.class);
        var sourceStatus = DSL.field(DSL.name("source", "status"), String.class);
        var replacementKey = DSL.field(DSL.name("target", "doc_key"), String.class);
        var replacementTitle = DSL.field(DSL.name("target", "title"), String.class);
        var replacementStatus = DSL.field(DSL.name("target", "status"), String.class);
        return dsl.select(replacementKey, replacementTitle).from(DOCUMENT.as("source"))
                .join(DOCUMENT.as("target"))
                .on(replacementKey.eq(DSL.field(DSL.name("source", "replacement_doc_key"), String.class)))
                .where(sourceKey.eq(withdrawnDocKey).and(sourceStatus.eq(AgreementDocument.Status.OFFLINE.name()))
                        .and(replacementStatus.eq(AgreementDocument.Status.PUBLISHED.name())))
                .fetchOptional(row -> new AgreementWithdrawn.Replacement(row.value1(), row.value2()));
    }

    @Override
    public Optional<AgreementDocument> findByKey(String docKey) {
        var row = dsl.select(DOC_KEY, TITLE, CONTENT, VERSION, STATUS, UPDATED_BY, UPDATED_AT,
                        CREATED_AT, EDIT_REVISION, SUMMARY, CATEGORY, DISPLAY_ORDER, PINNED, LISTED)
                .from(DOCUMENT)
                .where(DOC_KEY.eq(docKey))
                .limit(1)
                .fetchOne();
        if (row == null) {
            return Optional.empty();
        }
        String content = row.get(CONTENT);
        if (content == null) {
            throw ErrorCode.INTERNAL_ERROR.of("agreement_document.content 为 NULL，违反 NOT NULL 约束");
        }
        return Optional.of(new AgreementDocument(
                row.get(DOC_KEY),
                row.get(TITLE),
                content,
                row.get(VERSION),
                AgreementDocument.Status.valueOf(row.get(STATUS)),
                row.get(UPDATED_BY),
                toInstant(row.get(UPDATED_AT)),
                toInstant(row.get(CREATED_AT)),
                row.get(EDIT_REVISION), directory(row)));
    }

    @Override
    public Optional<AgreementDocument> findOnlineDraft(String docKey) {
        return dsl.select(DOC_KEY, TITLE, CONTENT, VERSION, UPDATED_BY, UPDATED_AT,
                        CREATED_AT, EDIT_REVISION, SUMMARY, CATEGORY, DISPLAY_ORDER, PINNED, LISTED)
                .from(ONLINE_DRAFT)
                .where(DOC_KEY.eq(docKey))
                .fetchOptional()
                .map(row -> new AgreementDocument(row.get(DOC_KEY), row.get(TITLE), row.get(CONTENT),
                        row.get(VERSION), AgreementDocument.Status.DRAFT, row.get(UPDATED_BY),
                        toInstant(row.get(UPDATED_AT)), toInstant(row.get(CREATED_AT)),
                        row.get(EDIT_REVISION), directory(row)));
    }

    @Override
    public int saveOnlineDraft(String docKey, long expectedEditRevision, String title, String content,
                               String version, String updatedBy, Instant at, AgreementDirectory directory) {
        return unitOfWork.inTransaction(() -> {
            var main = dsl.select(STATUS, EDIT_REVISION)
                    .from(DSL.table(DSL.name("agreement_document")))
                    .where(DOC_KEY.eq(docKey)).forUpdate().fetchOne();
            if (main == null) return 0;
            var draft = dsl.select(EDIT_REVISION).from(ONLINE_DRAFT)
                    .where(DOC_KEY.eq(docKey)).forUpdate().fetchOne();
            if (draft == null) {
                if (!AgreementDocument.Status.PUBLISHED.name().equals(main.get(STATUS))
                        || main.get(EDIT_REVISION) != expectedEditRevision) return 0;
                return dsl.insertInto(ONLINE_DRAFT)
                        .set(DOC_KEY, docKey).set(TITLE, title).set(CONTENT, content)
                        .set(VERSION, version).set(EDIT_REVISION, expectedEditRevision + 1)
                        .set(SUMMARY, directory.summary()).set(CATEGORY, directory.category())
                        .set(DISPLAY_ORDER, directory.displayOrder()).set(PINNED, directory.pinned())
                        .set(LISTED, directory.listed())
                        .set(UPDATED_BY, updatedBy)
                        .set(UPDATED_AT, LocalDateTime.ofInstant(at, ZoneOffset.UTC))
                        .set(CREATED_AT, LocalDateTime.ofInstant(at, ZoneOffset.UTC))
                        .execute();
            }
            if (draft.get(EDIT_REVISION) != expectedEditRevision) return 0;
            return dsl.update(ONLINE_DRAFT).set(TITLE, title).set(CONTENT, content)
                    .set(VERSION, version).set(EDIT_REVISION, EDIT_REVISION.add(1L))
                    .set(SUMMARY, directory.summary()).set(CATEGORY, directory.category())
                    .set(DISPLAY_ORDER, directory.displayOrder()).set(PINNED, directory.pinned())
                    .set(LISTED, directory.listed())
                    .set(UPDATED_BY, updatedBy)
                    .set(UPDATED_AT, LocalDateTime.ofInstant(at, ZoneOffset.UTC))
                    .where(DOC_KEY.eq(docKey)).and(EDIT_REVISION.eq(expectedEditRevision)).execute();
        });
    }

    @Override
    public int publishOnlineDraft(String docKey, long expectedDraftRevision, String updatedBy, Instant at) {
        try {
            return unitOfWork.inTransaction(() -> {
                var main = dsl.select(STATUS, EDIT_REVISION)
                        .from(DSL.table(DSL.name("agreement_document")))
                        .where(DOC_KEY.eq(docKey)).forUpdate().fetchOne();
                if (main == null || (!AgreementDocument.Status.PUBLISHED.name().equals(main.get(STATUS))
                        && !AgreementDocument.Status.OFFLINE.name().equals(main.get(STATUS)))) return 0;
                var draft = dsl.select(TITLE, CONTENT, VERSION, EDIT_REVISION, SUMMARY, CATEGORY,
                                DISPLAY_ORDER, PINNED, LISTED).from(ONLINE_DRAFT)
                        .where(DOC_KEY.eq(docKey)).forUpdate().fetchOne();
                if (draft == null || draft.get(EDIT_REVISION) != expectedDraftRevision) return 0;
                int changed = dsl.update(DSL.table(DSL.name("agreement_document")))
                        .set(TITLE, draft.get(TITLE)).set(CONTENT, draft.get(CONTENT))
                        .set(VERSION, draft.get(VERSION))
                        .set(SUMMARY, draft.get(SUMMARY)).set(CATEGORY, draft.get(CATEGORY))
                        .set(DISPLAY_ORDER, draft.get(DISPLAY_ORDER)).set(PINNED, draft.get(PINNED))
                        .set(LISTED, draft.get(LISTED))
                        .set(STATUS, AgreementDocument.Status.PUBLISHED.name())
                        .setNull(REPLACEMENT)
                        .set(UPDATED_BY, updatedBy)
                        .set(UPDATED_AT, LocalDateTime.ofInstant(at, ZoneOffset.UTC))
                        .set(EDIT_REVISION, draft.get(EDIT_REVISION) + 1L)
                        .where(DOC_KEY.eq(docKey)).and(EDIT_REVISION.eq(main.get(EDIT_REVISION)))
                        .execute();
                if (changed == 0) return 0;
                byte[] revisionId = UuidBytes.toBytes(PublicId.random().uuid());
                dsl.insertInto(DSL.table(DSL.name("agreement_revision")))
                        .set(REVISION_ID, revisionId)
                        .set(DOC_KEY, docKey).set(DOC_VERSION, draft.get(VERSION))
                        .set(TITLE, draft.get(TITLE)).set(CONTENT, draft.get(CONTENT))
                        .set(SUMMARY, draft.get(SUMMARY)).set(CATEGORY, draft.get(CATEGORY))
                        .set(DISPLAY_ORDER, draft.get(DISPLAY_ORDER)).set(PINNED, draft.get(PINNED))
                        .set(LISTED, draft.get(LISTED))
                        .set(CONTENT_SHA256, contentDigest(draft.get(CONTENT)))
                        .set(PUBLISHED_BY, updatedBy)
                        .set(PUBLISHED_AT, LocalDateTime.ofInstant(at, ZoneOffset.UTC))
                        .execute();
                archiveImages(revisionId, draft.get(CONTENT));
                dsl.deleteFrom(ONLINE_DRAFT).where(DOC_KEY.eq(docKey)).execute();
                return changed;
            });
        } catch (DataAccessException duplicate) {
            if ("23000".equals(duplicate.sqlState())) {
                throw ErrorCode.CONFLICT.of("此协议版本号已发布过；请为新正文指定新的版本号");
            }
            throw duplicate;
        }
    }

    @Override
    public int insertDraft(AgreementDocument document) {
        return dsl.insertInto(DSL.table(DSL.name("agreement_document")))
                .set(DOC_KEY, document.docKey())
                .set(TITLE, document.title())
                .set(CONTENT, document.content())
                .set(VERSION, document.version())
                .set(SUMMARY, document.directory().summary()).set(CATEGORY, document.directory().category())
                .set(DISPLAY_ORDER, document.directory().displayOrder()).set(PINNED, document.directory().pinned())
                .set(LISTED, document.directory().listed())
                .set(STATUS, AgreementDocument.Status.DRAFT.name())
                .set(UPDATED_BY, document.updatedBy())
                .set(UPDATED_AT, LocalDateTime.ofInstant(document.updatedAt(), ZoneOffset.UTC))
                .set(CREATED_AT, LocalDateTime.ofInstant(document.createdAt(), ZoneOffset.UTC))
                .set(EDIT_REVISION, document.editRevision())
                .onDuplicateKeyIgnore()
                .execute();
    }

    @Override
    public AgreementRevisionPage listPublishedRevisions(String docKey, String before) {
        org.jooq.Condition condition = DOC_KEY.eq(docKey);
        if (before != null && !before.isBlank()) {
            condition = condition.and(REVISION_ID.lt(UuidBytes.toBytes(parseRevisionId(before).uuid())));
        }
        List<AgreementPublishedRevision> fetched = dsl.select(REVISION_ID, DOC_KEY, DOC_VERSION, TITLE,
                        PUBLISHED_BY, PUBLISHED_AT, SUMMARY, CATEGORY, DISPLAY_ORDER, PINNED, LISTED)
                .from(DSL.table(DSL.name("agreement_revision")))
                .where(condition)
                .orderBy(REVISION_ID.desc())
                .limit(101)
                .fetch()
                .map(row -> new AgreementPublishedRevision(
                        PublicId.of(UuidBytes.fromBytes(row.get(REVISION_ID))).value(),
                        row.get(DOC_KEY), row.get(DOC_VERSION), row.get(TITLE), "",
                        row.get(PUBLISHED_BY), toInstant(row.get(PUBLISHED_AT)), directory(row)));
        boolean hasMore = fetched.size() > 100;
        List<AgreementPublishedRevision> items = hasMore ? fetched.subList(0, 100) : fetched;
        return new AgreementRevisionPage(items,
                hasMore ? items.get(items.size() - 1).revisionId() : null, hasMore);
    }

    @Override
    public Optional<AgreementPublishedRevision> findPublishedRevision(String docKey, String revisionId) {
        PublicId id = parseRevisionId(revisionId);
        return dsl.select(REVISION_ID, DOC_KEY, DOC_VERSION, TITLE, CONTENT, CONTENT_SHA256,
                        PUBLISHED_BY, PUBLISHED_AT, SUMMARY, CATEGORY, DISPLAY_ORDER, PINNED, LISTED)
                .from(DSL.table(DSL.name("agreement_revision")))
                .where(DOC_KEY.eq(docKey).and(REVISION_ID.eq(UuidBytes.toBytes(id.uuid()))))
                .fetchOptional()
                .map(this::toRevision);
    }

    private AgreementPublishedRevision toRevision(org.jooq.Record row) {
        if (!Arrays.equals(contentDigest(row.get(CONTENT)), row.get(CONTENT_SHA256))) {
            throw ErrorCode.INTERNAL_ERROR.of("协议历史修订正文校验失败: " + row.get(DOC_KEY));
        }
        return new AgreementPublishedRevision(PublicId.of(UuidBytes.fromBytes(row.get(REVISION_ID))).value(),
                row.get(DOC_KEY), row.get(DOC_VERSION), row.get(TITLE), row.get(CONTENT),
                row.get(PUBLISHED_BY), toInstant(row.get(PUBLISHED_AT)), directory(row));
    }

    private static PublicId parseRevisionId(String revisionId) {
        try {
            return PublicId.of(java.util.UUID.fromString(revisionId));
        } catch (IllegalArgumentException invalid) {
            throw ErrorCode.VALIDATION_FAILED.of("revisionId 非法");
        }
    }

    @Override
    public int updateContent(String docKey, AgreementDocument.Status expectedFrom, long expectedEditRevision,
                             String title, String content, String version,
                             String updatedBy, Instant at, AgreementDirectory directory) {
        return dsl.update(DSL.table(DSL.name("agreement_document")))
                .set(TITLE, title)
                .set(CONTENT, content)
                .set(VERSION, version)
                .set(SUMMARY, directory.summary()).set(CATEGORY, directory.category())
                .set(DISPLAY_ORDER, directory.displayOrder()).set(PINNED, directory.pinned())
                .set(LISTED, directory.listed())
                .set(UPDATED_BY, updatedBy)
                .set(UPDATED_AT, LocalDateTime.ofInstant(at, ZoneOffset.UTC))
                .set(EDIT_REVISION, EDIT_REVISION.add(1L))
                .where(DOC_KEY.eq(docKey))
                .and(STATUS.eq(expectedFrom.name()))
                .and(EDIT_REVISION.eq(expectedEditRevision))
                .execute();
    }

    @Override
    public int transitionStatus(String docKey, AgreementDocument.Status expectedFrom, long expectedEditRevision,
                                AgreementDocument.Status target, String updatedBy, Instant at) {
        if (target != AgreementDocument.Status.OFFLINE) {
            throw new IllegalArgumentException("发布必须通过 publishAndArchive 原子写入快照");
        }
        return dsl.update(DSL.table(DSL.name("agreement_document")))
                .set(STATUS, target.name())
                .set(UPDATED_BY, updatedBy)
                .set(UPDATED_AT, LocalDateTime.ofInstant(at, ZoneOffset.UTC))
                .set(EDIT_REVISION, EDIT_REVISION.add(1L))
                .where(DOC_KEY.eq(docKey))
                .and(STATUS.eq(expectedFrom.name()))
                .and(EDIT_REVISION.eq(expectedEditRevision))
                .execute();
    }

    @Override
    public int withdraw(String docKey, long expectedEditRevision, String updatedBy, Instant at,
                        String replacementDocKey) {
        if (replacementDocKey == null) {
            return transitionStatus(docKey, AgreementDocument.Status.PUBLISHED, expectedEditRevision,
                    AgreementDocument.Status.OFFLINE, updatedBy, at);
        }
        return unitOfWork.inTransaction(() -> {
            // A replacement may lose visibility concurrently. Both writes take the same row-lock order.
            var states = dsl.select(DOC_KEY, STATUS).from(DOCUMENT).where(DOC_KEY.in(docKey, replacementDocKey))
                    .orderBy(DOC_KEY.asc()).forUpdate().fetchMap(DOC_KEY, STATUS);
            if (!AgreementDocument.Status.PUBLISHED.name().equals(states.get(replacementDocKey))) {
                throw ErrorCode.CONFLICT.of("替代文档须为当前已发布的规则");
            }
            return dsl.update(DOCUMENT).set(STATUS, AgreementDocument.Status.OFFLINE.name())
                    .set(REPLACEMENT, replacementDocKey).set(UPDATED_BY, updatedBy)
                    .set(UPDATED_AT, LocalDateTime.ofInstant(at, ZoneOffset.UTC))
                    .set(EDIT_REVISION, EDIT_REVISION.add(1L))
                    .where(DOC_KEY.eq(docKey).and(STATUS.eq(AgreementDocument.Status.PUBLISHED.name()))
                            .and(EDIT_REVISION.eq(expectedEditRevision)))
                    .execute();
        });
    }

    @Override
    public int publishAndArchive(String docKey, AgreementDocument.Status expectedFrom,
                                 long expectedEditRevision, String updatedBy, Instant at) {
        try {
            return unitOfWork.inTransaction(() -> {
                int changed = dsl.update(DSL.table(DSL.name("agreement_document")))
                        .set(STATUS, AgreementDocument.Status.PUBLISHED.name())
                        .setNull(REPLACEMENT)
                        .set(UPDATED_BY, updatedBy)
                        .set(UPDATED_AT, LocalDateTime.ofInstant(at, ZoneOffset.UTC))
                        .set(EDIT_REVISION, EDIT_REVISION.add(1L))
                        .where(DOC_KEY.eq(docKey))
                        .and(STATUS.eq(expectedFrom.name()))
                        .and(EDIT_REVISION.eq(expectedEditRevision))
                        .execute();
                if (changed == 0) {
                    return 0;
                }
                AgreementDocument published = findByKey(docKey)
                        .orElseThrow(() -> ErrorCode.INTERNAL_ERROR.of("发布后协议文档丢失: " + docKey));
                byte[] revisionId = UuidBytes.toBytes(PublicId.random().uuid());
                dsl.insertInto(DSL.table(DSL.name("agreement_revision")))
                        .set(DSL.field(DSL.name("id"), byte[].class),
                                revisionId)
                        .set(DOC_KEY, docKey)
                        .set(DSL.field(DSL.name("doc_version"), String.class), published.version())
                        .set(TITLE, published.title())
                        .set(CONTENT, published.content())
                        .set(SUMMARY, published.directory().summary()).set(CATEGORY, published.directory().category())
                        .set(DISPLAY_ORDER, published.directory().displayOrder())
                        .set(PINNED, published.directory().pinned()).set(LISTED, published.directory().listed())
                        .set(CONTENT_SHA256, contentDigest(published.content()))
                        .set(DSL.field(DSL.name("published_by"), String.class), updatedBy)
                        .set(DSL.field(DSL.name("published_at"), LocalDateTime.class),
                                LocalDateTime.ofInstant(at, ZoneOffset.UTC))
                        .execute();
                archiveImages(revisionId, published.content());
                return changed;
            });
        } catch (DataAccessException duplicate) {
            if ("23000".equals(duplicate.sqlState())) {
                throw ErrorCode.CONFLICT.of("此协议版本号已发布过；请为新正文指定新的版本号");
            }
            throw duplicate;
        }
    }

    private static Instant toInstant(LocalDateTime value) {
        return value == null ? null : value.toInstant(ZoneOffset.UTC);
    }

    private void archiveImages(byte[] revisionId, String content) {
        // Older unhosted images are rendered as alt text. New saves accept only hosted references.
        for (PublicId image : AgreementImageReferences.hostedIds(content)) {
            var media = DSL.table(DSL.name("media_object"));
            var id = DSL.field(DSL.name("id"), byte[].class);
            var row = dsl.select(SHA256).from(media).where(id.eq(UuidBytes.toBytes(image.uuid()))
                    .and(DSL.field(DSL.name("upload_purpose"), String.class).eq("AGREEMENT_IMAGE"))
                    .and(DSL.field(DSL.name("moderation_state"), String.class).eq("APPROVED"))
                    .and(DSL.field(DSL.name("quarantine"), Boolean.class).eq(false))
                    .and(DSL.field(DSL.name("deleted_at"), LocalDateTime.class).isNull())
                    .and(DSL.field(DSL.name("mime_type"), String.class).like("image/%")))
                    .forUpdate().fetchOne();
            if (row == null || row.get(SHA256) == null) {
                throw ErrorCode.VALIDATION_FAILED.of("规则图片不可用或尚未通过审核: " + image.value());
            }
            dsl.insertInto(REVISION_IMAGE).columns(IMAGE_REVISION, MEDIA_ID, SHA256)
                    .values(revisionId, UuidBytes.toBytes(image.uuid()), row.get(SHA256)).execute();
        }
    }

    @Override
    public boolean isCurrentPublicImage(PublicId mediaId, String sha256) {
        var revision = DSL.table(DSL.name("agreement_revision")).as("r");
        var document = DSL.table(DSL.name("agreement_document")).as("d");
        var revisionKey = DSL.field(DSL.name("r", "doc_key"), String.class);
        var documentKey = DSL.field(DSL.name("d", "doc_key"), String.class);
        return dsl.fetchExists(dsl.selectOne().from(REVISION_IMAGE)
                .join(revision).on(DSL.field(DSL.name("r", "id"), byte[].class).eq(IMAGE_REVISION))
                .join(document).on(documentKey.eq(revisionKey)
                        .and(DSL.field(DSL.name("d", "version"), String.class)
                                .eq(DSL.field(DSL.name("r", "doc_version"), String.class))))
                .where(MEDIA_ID.eq(UuidBytes.toBytes(mediaId.uuid())).and(SHA256.eq(sha256))
                        .and(DSL.field(DSL.name("d", "status"), String.class).eq("PUBLISHED"))));
    }

    @Override
    public boolean isArchivedImage(PublicId revisionId, PublicId mediaId, String sha256) {
        return dsl.fetchExists(dsl.selectOne().from(REVISION_IMAGE)
                .where(IMAGE_REVISION.eq(UuidBytes.toBytes(revisionId.uuid()))
                        .and(MEDIA_ID.eq(UuidBytes.toBytes(mediaId.uuid()))).and(SHA256.eq(sha256))));
    }

    private static byte[] contentDigest(String content) {
        if (content == null) {
            throw ErrorCode.INTERNAL_ERROR.of("协议历史修订正文缺失");
        }
        try {
            return MessageDigest.getInstance("SHA-256").digest(content.getBytes(StandardCharsets.UTF_8));
        } catch (NoSuchAlgorithmException impossible) {
            throw ErrorCode.INTERNAL_ERROR.of("SHA-256 不可用", impossible);
        }
    }
}
