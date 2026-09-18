package com.feige.v2.platform.ai;

import java.time.Instant;
import java.util.Objects;

import com.feige.v2.kernel.id.PublicId;

/**
 * {@code ai_rag_citation} 行（V7）。
 *
 * <p>列对应：{@code id / tenant_id / message_id / content_id / policy_version / excerpt_ciphertext / created_at}。
 *
 * <p>表注释即规则："RAG 引用只能来自已授权内容"，且 {@code policy_version} 非空 ——
 * 事后策略变更不追溯隐藏已发出的引用，但必须能判定"当时是按哪一版策略给的"。
 * 因此本类型不允许构造出没有策略版本的引用。
 */
public record AiCitation(
        PublicId id,
        long tenantId,
        PublicId messageId,
        PublicId contentId,
        long policyVersion,
        String excerpt,
        Instant createdAt) {

    public AiCitation {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(messageId, "messageId");
        Objects.requireNonNull(contentId, "contentId");
        Objects.requireNonNull(excerpt, "excerpt");
        if (policyVersion < 1) {
            throw new IllegalArgumentException("引用必须记录策略版本，禁止 0 或负值: " + policyVersion);
        }
    }
}
