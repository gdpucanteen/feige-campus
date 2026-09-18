package com.feige.v2.platform.port;

import java.util.Objects;
import java.util.Set;

import com.feige.v2.kernel.id.PublicId;

/**
 * 检索侧策略过滤条件：由 {@link ContentAccessGateway#policyFilterFor} 从策略实现取得结论，
 * 搜索/AI 只负责把它**在查询之前**下推到索引后端，绝不参与判定本身。
 *
 * <p>这条边界是 V2 的硬规则：主执行文档 附录B Task 10 要求"查询先构造 policy filter，
 * 不允许先全量召回再靠前端过滤"。因此本对象一旦生成就随查询一起交给 adapter，
 * 由 ES query / MySQL WHERE 真正落地；上层拿不到"未过滤的原始召回"。
 *
 * @param tenantId           当前安全租户（服务端签发，客户端不可覆盖）
 * @param policyVersion      生成条件时使用的学校策略版本；缓存 key 与 ES filter 必带
 * @param readableSchoolIds  可命中的学校范围；空集表示只能命中不受学校范围限制的公开文档
 * @param verifiedOnly       结论：只有作者发布时已认证的内容可命中
 * @param sameSchoolOnly     结论：作者认证校必须落在 {@link #readerVerificationSchoolId}
 * @param readerVerificationSchoolId 读者认证所属学校；未认证为 {@code null}
 * @param readerVerified     策略结论：读者是否已认证（认证内容只对已认证读者召回）
 * @param readerId           读者身份，用于"作者本人的 PRIVATE 内容"这类自我可见范围；
 *                           需要收窄权限时可以置空，任何情况下都不放宽
 * @param deniedStates       永不命中的内容状态（DELETED / HIDDEN 等）
 */
public record PolicyFilter(
        long tenantId,
        long policyVersion,
        Set<Long> readableSchoolIds,
        boolean verifiedOnly,
        boolean readerVerified,
        boolean sameSchoolOnly,
        Long readerVerificationSchoolId,
        PublicId readerId,
        Set<String> deniedStates) {

    public PolicyFilter {
        readableSchoolIds = Set.copyOf(Objects.requireNonNull(readableSchoolIds, "readableSchoolIds"));
        deniedStates = Set.copyOf(Objects.requireNonNull(deniedStates, "deniedStates"));
        if (policyVersion < 1) {
            throw new IllegalArgumentException("策略版本非法: " + policyVersion);
        }
        if (sameSchoolOnly && readerVerificationSchoolId == null) {
            // 要求同校但读者没有认证校：只能命中无学校范围的内容，属于收窄而非放宽
            sameSchoolOnly = false;
        }
    }

    /**
     * 只保留"不受学校范围限制的公开内容"。
     *
     * <p>用途：AI 会话关闭校内上下文（{@code ai_conversation.school_context = 0}）时，
     * RAG 不得检索校内内容。这是把范围**缩小**的操作，因此允许在平台侧执行；
     * 任何放宽范围的需求都必须回到 {@link ContentAccessGateway} 由策略实现给出结论。
     */
    public PolicyFilter narrowedToUnscopedOnly() {
        return new PolicyFilter(tenantId, policyVersion, Set.of(), verifiedOnly, readerVerified, false,
                readerVerificationSchoolId, null, deniedStates);
    }

    /** 该条件是否已经不含任何学校范围（用于断言"关闭校内上下文"确实生效）。 */
    public boolean schoolScopeEmpty() {
        return readableSchoolIds.isEmpty();
    }

    public boolean denies(String state) {
        return state != null && deniedStates.contains(state);
    }

    /**
     * 本条件是否**不宽于** {@code other}（本条件命中的集合必须是 other 的子集）。
     *
     * <p>用于 AI 侧"关闭校内上下文"这类收窄操作的前置断言：任何可能放宽范围的改写在
     * 类型层面就不允许通过本方法，调用方拿到 false 必须直接失败。
     */
    public boolean noWiderThan(PolicyFilter other) {
        if (other == null) {
            return false;
        }
        return tenantId == other.tenantId
                && policyVersion == other.policyVersion
                && other.readableSchoolIds.containsAll(readableSchoolIds)
                && containsAllStrict(deniedStates, other.deniedStates)
                && readerVerified == other.readerVerified
                && (!verifiedOnly || other.verifiedOnly)
                && (!sameSchoolOnly || other.sameSchoolOnly)
                && (readerId == null || readerId.equals(other.readerId));
    }

    private static boolean containsAllStrict(java.util.Set<String> candidate, java.util.Set<String> base) {
        return candidate.containsAll(base);
    }
}
