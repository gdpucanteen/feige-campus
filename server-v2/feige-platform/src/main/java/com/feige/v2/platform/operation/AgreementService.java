package com.feige.v2.platform.operation;

import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.time.TimeProvider;

import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.regex.Pattern;

/**
 * 协议/政策文档应用服务（V109）：列表、详情、改写、发布、下线。
 *
 * <p>状态机与可见性规则：
 * <ul>
 *   <li>{@code listAll(cursor, limit)} 给管理端：返回 doc_key 游标页（含 DRAFT/OFFLINE）；</li>
 *   <li>{@code getPublished(docKey)} 给 C 端公开读：只回 {@code PUBLISHED}；不存在或非
 *       PUBLISHED 一律 {@link ErrorCode#RESOURCE_NOT_FOUND}（404）——不向匿名调用者泄漏
 *       "这篇草稿存在"这一事实；</li>
 *   <li>{@code update()} 改写 DRAFT/OFFLINE；PUBLISHED 的改写存入独立草稿，
 *       线上正文继续可读；</li>
 *   <li>{@code publish()}：草稿或 OFFLINE → PUBLISHED，并原子保存只追加原文快照；
 *       已发布过的展示版本号不可复用；</li>
 *   <li>{@code offline()}：PUBLISHED → OFFLINE。</li>
 * </ul>
 *
 * <p>审计由交付层 {@code V2AdminAgreementController} 在同一工作单元中写入；
 * 任一写入失败时文档变更与审计一并回滚。
 */
public final class AgreementService {

    private static final Pattern DOC_KEY_PATTERN = Pattern.compile("[A-Z][A-Z0-9_-]{0,63}");

    private static final int MAX_TITLE = 128;
    private static final int MAX_VERSION = 32;
    private static final int MAX_CONTENT_BYTES_HINT = 64 * 1024;
    private static final AgreementContentSanitizer CONTENT_SANITIZER = new AgreementContentSanitizer();

    private final AgreementStore store;
    private final TimeProvider time;

    public AgreementService(AgreementStore store, TimeProvider time) {
        this.store = Objects.requireNonNull(store, "store");
        this.time = Objects.requireNonNull(time, "time");
    }

    /** 管理端列表（不含正文，keyset 分页）。 */
    public AgreementDocumentPage listAll(String before, int limit) {
        return listSummaries(before, false, limit, null);
    }

    /** 公开目录：只列已发布的文档摘要，不暴露草稿或下线文章。 */
    public AgreementDocumentPage listPublished(String before, int limit) {
        return listPublished(before, limit, null);
    }

    public AgreementDocumentPage listPublished(String before, int limit, String category) {
        String filter = category == null || category.isBlank() ? null : category.strip();
        if (filter != null && filter.length() > 48) {
            throw ErrorCode.VALIDATION_FAILED.of("规则分类不能超过 48 个字符");
        }
        return listSummaries(before, true, limit, filter);
    }

    /** 公开的单条摘要读取；草稿和下线文档按不存在处理。 */
    public Optional<AgreementDocument.Summary> findPublishedSummary(String docKey) {
        requireValidDocKey(docKey);
        return store.findSummaryByKey(docKey)
                .filter(summary -> summary.status() == AgreementDocument.Status.PUBLISHED);
    }

    private AgreementDocumentPage listSummaries(String before, boolean publishedOnly, int limit, String category) {
        if (limit < 1 || limit > 100) throw ErrorCode.VALIDATION_FAILED.of("limit 必须在 1 到 100 之间");
        if (before != null && !before.isBlank()) {
            String[] cursor = before.split("\\.", -1);
            if (publishedOnly && cursor.length == 3 && cursor[0].matches("[01]")
                    && cursor[1].matches("[0-9]{1,4}")) {
                requireValidDocKey(cursor[2]);
            } else {
                requireValidDocKey(before);
            }
        }
        return store.listSummaries(before, publishedOnly, limit, category);
    }

