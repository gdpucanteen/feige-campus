package com.feige.v2.infrastructure.db.platform;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.security.SecureRandom;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.function.Function;

import com.feige.v2.infrastructure.security.AesGcmCipher;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.error.V2Exception;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.platform.rating.QuestionBankItem;
import org.jooq.Field;
import org.jooq.SQLDialect;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.jooq.impl.DSL.field;
import static org.jooq.impl.DSL.name;

/**
 * {@link JooqQuestionBankRepository} 的语句形状断言：普通读路径在 SQL 层不选答案列
 * （防未授权抓取的第一道闸在投影，不在应用层抹字段）、授权读路径显式取答案。
 */
class JooqQuestionBankRepositoryTest {

    private static final Instant T0 = Instant.parse("2026-09-19T02:00:00Z");

    private static final Field<byte[]> ID = field(name("id"), byte[].class);
    private static final Field<Long> TENANT_ID = field(name("tenant_id"), Long.class);
    private static final Field<byte[]> COURSE_ID = field(name("course_id"), byte[].class);
    private static final Field<byte[]> STEM = field(name("stem_ciphertext"), byte[].class);
    private static final Field<byte[]> ANSWER = field(name("answer_ciphertext"), byte[].class);
    private static final Field<String> KIND = field(name("kind"), String.class);
    private static final Field<Integer> DIFFICULTY = field(name("difficulty"), Integer.class);
    private static final Field<byte[]> CREATED_BY = field(name("created_by"), byte[].class);
    private static final Field<LocalDateTime> CREATED_AT = field(name("created_at"), LocalDateTime.class);

    private static final Field<?>[] STEM_ROW = {ID, TENANT_ID, COURSE_ID, STEM, KIND, DIFFICULTY,
            CREATED_BY, CREATED_AT};
    private static final Field<?>[] WITH_ANSWER_ROW = {ID, TENANT_ID, COURSE_ID, STEM, ANSWER, KIND,
            DIFFICULTY, CREATED_BY, CREATED_AT};

    private static final Function<String, byte[]> BYTES =
            text -> text == null ? null : com.feige.v2.infrastructure.db.UuidBytes.toBytes(text);

    private RecordingDatabase db;
    private AesGcmCipher cipher;
    private JooqQuestionBankRepository repository;
    private PublicId questionId;
    private PublicId courseId;
    private PublicId authorId;

    @BeforeEach
    void setUp() {
        db = new RecordingDatabase(SQLDialect.MYSQL);
        byte[] key = new byte[32];
        new SecureRandom().nextBytes(key);
        cipher = new AesGcmCipher(key);
        repository = new JooqQuestionBankRepository(db.dsl(), cipher);
        questionId = PublicId.random();
        courseId = PublicId.random();
        authorId = PublicId.random();
    }

    private QuestionBankItem item() {
        return new QuestionBankItem(questionId, 7L, courseId, "TCP 三次握手的顺序是？", "SYN → SYN-ACK → ACK",
                "SHORT_ANSWER", 3, authorId, T0);
    }

    /** STEM 投影 8 列（无答案列）；WITH_ANSWER 投影 9 列（含答案密文）。 */
    private Object[] stemRow(QuestionBankItem source) {
        return new Object[] {BYTES.apply(source.id().value()), source.tenantId(),
                BYTES.apply(source.courseId().value()),
                cipher.encrypt(source.stem(), "question_bank_item:" + source.id().value() + ":stem"),
                source.kind(), source.difficulty(),
                BYTES.apply(source.createdBy().value()),
                LocalDateTime.ofInstant(source.createdAt(), ZoneOffset.UTC)};
    }

    private Object[] withAnswerRow(QuestionBankItem source, byte[] answerCiphertext) {
        return new Object[] {BYTES.apply(source.id().value()), source.tenantId(),
                BYTES.apply(source.courseId().value()),
                cipher.encrypt(source.stem(), "question_bank_item:" + source.id().value() + ":stem"),
                answerCiphertext, source.kind(), source.difficulty(),
                BYTES.apply(source.createdBy().value()),
                LocalDateTime.ofInstant(source.createdAt(), ZoneOffset.UTC)};
    }

    @Test
    @DisplayName("listStems / stemBatch / findById：投影不含 answer_ciphertext；条目 answer 恒为 null")
    void listStemsOmitsAnswerColumn() {
        db.enqueueRows(STEM_ROW, stemRow(item()));
        var page = repository.listStems(7L, courseId, "SHORT_ANSWER", null, 10);

        assertThat(db.last().normalised()).doesNotContain("answer_ciphertext");
        assertThat(db.wherePart()).contains("`tenant_id` = ?").contains("`course_id` = ?")
                .contains("`kind` = ?");
        assertThat(page.items()).hasSize(1);
        assertThat(page.items().get(0).answer()).isNull();
        assertThat(page.items().get(0).hasAnswer()).isFalse();

        db.enqueueRows(STEM_ROW, stemRow(item()));
        var stems = repository.stemBatch(7L, courseId, 20);
        assertThat(stems.get(0).answer()).isNull();
        assertThat(db.last().normalised()).doesNotContain("answer_ciphertext");

        db.enqueueRows(STEM_ROW, stemRow(item()));
        assertThat(repository.findById(questionId).orElseThrow().answer()).isNull();
    }

    @Test
    @DisplayName("findWithAnswer：唯一授权读路径，显式选择答案列并解密")
    void findWithAnswerSelectsAnswerColumn() {
        byte[] answer = cipher.encrypt("SYN → SYN-ACK → ACK",
                "question_bank_item:" + questionId.value() + ":answer");
        db.enqueueRows(WITH_ANSWER_ROW, withAnswerRow(item(), answer));

        QuestionBankItem loaded = repository.findWithAnswer(questionId).orElseThrow();

        assertThat(db.last().normalised()).contains("answer_ciphertext");
        assertThat(loaded.answer()).isEqualTo("SYN → SYN-ACK → ACK");
        assertThat(loaded.hasAnswer()).isTrue();
    }

    @Test
    @DisplayName("insert：题干必填加密落列；PRIMARY 冲突照抛 CONFLICT")
    void insertStemEncrypted() {
        assertThat(repository.insert(item())).isTrue();
        assertThat(db.lastBindings()).contains("SHORT_ANSWER", 3);

        db.enqueueDuplicateKey("PRIMARY");
        assertThatThrownBy(() -> repository.insert(item()))
                .isInstanceOf(V2Exception.class)
                .extracting("errorCode")
                .isEqualTo(ErrorCode.CONFLICT);
    }

    @Test
    @DisplayName("listStems：翻页键集与可选 kind 过滤")
    void listStemsKeyset() {
        db.enqueueRows(STEM_ROW, stemRow(item()));
        repository.listStems(7L, null, null, questionId, 10);
        assertThat(db.wherePart()).contains("`id` > ?").contains("`tenant_id` = ?");
        assertThat(db.wherePart()).doesNotContain("kind");
    }
}
