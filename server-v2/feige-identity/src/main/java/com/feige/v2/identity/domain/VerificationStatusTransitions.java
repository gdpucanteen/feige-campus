package com.feige.v2.identity.domain;

import java.util.Collections;
import java.util.EnumMap;
import java.util.EnumSet;
import java.util.Map;
import java.util.Set;

import com.feige.v2.contracts.access.VerificationStatus;
import com.feige.v2.kernel.error.ErrorCode;

/**
 * 学生认证状态迁移矩阵（唯一权威定义，审核入口与批量到期任务共用）。
 *
 * <p>REJECTED / EXPIRED / REVOKED 一律终态：要恢复只能重新提交生成新的认证记录，
 * 这样每一次结论都有独立的审核人与证据快照，不会出现"改回 VERIFIED 但证据已被替换"。
 */
public final class VerificationStatusTransitions {

    private static final Map<VerificationStatus, Set<VerificationStatus>> ALLOWED = allowed();

    private VerificationStatusTransitions() {
    }

    public static Set<VerificationStatus> allowedTargets(VerificationStatus from) {
        return ALLOWED.getOrDefault(from, Set.of());
    }

    public static boolean allows(VerificationStatus from, VerificationStatus to) {
        return allowedTargets(from).contains(to);
    }

    public static void require(VerificationStatus from, VerificationStatus to, String context) {
        if (!allows(from, to)) {
            throw ErrorCode.CONFLICT.of(context + "：学生认证状态不允许从 " + from + " 迁移到 " + to
                    + "（合法目标 " + allowedTargets(from) + '}');
        }
    }

    /** 终态不可再审核；PENDING 是唯一可审核状态（与 {@link VerificationStatus#reviewable()} 一致）。 */
    public static boolean terminal(VerificationStatus status) {
        return allowedTargets(status).isEmpty();
    }

    private static Map<VerificationStatus, Set<VerificationStatus>> allowed() {
        Map<VerificationStatus, Set<VerificationStatus>> map = new EnumMap<>(VerificationStatus.class);
        map.put(VerificationStatus.UNVERIFIED, EnumSet.of(VerificationStatus.PENDING));
        map.put(VerificationStatus.PENDING, EnumSet.of(VerificationStatus.VERIFIED, VerificationStatus.REJECTED,
                VerificationStatus.EXPIRED, VerificationStatus.REVOKED));
        map.put(VerificationStatus.VERIFIED, EnumSet.of(VerificationStatus.EXPIRED, VerificationStatus.REVOKED));
        map.put(VerificationStatus.REJECTED, Collections.emptySet());
        map.put(VerificationStatus.EXPIRED, Collections.emptySet());
        map.put(VerificationStatus.REVOKED, Collections.emptySet());
        return Map.copyOf(map);
    }
}