    /** 管理端详情（含正文）；不存在抛 404。 */
    public AgreementDocument getByKey(String docKey) {
        requireValidDocKey(docKey);
        return store.findOnlineDraft(docKey).or(() -> store.findByKey(docKey))
                .map(AgreementService::sanitizeContent)
                .orElseThrow(() -> ErrorCode.RESOURCE_NOT_FOUND.of("协议文档不存在: " + docKey));
    }

    public AgreementRevisionPage listPublishedRevisions(String docKey, String before) {
        requireValidDocKey(docKey);
        AgreementRevisionPage page = store.listPublishedRevisions(docKey, before);
        return new AgreementRevisionPage(page.items().stream().map(AgreementService::sanitizeRevision).toList(),
                page.nextCursor(), page.hasMore());
    }

    public AgreementPublishedRevision getPublishedRevision(String docKey, String revisionId) {
        requireValidDocKey(docKey);
        if (revisionId == null || revisionId.isBlank()) {
            throw ErrorCode.VALIDATION_FAILED.of("revisionId 不能为空");
        }
        return store.findPublishedRevision(docKey, revisionId)
                .map(AgreementService::sanitizeRevision)
                .orElseThrow(() -> ErrorCode.RESOURCE_NOT_FOUND.of("协议发布版本不存在"));
    }

    /** C 端公开读：只回 PUBLISHED；不存在或非 PUBLISHED 一律 404。 */
    public AgreementDocument getPublished(String docKey) {
        requireValidDocKey(docKey);
        Optional<AgreementDocument> row = store.findByKey(docKey);
        if (row.isPresent() && row.get().status() == AgreementDocument.Status.OFFLINE) {
            throw new AgreementWithdrawn(store.findPublishedReplacement(docKey));
        }
        if (row.isEmpty() || row.get().status() != AgreementDocument.Status.PUBLISHED) {
            throw ErrorCode.RESOURCE_NOT_FOUND.of("协议文档不存在或未发布: " + docKey);
        }
        return sanitizeContent(row.get());
    }

    /**
     * 改写 title/content/version。PUBLISHED 行生成独立草稿；已有草稿继续按修订号改写。
     * 写入时再次校验读取到的状态，阻止并发发布后旧草稿覆盖线上正文。
     *
     * @return 改写后的完整行
     */
    public AgreementDocument update(String docKey, String title, String content, String version,
                                    long expectedEditRevision, String updatedBy) {
        return update(docKey, title, content, version, expectedEditRevision, updatedBy, null);
    }

    public AgreementDocument update(String docKey, String title, String content, String version,
                                    long expectedEditRevision, String updatedBy, AgreementDirectory directory) {
        requireValidDocKey(docKey);
        if (expectedEditRevision < 0) {
            throw ErrorCode.VALIDATION_FAILED.of("editRevision 不能为负数");
        }
        String normalizedTitle = requireText(title, "标题", 1, MAX_TITLE);
        String normalizedContent = prepareContent(content);
        if (normalizedContent.isBlank()) {
            throw ErrorCode.VALIDATION_FAILED.of("正文清理后不能为空，请移除不支持的内容并补充文本或图片");
        }
        String normalizedVersion = requireText(version, "版本号", 1, MAX_VERSION);
        AgreementDocument existing = getByKey(docKey);
        if (existing.editRevision() != expectedEditRevision) {
            throw ErrorCode.CONFLICT.of("协议文档已有更新，请刷新后重试");
        }
        Instant now = time.now();
        AgreementDirectory nextDirectory = directory == null ? existing.directory() : directory;
        boolean onlineDraft = store.findByKey(docKey)
                .map(main -> main.status() == AgreementDocument.Status.PUBLISHED
                        || store.findOnlineDraft(docKey).isPresent())
                .orElse(false);
        int updated = onlineDraft
                ? store.saveOnlineDraft(docKey, expectedEditRevision, normalizedTitle,
                        normalizedContent, normalizedVersion, updatedBy, now, nextDirectory)
                : store.updateContent(docKey, existing.status(), expectedEditRevision,
                        normalizedTitle, normalizedContent, normalizedVersion, updatedBy, now, nextDirectory);
        if (updated == 0) {
            AgreementDocument latest = getByKey(docKey);
            throw ErrorCode.CONFLICT.of("协议文档状态或修订号已变更（当前 " + latest.status()
                    + "），请刷新后重试");
        }
        return getByKey(docKey);
    }

