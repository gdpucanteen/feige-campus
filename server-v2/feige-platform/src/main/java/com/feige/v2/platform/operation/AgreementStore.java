package com.feige.v2.platform.operation;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

/**
 * 协议/政策文档存储端口（V109 {@code agreement_document}，GLOBAL）。
 *
 * <p>端口只搬运"行级事实 + 状态机迁移"，不做业务校验；状态机合法性由
 * {@link AgreementService} 守门，仓储只负责按谓词 update 并回写行数。
 */
public interface AgreementStore {

    /** 按 doc_key 字典序游标分页；可限定已发布文档，不含正文。 */
    AgreementDocumentPage listSummaries(String before, boolean publishedOnly, int limit, String category);

    /** 按稳定键读取瘦身行；公开调用方由应用服务过滤非 PUBLISHED 状态。 */
    Optional<AgreementDocument.Summary> findSummaryByKey(String docKey);

    /** 按 doc_key 取完整行（含正文）；不存在返回 empty。 */
    Optional<AgreementDocument> findByKey(String docKey);

    /** 已发布/下线正文之外的待发布草稿；不存在时不影响公开行。 */
    Optional<AgreementDocument> findOnlineDraft(String docKey);

    /** 以线上行或现有草稿修订号 CAS 保存下一版草稿。 */
    int saveOnlineDraft(String docKey, long expectedEditRevision, String title, String content,
                        String version, String updatedBy, Instant at, AgreementDirectory directory);

    /** 锁住线上行与草稿，原子切换公开正文、追加发布快照并清除草稿。 */
    int publishOnlineDraft(String docKey, long expectedDraftRevision, String updatedBy, Instant at);

    /** 新建平台规则草稿；键已存在时返回 0。 */
    int insertDraft(AgreementDocument document);

    /** 已发布版本按 UUIDv7 倒序游标分页。 */
    AgreementRevisionPage listPublishedRevisions(String docKey, String before);

    /** 按不可变修订 ID 读取历史原文。 */
    Optional<AgreementPublishedRevision> findPublishedRevision(String docKey, String revisionId);

    /** 是否仍由一篇线上发布文档公开引用。 */
    default boolean isCurrentPublicImage(com.feige.v2.kernel.id.PublicId mediaId, String sha256) {
        return false;
    }

    default boolean isArchivedImage(com.feige.v2.kernel.id.PublicId revisionId,
            com.feige.v2.kernel.id.PublicId mediaId, String sha256) {
        return false;
    }

    /**
     * 改写 title/content/version（行内字段）；仅期望状态仍相同时写入。
     *
     * @return 受影响行数；0 = 行不存在、状态或行修订号已变
     */
    int updateContent(String docKey, AgreementDocument.Status expectedFrom, long expectedEditRevision,
                      String title, String content, String version,
                      String updatedBy, Instant at, AgreementDirectory directory);

    /**
     * 下线状态迁移（PUBLISHED→OFFLINE）；发布须调用 {@link #publishAndArchive}。
     *
     * @param expectedFrom 期望的当前状态；状态及行修订号任一变化均由应用层抛 CONFLICT
     * @return 受影响行数
     */
    int transitionStatus(String docKey, AgreementDocument.Status expectedFrom, long expectedEditRevision,
                         AgreementDocument.Status target, String updatedBy, Instant at);

    /** 下线与替代文档验证由同一工作单元执行，目标必须仍然公开。 */
    default int withdraw(String docKey, long expectedEditRevision, String updatedBy, Instant at,
                         String replacementDocKey) {
        if (replacementDocKey != null) {
            throw com.feige.v2.kernel.error.ErrorCode.CAPABILITY_NOT_CONFIGURED.of("下线替代文档未配置");
        }
        return transitionStatus(docKey, AgreementDocument.Status.PUBLISHED, expectedEditRevision,
                AgreementDocument.Status.OFFLINE, updatedBy, at);
    }

    default Optional<AgreementWithdrawn.Replacement> findPublishedReplacement(String withdrawnDocKey) {
        return Optional.empty();
    }

    /** 原子发布：状态 CAS 成功与不可变正文快照必须同提交；版本号重复抛 CONFLICT。 */
    int publishAndArchive(String docKey, AgreementDocument.Status expectedFrom, long expectedEditRevision,
                          String updatedBy, Instant at);
}
