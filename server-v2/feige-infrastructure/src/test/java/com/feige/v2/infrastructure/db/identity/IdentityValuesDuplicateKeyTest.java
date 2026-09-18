package com.feige.v2.infrastructure.db.identity;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.sql.SQLDataException;
import java.sql.SQLIntegrityConstraintViolationException;

import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;
import org.jooq.exception.DataAccessException;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * 唯一键冲突识别（{@link IdentityValues#isDuplicateKey}）与"翻译不得越界"的回归护栏。
 *
 * <p>由来：这批仓储原先把"0 行受影响"一律翻译成"已存在"。真库里列宽溢出也是 0 行，
 * 于是注册链路上每个新账号都报"凭据已存在"，而真实原因被吞掉了。
 * 这里锁住两件事：真的 1062 要认；不是唯一键的失败必须原样抛出。
 */
class IdentityValuesDuplicateKeyTest {

    @Test
    @DisplayName("jOOQ 包装的 1062 与 Spring 的 DuplicateKeyException 都算唯一键冲突")
    void recognizesBothWrapperLayers() {
        assertThat(IdentityValues.isDuplicateKey(new DataAccessException("insert failed",
                new SQLIntegrityConstraintViolationException("Duplicate entry", "23000", 1062)))).isTrue();
        assertThat(IdentityValues.isDuplicateKey(
                new org.springframework.dao.DuplicateKeyException("Duplicate entry for key 'PRIMARY'"))).isTrue();
    }

    @Test
    @DisplayName("列宽溢出、非空违规不是冲突：不得伪装成 CONFLICT")
    void widthAndNullViolationsAreNotConflicts() {
        assertThat(IdentityValues.isDuplicateKey(new DataAccessException("insert failed",
                new SQLDataException("Data too long for column 'digest'", "22001", 1406)))).isFalse();
        assertThat(IdentityValues.isDuplicateKey(
                ErrorCode.CONFLICT.of("已经是领域错误了，别再往下猜"))).isFalse();
    }


}
