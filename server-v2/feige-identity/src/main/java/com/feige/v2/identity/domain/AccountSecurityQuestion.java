package com.feige.v2.identity.domain;

import java.time.Instant;
import java.util.Objects;

import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;

/**
 * 已登记的账号密保问答。
 *
 * <p>答案只存 BCrypt 摘要（{@code answerHash}）：密保答案本质是低熵口令（姓名、城市、小名），
 * 快速哈希挡不住离线撞库，必须与口令同密级。明文只在登记与作答的请求体里出现一次，
 * 永不进日志、审计与事件。题目键取自服务端固定目录（见 application 层的
 * {@code SecurityQuestionCatalog}），自由问答会让"冒充客服骗答案"的话术无法被审计对齐。
 */
public record AccountSecurityQuestion(
        PublicId accountId,
        String questionKey,
        String answerHash,
        Instant createdAt,
        Instant updatedAt) {

    public AccountSecurityQuestion {
        Objects.requireNonNull(accountId, "accountId");
        DomainGuard.requireText(questionKey, ErrorCode.VALIDATION_FAILED, "密保题目键");
        DomainGuard.requireMaxLength(questionKey, 32, ErrorCode.VALIDATION_FAILED, "密保题目键");
        DomainGuard.requireText(answerHash, ErrorCode.VALIDATION_FAILED, "密保答案摘要");
        Objects.requireNonNull(createdAt, "createdAt");
        Objects.requireNonNull(updatedAt, "updatedAt");
    }

    public static AccountSecurityQuestion enroll(PublicId accountId, String questionKey,
                                                 String answerHash, Instant now) {
        return new AccountSecurityQuestion(accountId, questionKey, answerHash, now, now);
    }

    @Override
    public String toString() {
        return "AccountSecurityQuestion{accountId=" + accountId + ", questionKey=" + questionKey + '}';
    }
}
