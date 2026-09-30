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
 * 重算是幂等的（{@code listStalePolicyVersion} 按版本谓词挑选，处理过的行自然缩出集合）。
 * {@code MAX_PAGES} 是防异常数据（如版本回拨造成谓词永不收敛）的兜底闸，到数即停并在
 * 回执里带 {@code truncated} 标记，绝不静默吞掉剩余页。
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
                truncated = true;
                break;
            }
        }
        return "access-policy-changed:school=" + schoolId + ":v" + previousVersion + "->v" + policyVersion
                + ":pages=" + pages + ":reindexed=" + reindexed + ":evicted=" + evicted
                + ":sharesRevoked=" + revokedShares + (truncated ? ":truncated" : "");
    }
}
