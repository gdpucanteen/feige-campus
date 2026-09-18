package com.feige.v2.platform.port;

import java.util.List;
import java.util.Optional;

import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.pagination.CursorPage;
import com.feige.v2.platform.rating.QuestionBankItem;

/**
 * {@code question_bank_item} 仓储端口（V7）。
 *
 * <p>列对应：{@code id / tenant_id / course_id / stem_ciphertext / answer_ciphertext / kind /
 * difficulty / created_by / created_at}。
 *
 * <p>表注释即规则："题库答案密文，防止未授权抓取"。因此本端口把题干与答案分成两种读取：
 * {@link #listStems} **在 SQL 层就不选 {@code answer_ciphertext} 列**，
 * 普通读接口拿不到答案；只有 {@link #findWithAnswer} 显式读取，调用方必须先通过策略判定。
 */
public interface QuestionBankRepository {

    boolean insert(QuestionBankItem item);

    Optional<QuestionBankItem> findById(PublicId id);

    /** 普通读路径：返回的条目 {@code answer} 恒为 null（列未被选取）。 */
    CursorPage<QuestionBankItem> listStems(long tenantId, PublicId courseId, String kind, PublicId cursor, int limit);

    /** 授权读路径（组卷/批改）：显式取答案列。 */
    Optional<QuestionBankItem> findWithAnswer(PublicId id);

    List<QuestionBankItem> stemBatch(long tenantId, PublicId courseId, int limit);
}
