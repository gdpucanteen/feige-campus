package com.feige.v2.platform.rating;

import java.time.Instant;
import java.util.Objects;

import com.feige.v2.kernel.id.PublicId;

/**
 * {@code question_bank_item} 行（V7）。
 *
 * <p>列对应：{@code id / tenant_id / course_id / stem_ciphertext / answer_ciphertext / kind /
 * difficulty / created_by / created_at}。
 *
 * <p>表注释即规则："题库答案密文，防止未授权抓取"。因此答案是一个**独立可选**字段：
 * 普通读路径由仓储在 SQL 层不选取答案列，构造出的对象 {@code answer} 必为 {@code null}
 * （见 {@link #withoutAnswer()}）；只有显式授权读取才会带出答案。
 *
 * @param answer 答案明文；{@code null} 表示本次读取未被授权携带答案
 */
public record QuestionBankItem(
        PublicId id,
        long tenantId,
        PublicId courseId,
        String stem,
        String answer,
        String kind,
        int difficulty,
        PublicId createdBy,
        Instant createdAt) {

    public QuestionBankItem {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(stem, "stem");
        Objects.requireNonNull(kind, "kind");
        if (difficulty < 1 || difficulty > 5) {
            throw new IllegalArgumentException("难度必须在 1~5: " + difficulty);
        }
    }

    public boolean hasAnswer() {
        return answer != null && !answer.isBlank();
    }

    /** 安全视图：把答案字段彻底抹掉，用于普通列表/练习接口。 */
    public QuestionBankItem withoutAnswer() {
        return new QuestionBankItem(id, tenantId, courseId, stem, null, kind, difficulty, createdBy, createdAt);
    }
}