    /** 新建服务端生成稳定键的任意规则文章草稿。 */
    public AgreementDocument createArticle(String title, String content, String version, String createdBy) {
        return createArticle(title, content, version, createdBy, AgreementDirectory.DEFAULT);
    }

    public AgreementDocument createArticle(String title, String content, String version, String createdBy,
                                           AgreementDirectory directory) {
        String normalizedTitle = requireText(title, "标题", 1, MAX_TITLE);
        String normalizedContent = prepareContent(content);
        if (normalizedContent.isBlank()) {
            throw ErrorCode.VALIDATION_FAILED.of("正文清理后不能为空，请移除不支持的内容并补充文本或图片");
        }
        String normalizedVersion = requireText(version, "版本号", 1, MAX_VERSION);
        Instant now = time.now();
        String docKey = "ARTICLE_" + com.feige.v2.kernel.id.PublicId.random().value().toUpperCase()
                .replace('-', '_');
        AgreementDocument draft = new AgreementDocument(docKey, normalizedTitle, normalizedContent,
                normalizedVersion, AgreementDocument.Status.DRAFT, createdBy, now, now, 0L,
                directory == null ? AgreementDirectory.DEFAULT : directory);
        if (store.insertDraft(draft) == 0) {
            throw ErrorCode.CONFLICT.of("规则文章标识冲突，请重试");
        }
        return store.findByKey(docKey)
                .map(AgreementService::sanitizeContent)
                .orElseThrow(() -> ErrorCode.INTERNAL_ERROR.of("新建规则草稿后无法读取: " + docKey));
    }

    /** 发布：初始草稿、下线文档或线上待发布草稿 → PUBLISHED。 */
    public AgreementDocument publish(String docKey, long expectedEditRevision, String updatedBy) {
        return transition(docKey, AgreementDocument.Status.PUBLISHED, expectedEditRevision, updatedBy, null);
    }

    /** 下线：PUBLISHED → OFFLINE。 */
    public AgreementDocument offline(String docKey, long expectedEditRevision, String updatedBy) {
        return offline(docKey, expectedEditRevision, updatedBy, null);
    }

    public AgreementDocument offline(String docKey, long expectedEditRevision, String updatedBy,
                                     String replacementDocKey) {
        requireValidDocKey(docKey);
        if (replacementDocKey != null) {
            requireValidDocKey(replacementDocKey);
            if (docKey.equals(replacementDocKey)) throw ErrorCode.VALIDATION_FAILED.of("替代文档不能是自身");
        }
        return transition(docKey, AgreementDocument.Status.OFFLINE, expectedEditRevision, updatedBy, replacementDocKey);
    }

