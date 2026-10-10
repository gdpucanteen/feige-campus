package com.feige.v2.infrastructure.db.identity;

import static org.jooq.impl.DSL.field;
import static org.jooq.impl.DSL.name;
import static org.jooq.impl.DSL.table;

import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

import com.feige.v2.identity.domain.AccountSecurityQuestion;
import com.feige.v2.identity.port.SecurityQuestionRepository;
import com.feige.v2.infrastructure.db.UuidBytes;
import com.feige.v2.kernel.id.PublicId;
import org.jooq.DSLContext;
import org.jooq.Field;
import org.jooq.Record;
import org.jooq.Table;

/**
 * {@code account_security_question} 的 jOOQ 实现（V71）。
 *
 * <p>{@link #replaceAll} 是"先删后插"的整体替换：调用方（应用层）负责把它包进
 * {@code UnitOfWork}——删除成功而插入失败时必须整体回滚，留下半套密保的账号
 * 既答不了找回挑战，也会在下次登记时被唯一键绊住。批量插入走单语句多 values，
 * 不逐行往返。
 */
public final class JooqSecurityQuestionRepository implements SecurityQuestionRepository {

    private static final Table<?> QUESTION = table(name("account_security_question"));
    private static final Field<byte[]> ID = field(name("id"), byte[].class);
    private static final Field<byte[]> ACCOUNT_ID = field(name("account_id"), byte[].class);
    private static final Field<String> QUESTION_KEY = field(name("question_key"), String.class);
    private static final Field<String> ANSWER_HASH = field(name("answer_hash"), String.class);
    private static final Field<LocalDateTime> CREATED_AT = field(name("created_at"), LocalDateTime.class);
    private static final Field<LocalDateTime> UPDATED_AT = field(name("updated_at"), LocalDateTime.class);

    private final DSLContext dsl;

    public JooqSecurityQuestionRepository(DSLContext dsl) {
        this.dsl = Objects.requireNonNull(dsl, "dsl");
    }

    @Override
    public List<AccountSecurityQuestion> findByAccount(PublicId accountId) {
        List<AccountSecurityQuestion> rows = new ArrayList<>();
        dsl.select(QUESTION_KEY, ANSWER_HASH, CREATED_AT, UPDATED_AT)
                .from(QUESTION)
                .where(ACCOUNT_ID.eq(UuidBytes.toBytes(accountId.uuid())))
                .orderBy(CREATED_AT.asc())
                .fetch(row -> rows.add(map(accountId, row)));
        return List.copyOf(rows);
    }

    @Override
    public void replaceAll(PublicId accountId, List<AccountSecurityQuestion> questions) {
        dsl.deleteFrom(QUESTION)
                .where(ACCOUNT_ID.eq(UuidBytes.toBytes(accountId.uuid())))
                .execute();
        if (questions.isEmpty()) {
            return;
        }
        var step = dsl.insertInto(QUESTION, ID, ACCOUNT_ID, QUESTION_KEY, ANSWER_HASH, CREATED_AT, UPDATED_AT);
        for (AccountSecurityQuestion question : questions) {
            step = step.values(UuidBytes.toBytes(PublicId.random().uuid()),
                    UuidBytes.toBytes(question.accountId().uuid()),
                    question.questionKey(), question.answerHash(),
                    utc(question.createdAt()), utc(question.updatedAt()));
        }
        step.execute();
    }

    private AccountSecurityQuestion map(PublicId accountId, Record row) {
        return new AccountSecurityQuestion(accountId, row.get(QUESTION_KEY), row.get(ANSWER_HASH),
                utc(row.get(CREATED_AT)), utc(row.get(UPDATED_AT)));
    }

    private static LocalDateTime utc(Instant instant) {
        return LocalDateTime.ofInstant(instant, ZoneOffset.UTC);
    }

    private static Instant utc(LocalDateTime value) {
        return value.toInstant(ZoneOffset.UTC);
    }
}
