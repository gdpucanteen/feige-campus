package com.feige.v2.infrastructure.db.platform;

import static com.feige.v2.infrastructure.db.platform.PlatformValues.bytes;
import static com.feige.v2.infrastructure.db.platform.PlatformValues.duplicateKeyDetail;
import static com.feige.v2.infrastructure.db.platform.PlatformValues.id;
import static com.feige.v2.infrastructure.db.platform.PlatformValues.instant;
import static com.feige.v2.infrastructure.db.platform.PlatformValues.isDuplicateKey;
import static com.feige.v2.infrastructure.db.platform.PlatformValues.pageOf;
import static com.feige.v2.infrastructure.db.platform.PlatformValues.requireColumn;
import static com.feige.v2.infrastructure.db.platform.PlatformValues.requireInstant;
import static com.feige.v2.infrastructure.db.platform.PlatformValues.utc;
import static org.jooq.impl.DSL.field;
import static org.jooq.impl.DSL.name;
import static org.jooq.impl.DSL.table;

import java.nio.charset.StandardCharsets;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

import com.feige.v2.infrastructure.security.AesGcmCipher;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.pagination.CursorPage;
import com.feige.v2.platform.port.QuestionBankRepository;
import com.feige.v2.platform.rating.QuestionBankItem;
import org.jooq.Condition;
import org.jooq.DSLContext;
import org.jooq.Field;
import org.jooq.Record;
import org.jooq.Table;

/**
 * {@code question_bank_item} 的 jOOQ 仓储（V7）。
 *
 * <p>表注释即规则："题库答案密文，防止未授权抓取"。本类把题干与答案分成两条物理上不同的
 * 读取路径：
 * <ul>
 *   <li>{@link #listStems} / {@link #stemBatch} / {@link #findById}：<b>SQL 层不选
 *       {@code answer_ciphertext}</b>，构造出的条目 {@code answer} 恒为 {@code null}——
 *       普通读路径连密文都接触不到，解不解密无从谈起；</li>
 *   <li>{@link #findWithAnswer}：唯一显式读取答案列的入口（组卷/批改），
 *       授权判定由调用方先问 {@code QuestionAccessGateway}，本仓储不做策略。</li>
 * </ul>
 * 题干/答案密文 AAD 绑 {@code question_bank_item:&lt;id&gt;:stem|answer}。
 */
public final class JooqQuestionBankRepository implements QuestionBankRepository {

    private static final Table<?> QUESTION = table(name("question_bank_item"));
    private static final Field<byte[]> ID = field(name("id"), byte[].class);
    private static final Field<Long> TENANT_ID = field(name("tenant_id"), Long.class);
    private static final Field<byte[]> COURSE_ID = field(name("course_id"), byte[].class);
    private static final Field<byte[]> STEM = field(name("stem_ciphertext"), byte[].class);
    private static final Field<byte[]> ANSWER = field(name("answer_ciphertext"), byte[].class);
    private static final Field<String> KIND = field(name("kind"), String.class);
    private static final Field<Integer> DIFFICULTY = field(name("difficulty"), Integer.class);
    private static final Field<byte[]> CREATED_BY = field(name("created_by"), byte[].class);
    private static final Field<LocalDateTime> CREATED_AT = field(name("created_at"), LocalDateTime.class);

    /** 普通读投影：不含 answer_ciphertext（答案在 SQL 层就不可达）。 */
    private static final Field<?>[] STEM_COLUMNS = {ID, TENANT_ID, COURSE_ID, STEM, KIND, DIFFICULTY,
            CREATED_BY, CREATED_AT};
    /** 授权读投影：显式含答案列。 */
    private static final Field<?>[] WITH_ANSWER_COLUMNS = {ID, TENANT_ID, COURSE_ID, STEM, ANSWER, KIND,
            DIFFICULTY, CREATED_BY, CREATED_AT};

    private final DSLContext dsl;
    private final AesGcmCipher cipher;

    public JooqQuestionBankRepository(DSLContext dsl, AesGcmCipher cipher) {
        this.dsl = Objects.requireNonNull(dsl, "dsl");
        this.cipher = Objects.requireNonNull(cipher, "cipher");
    }

