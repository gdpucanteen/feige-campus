package com.feige.v2.platform.operation;

import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.time.TimeProvider;

import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

/**
 * 协议/政策文档应用服务（V109）：列表、详情、改写、发布、下线。
 *
 * <p>状态机与可见性规则：
 * <ul>
 *   <li>{@code listAll()} 给管理端：返回所有 doc_key 的瘦身行（含 DRAFT/OFFLINE）；</li>
 *   <li>{@code getPublished(docKey)} 给 C 端公开读：只回 {@code PUBLISHED}；不存在或非
 *       PUBLISHED 一律 {@link ErrorCode#RESOURCE_NOT_FOUND}（404）——不向匿名调用者泄漏
 *       "这篇草稿存在"这一事实；</li>
 *   <li>{@code update()} 只在 {@code DRAFT} 或 {@code OFFLINE} 态允许改写：
 *       {@code PUBLISHED} 行字段冻结，要改先 {@code offline} 再 {@code publish}——
 *       避免线上协议在用户正在阅读时被静默改写；</li>
 *   <li>{@code publish()}：DRAFT 或 OFFLINE → PUBLISHED；</li>
 *   <li>{@code offline()}：PUBLISHED → OFFLINE。</li>
 * </ul>
 *
 * <p>写操作本身不落审计——审计由交付层 {@code V2AdminAgreementController} 在动作成功
 * 后经 {@code AdminAuditService.record} 写入（与内容审核/导航配置同一顺序：领域动作成功
 * → 写审计行 → 出回执）。
 */
public final class AgreementService {

    private static final Set<String> KNOWN_KEYS = Set.of(
            AgreementDocument.KEY_USER_AGREEMENT,
            AgreementDocument.KEY_PRIVACY_POLICY,
            AgreementDocument.KEY_RIDER_AGREEMENT,
            AgreementDocument.KEY_MEMBERSHIP_AGREEMENT,
            AgreementDocument.KEY_COMMUNITY_CONVENTION,
            AgreementDocument.KEY_TRADING_RULES,
            AgreementDocument.KEY_ERRAND_RULES,
            AgreementDocument.KEY_DISPUTE_RULES,
            AgreementDocument.KEY_MINOR_PROTECTION,
            AgreementDocument.KEY_PLATFORM_INFO);

    private static final int MAX_TITLE = 128;
    private static final int MAX_VERSION = 32;
    private static final int MAX_CONTENT_BYTES_HINT = 64 * 1024;

    private final AgreementStore store;
    private final TimeProvider time;

    public AgreementService(AgreementStore store, TimeProvider time) {
        this.store = Objects.requireNonNull(store, "store");
        this.time = Objects.requireNonNull(time, "time");
    }

    /** 管理端列表（不含正文）。 */
    public List<AgreementDocument.Summary> listAll() {
        return store.listSummaries();
    }

    /** 管理端详情（含正文）；不存在抛 404。 */
    public AgreementDocument getByKey(String docKey) {
        requireKnownKey(docKey);
        return store.findByKey(docKey)
                .orElseThrow(() -> ErrorCode.RESOURCE_NOT_FOUND.of("协议文档不存在: " + docKey));
    }

    /** C 端公开读：只回 PUBLISHED；不存在或非 PUBLISHED 一律 404。 */
    public AgreementDocument getPublished(String docKey) {
        requireKnownKey(docKey);
        Optional<AgreementDocument> row = store.findByKey(docKey);
        if (row.isEmpty() || row.get().status() != AgreementDocument.Status.PUBLISHED) {
            throw ErrorCode.RESOURCE_NOT_FOUND.of("协议文档不存在或未发布: " + docKey);
        }
        return row.get();
    }

    /**
     * 改写 title/content/version。仅 DRAFT/OFFLINE 允许；PUBLISHED 行返回 409，
     * 由调用方先 offline。
     *
     * @return 改写后的完整行
     */
    public AgreementDocument update(String docKey, String title, String content, String version,
                                    String updatedBy) {
        requireKnownKey(docKey);
        String normalizedTitle = requireText(title, "标题", 1, MAX_TITLE);
        String normalizedContent = requireText(content, "正文", 1, MAX_CONTENT_BYTES_HINT);
        String normalizedVersion = requireText(version, "版本号", 1, MAX_VERSION);
        AgreementDocument existing = getByKey(docKey);
        if (existing.status() == AgreementDocument.Status.PUBLISHED) {
            throw ErrorCode.CONFLICT.of("已发布的协议文档不可直接改写；请先下线（offline）再修改并重新发布");
        }
        Instant now = time.now();
        int updated = store.updateContent(docKey, normalizedTitle, normalizedContent,
                normalizedVersion, updatedBy, now);
        if (updated == 0) {
            throw ErrorCode.RESOURCE_NOT_FOUND.of("协议文档不存在: " + docKey);
        }
        return getByKey(docKey);
    }

    /** 发布：DRAFT 或 OFFLINE → PUBLISHED。 */
    public AgreementDocument publish(String docKey, String updatedBy) {
        return transition(docKey, AgreementDocument.Status.PUBLISHED, updatedBy);
    }

    /** 下线：PUBLISHED → OFFLINE。 */
    public AgreementDocument offline(String docKey, String updatedBy) {
        return transition(docKey, AgreementDocument.Status.OFFLINE, updatedBy);
    }

    private AgreementDocument transition(String docKey, AgreementDocument.Status target, String updatedBy) {
        requireKnownKey(docKey);
        AgreementDocument existing = getByKey(docKey);
        AgreementDocument.Status from = existing.status();
        if (from == target) {
            throw ErrorCode.CONFLICT.of("协议文档当前已是 " + target + " 状态，无需重复操作");
        }
        if (!allowedTransition(from, target)) {
            throw ErrorCode.CONFLICT.of("非法状态迁移: " + from + " → " + target);
        }
        Instant now = time.now();
        int updated = store.transitionStatus(docKey, from, target, updatedBy, now);
        if (updated == 0) {
            // 并发方已先行迁移同一行：回读最新态如实抛出，不把"被抢跑"谎报成业务错。
            AgreementDocument latest = getByKey(docKey);
            throw ErrorCode.CONFLICT.of("协议文档状态已变更（当前 " + latest.status()
                    + "），请刷新后重试");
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

    private static void requireKnownKey(String docKey) {
        if (docKey == null || !KNOWN_KEYS.contains(docKey)) {
            throw ErrorCode.VALIDATION_FAILED.of(
                    "docKey 非法（仅支持 USER_AGREEMENT / PRIVACY_POLICY / RIDER_AGREEMENT / "
                            + "MEMBERSHIP_AGREEMENT / COMMUNITY_CONVENTION / TRADING_RULES / "
                            + "ERRAND_RULES / DISPUTE_RULES / MINOR_PROTECTION / PLATFORM_INFO）");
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
