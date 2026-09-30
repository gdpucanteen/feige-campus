package com.feige.v2.bootstrap.event;

import java.util.Objects;

import com.feige.v2.contracts.event.DomainEventEnvelope;
import com.feige.v2.content.application.ContentApplicationService;
import com.feige.v2.content.application.ContentApplicationService.PolicyChange;

/**
 * {@code accessPolicy.changed}（feige.v2.search.queue，identity 生产）→ 内容侧失效与重索引驱动。
 *
 * <p>这是 {@code ContentApplicationService#handleAccessPolicyChange} 的<b>第一个生产消费者</b>：
 * 内容搜索镜像行按写入当时的 {@code policy_version} 过滤（版本不等即被抑制），策略一变、
 * 旧版本镜像整体失明——此前该重算入口只有单元测试调用，学校策略每次变更后该校搜索
 * 静默清空，直到内容被逐条再编辑才"部分复活"。本处理器把断裂接上：消费事件、按
 * {@code nextCursor} 分页驱动重算（镜像重写 + 缓存旧 key 失效 + 分享令牌作废）。
 *
 * <p>分页语义：{@code handleAccessPolicyChange} 每次调用是独立事务、处理一页；
 * 本处理器在一次投递内循环驱动到 {@code hasMore=false}。中途失败由 Inbox 整体重投——
 * 重算是幂等且<b>可收敛</b>的：脏集合按"镜像行版本落后于目标版本"挑选（镜像重写即推进），
 * 处理过的行自然缩出集合（论坛审查 2026-10-01 P1-N3）。
 * {@code MAX_PAGES} 是单次投递的兜底闸，到数即抛可重试异常让 Inbox 重投续跑——每次重投都
 * 真实推进，重试预算就是异常数据的最终边界。
 *
 * <p>负载不携带 previousVersion：策略版本恒为 CAS +1 递增（{@code JooqSchoolAccessPolicyRepository
 * #update} 写 {@code expected + 1}），取 {@code policyVersion - 1} 即变更前版本，用于构造
 * 旧缓存 key 的失效集合。负载缺字段即 {@code VALIDATION_FAILED} 死信（负载契约漂移，重试无解）。
 */
public final class AccessPolicyChangeHandler {

    /** 单次投递最大页数：50 页 × 每页 50 条 = 2500 条/投递，异常数据到此为止。 */
    static final int MAX_PAGES = 50;

    private final ContentApplicationService contents;
    private final int pageSize;

    public AccessPolicyChangeHandler(ContentApplicationService contents) {
        this(contents, 50);
    }

    AccessPolicyChangeHandler(ContentApplicationService contents, int pageSize) {
        this.contents = Objects.requireNonNull(contents, "contents");
        this.pageSize = pageSize;
    }

    public String onAccessPolicyChanged(DomainEventEnvelope<?> envelope) {
        var payload = EventPayloads.payloadOf(envelope);
        long schoolId = EventPayloads.requireLong(payload, "schoolId");
        long policyVersion = EventPayloads.requireLong(payload, "policyVersion");
        if (policyVersion < 1) {
            throw com.feige.v2.kernel.error.ErrorCode.VALIDATION_FAILED
                    .of("accessPolicy.changed 负载 policyVersion 非法: " + policyVersion);
        }
        long previousVersion = policyVersion - 1;

        int pages = 0;
        int reindexed = 0;
        int evicted = 0;
        int revokedShares = 0;
        String cursor = null;
        boolean truncated = false;
        while (true) {
            PolicyChange page = contents.handleAccessPolicyChange(schoolId, previousVersion, policyVersion,
                    cursor, pageSize);
            pages++;
            reindexed += page.reindexedContentIds().size();
            evicted += page.evictedKeys();
            revokedShares += page.revokedShareGrants();
            cursor = page.nextCursor();
            if (!page.hasMore() || cursor == null) {
                break;
            }
            if (pages >= MAX_PAGES) {
                // 截断不再以回执字符串了事（此前 ":truncated" 无人消费，尾部静默失明）：
                // 抛可重试异常让 Inbox 重投续跑；镜像版本收敛标记保证每次重投都真实推进，
                // 重试预算（maxAttempts × MAX_PAGES 页）即是异常数据的最终边界。
                throw new IllegalStateException("accessPolicy.changed 单次投递超过 MAX_PAGES=" + MAX_PAGES
                        + " 页仍未收敛，交还重投续跑：school=" + schoolId + " v" + previousVersion + "->v"
                        + policyVersion + " pages=" + pages + " reindexed=" + reindexed);
            }
        }
        return "access-policy-changed:school=" + schoolId + ":v" + previousVersion + "->v" + policyVersion
                + ":pages=" + pages + ":reindexed=" + reindexed + ":evicted=" + evicted
                + ":sharesRevoked=" + revokedShares;
    }
}