    @Override
    public boolean insert(QuestionBankItem item) {
        Objects.requireNonNull(item, "item");
        try {
            dsl.insertInto(QUESTION)
                    .set(ID, bytes(item.id()))
                    .set(TENANT_ID, item.tenantId())
                    .set(COURSE_ID, bytes(item.courseId()))
                    .set(STEM, cipher.encrypt(requireColumn(item.stem(), "stem", "QuestionBankItem",
                            item.id()), stemAad(item.id())))
                    .set(ANSWER, item.answer() == null ? null
                            : cipher.encrypt(item.answer(), answerAad(item.id())))
                    .set(KIND, item.kind())
                    .set(DIFFICULTY, item.difficulty())
                    .set(CREATED_BY, bytes(item.createdBy()))
                    .set(CREATED_AT, utc(requireColumn(item.createdAt(), "created_at",
                            "QuestionBankItem", item.id())))
                    .execute();
        } catch (RuntimeException ex) {
            if (!isDuplicateKey(ex)) {
                throw ex;
            }
            // 表上只有 PRIMARY 唯一键：题目 id 复用是调用方 bug
            throw ErrorCode.CONFLICT.of("题目 id 冲突: " + duplicateKeyDetail(ex));
        }
        return true;
    }

    @Override
    public Optional<QuestionBankItem> findById(PublicId id) {
        // 普通读路径：不带答案
        return stemRows(ID.eq(bytes(id)), 1).stream().findFirst();
    }

    @Override
    public CursorPage<QuestionBankItem> listStems(long tenantId, PublicId courseId, String kind,
                                                  PublicId cursor, int limit) {
        Condition condition = keyset(cursor)
                .and(TENANT_ID.eq(tenantId))
                .and(courseId == null ? org.jooq.impl.DSL.trueCondition() : COURSE_ID.eq(bytes(courseId)))
                .and(kind == null ? org.jooq.impl.DSL.trueCondition() : KIND.eq(kind));
        List<QuestionBankItem> fetched = stemRows(condition, limit + 1);
        return pageOf(fetched, limit, item -> item.id().value());
    }

    @Override
    public Optional<QuestionBankItem> findWithAnswer(PublicId id) {
        return dsl.select(WITH_ANSWER_COLUMNS)
                .from(QUESTION)
                .where(ID.eq(bytes(id)))
                .limit(1)
                .fetch(this::mapWithAnswer)
                .stream()
                .findFirst();
    }

    @Override
    public List<QuestionBankItem> stemBatch(long tenantId, PublicId courseId, int limit) {
        // 组卷批量取题：同样不带答案列，答案要单独走 findWithAnswer 的授权路径
        return stemRows(TENANT_ID.eq(tenantId)
                .and(COURSE_ID.eq(bytes(courseId))), limit);
    }

    private Condition keyset(PublicId cursor) {
        return cursor == null ? org.jooq.impl.DSL.trueCondition() : ID.greaterThan(bytes(cursor));
    }

    private List<QuestionBankItem> stemRows(Condition condition, int limit) {
        return dsl.select(STEM_COLUMNS)
                .from(QUESTION)
                .where(condition)
                .orderBy(ID)
                .limit(limit)
                .fetch(this::mapStem);
    }

    private QuestionBankItem mapStem(Record row) {
        return map(row, false);
    }

    private QuestionBankItem mapWithAnswer(Record row) {
        return map(row, true);
    }

    private QuestionBankItem map(Record row, boolean withAnswer) {
        PublicId questionId = requireColumn(id(row.get(ID)), "id", "QuestionBankItem", null);
        byte[] stem = requireColumn(row.get(STEM), "stem_ciphertext", "QuestionBankItem", questionId);
        String answer = null;
        if (withAnswer && row.get(ANSWER) != null) {
            answer = new String(cipher.decrypt(row.get(ANSWER), answerAad(questionId)),
                    StandardCharsets.UTF_8);
        }
        return new QuestionBankItem(questionId,
                requireColumn(row.get(TENANT_ID), "tenant_id", "QuestionBankItem", questionId),
                id(row.get(COURSE_ID)),
                new String(cipher.decrypt(stem, stemAad(questionId)), StandardCharsets.UTF_8),
                answer,
                requireColumn(row.get(KIND), "kind", "QuestionBankItem", questionId),
                requireColumn(row.get(DIFFICULTY), "difficulty", "QuestionBankItem", questionId),
                requireColumn(id(row.get(CREATED_BY)), "created_by", "QuestionBankItem", questionId),
                requireInstant(row.get(CREATED_AT), "created_at", "QuestionBankItem", questionId));
    }

    private static String stemAad(PublicId id) {
        return "question_bank_item:" + id.value() + ":stem";
    }

    private static String answerAad(PublicId id) {
        return "question_bank_item:" + id.value() + ":answer";
    }
}