    private AgreementDocument transition(String docKey, AgreementDocument.Status target,
                                         long expectedEditRevision, String updatedBy, String replacementDocKey) {
        requireValidDocKey(docKey);
        if (expectedEditRevision < 0) {
            throw ErrorCode.VALIDATION_FAILED.of("editRevision 不能为负数");
        }
        AgreementDocument existing = target == AgreementDocument.Status.OFFLINE
                ? store.findByKey(docKey).orElseThrow(() -> ErrorCode.RESOURCE_NOT_FOUND.of("协议文档不存在"))
                : getByKey(docKey);
        if (existing.editRevision() != expectedEditRevision) {
            throw ErrorCode.CONFLICT.of("协议文档已有更新，请刷新后重试");
        }
        AgreementDocument.Status from = existing.status();
        if (from == target) {
            throw ErrorCode.CONFLICT.of("协议文档当前已是 " + target + " 状态，无需重复操作");
        }
        boolean publishingOnlineDraft = target == AgreementDocument.Status.PUBLISHED
                && store.findOnlineDraft(docKey).isPresent();
        if (!publishingOnlineDraft && !allowedTransition(from, target)) {
            throw ErrorCode.CONFLICT.of("非法状态迁移: " + from + " → " + target);
        }
        Instant now = time.now();
        int updated = publishingOnlineDraft
                ? store.publishOnlineDraft(docKey, existing.editRevision(), updatedBy, now)
                : target == AgreementDocument.Status.PUBLISHED
                        ? store.publishAndArchive(docKey, from, existing.editRevision(), updatedBy, now)
                        : store.withdraw(docKey, existing.editRevision(), updatedBy, now, replacementDocKey);
        if (updated == 0) {
            // 并发方已先行迁移同一行：回读最新态如实抛出，不把"被抢跑"谎报成业务错。
            AgreementDocument latest = getByKey(docKey);
            throw ErrorCode.CONFLICT.of("协议文档状态已变更（当前 " + latest.status()
                    + "），请刷新后重试");
        }
        if (target == AgreementDocument.Status.OFFLINE) {
            return store.findByKey(docKey).map(AgreementService::sanitizeContent)
                    .orElseThrow(() -> ErrorCode.RESOURCE_NOT_FOUND.of("协议文档不存在"));
        }
        return getByKey(docKey);
    }

    private static boolean allowedTransition(AgreementDocument.Status from, AgreementDocument.Status to) {
        if (to == AgreementDocument.Status.PUBLISHED) {
            return from == AgreementDocument.Status.DRAFT
                    || from == AgreementDocument.Status.OFFLINE;
        }
        if (to == AgreementDocument.Status.OFFLINE) {
            return from == AgreementDocument.Status.PUBLISHED;
        }
        return false;
    }

    private static AgreementDocument sanitizeContent(AgreementDocument document) {
        String safeContent = CONTENT_SANITIZER.sanitize(document.content());
        if (safeContent.equals(document.content())) {
            return document;
        }
        return new AgreementDocument(document.docKey(), document.title(), safeContent, document.version(),
                document.status(), document.updatedBy(), document.updatedAt(), document.createdAt(),
                document.editRevision(), document.directory());
    }

    private static String prepareContent(String content) {
        String candidate = requireText(content, "正文", 1, MAX_CONTENT_BYTES_HINT);
        AgreementImageReferences.fromHtml(candidate);
        return CONTENT_SANITIZER.sanitize(candidate);
    }

    private static AgreementPublishedRevision sanitizeRevision(AgreementPublishedRevision revision) {
        return new AgreementPublishedRevision(revision.revisionId(), revision.docKey(), revision.version(),
                revision.title(), CONTENT_SANITIZER.sanitize(revision.content()),
                revision.publishedBy(), revision.publishedAt(), revision.directory());
    }

    private static void requireValidDocKey(String docKey) {
        if (docKey == null || !DOC_KEY_PATTERN.matcher(docKey).matches()) {
            throw ErrorCode.VALIDATION_FAILED.of(
                    "docKey 非法（仅允许 1-64 位大写字母、数字、下划线或连字符，且必须以字母开头）");
        }
    }

    private static String requireText(String raw, String field, int min, int max) {
        if (raw == null || raw.isBlank()) {
            throw ErrorCode.VALIDATION_FAILED.of(field + "不能为空");
        }
        String trimmed = raw.trim();
        if (trimmed.length() < min) {
            throw ErrorCode.VALIDATION_FAILED.of(field + "长度至少 " + min + " 字");
        }
        if (raw.length() > max) {
            throw ErrorCode.VALIDATION_FAILED.of(field + "长度超过 " + max + " 上限");
        }
        return raw;
    }
}
