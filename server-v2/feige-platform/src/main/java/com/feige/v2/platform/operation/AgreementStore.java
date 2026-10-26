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

    /** 列表（按 doc_key 字典序），不含正文。 */
    List<AgreementDocument.Summary> listSummaries();

    /** 按 doc_key 取完整行（含正文）；不存在返回 empty。 */
    Optional<AgreementDocument> findByKey(String docKey);

    /**
     * 改写 title/content/version（行内字段）；状态不变。
     *
     * @return 受影响行数；0 = 行不存在
     */
    int updateContent(String docKey, String title, String content, String version,
                      String updatedBy, Instant at);

    /**
     * 状态机迁移（DRAFT→PUBLISHED / PUBLISHED→OFFLINE / OFFLINE→PUBLISHED）。
     *
     * @param expectedFrom 期望的当前状态；0 行 = 行不存在或并发状态已变，由应用层抛 CONFLICT
     * @return 受影响行数
     */
    int transitionStatus(String docKey, AgreementDocument.Status expectedFrom,
                         AgreementDocument.Status target, String updatedBy, Instant at);
}
