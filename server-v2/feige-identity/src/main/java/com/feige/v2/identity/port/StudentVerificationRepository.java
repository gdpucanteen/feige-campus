package com.feige.v2.identity.port;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

import com.feige.v2.contracts.access.VerificationStatus;
import com.feige.v2.identity.domain.StudentVerification;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.pagination.CursorPage;

/**
 * 学生认证仓储端口。
 *
 * <p>{@code now} 由调用方（应用层从 {@code TimeProvider} 取）传入：是否"仍然有效"是业务判定，
 * 不能下沉给数据库的 {@code NOW()}，否则单测无法验证过期分支，多实例时钟偏移也会改变结论。
 */
public interface StudentVerificationRepository {

    Optional<StudentVerification> findById(PublicId verificationId);

    /** 占坑判定（重复申请）：PENDING 或尚未过期的 VERIFIED。 */
    Optional<StudentVerification> findOccupyingSlot(PublicId accountId, long schoolId, Instant now);

    /**
     * 学号占用判定（HMAC 索引冲突）：同一学校内同一学号只能绑定一个账号。
     *
     * @param excludeAccountId 允许同一账号重新提交时排除自己
     */
    Optional<StudentVerification> findOccupyingHmacIndex(String hmacIndex, long schoolId,
                                                         PublicId excludeAccountId, Instant now);

    List<StudentVerification> findByAccountAndSchool(PublicId accountId, long schoolId);

    Optional<StudentVerification> findLatestForAccount(PublicId accountId, long schoolId, Instant now);

    /** 审核队列；游标是上一页最后一条 verificationId。 */
    CursorPage<StudentVerification> listForReview(long schoolId, VerificationStatus status,
                                                  PublicId afterVerificationId, int limit);

    /** 到期批处理：按 verificationId 游标扫描 deadline 已过的记录。 */
    List<StudentVerification> findDueForExpiry(Instant now, PublicId afterVerificationId, int limit);

    StudentVerification insert(StudentVerification verification);

    StudentVerification update(StudentVerification next, long expectedVersion);
}
