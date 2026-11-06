package com.feige.v2.content.port;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

import com.feige.v2.content.domain.PartyFacts;
import com.feige.v2.kernel.id.PublicId;

/**
 * 组局事实端口（content_party / content_party_member，组局 v1）。
 *
 * <p>容量与截止的裁决都在实现方：报名走"先占成员行、再条件 UPDATE 容量"的顺序，
 * 由唯一键 + 条件更新共同兜住并发——条件 UPDATE 输掉即满员（调用方收到 {@code FULL}），
 * 绝不靠"先读后写"的检查留竞态窗口。
 */
public interface PartyRepository {

    /** 发布时固化组局事实（与内容写入同一工作单元；一条内容至多一行）。 */
    void saveFacts(long tenantId, PublicId contentId, PartyFacts facts);

    /** 组局行（事实 + 当前有效报名数）；非组局内容返回 empty。 */
    Optional<PartyRow> find(long tenantId, PublicId contentId);

    /** 一页候选的组局行（列表轻量摘要用，单条批量查询防 N+1）。 */
    List<PartyRow> findByContentIds(long tenantId, List<PublicId> contentIds);

    /**
     * 报名。
     *
     * @return JOINED = 新报名；REJOINED = 退出后重新激活；ALREADY_JOINED = 重复报名（幂等空操作，
     *         含截止后重发——已入局的人不该被弱网重试卡成"报名已截止"的假失败）；
     *         FULL = 满员（条件 UPDATE 竞争失败）；DEADLINE_PASSED = 报名已截止；
     *         CLOSED = 组织者已关闭报名
     */
    JoinOutcome join(long tenantId, PublicId contentId, PublicId accountId, Instant now);

    /**
     * 退出报名：置 withdrawn_at 并递减计数。
     *
     * @return QUIT = 本次退出；ALREADY_QUIT = 重复退出（幂等空操作）；NOT_A_MEMBER = 从未报名
     */
    QuitOutcome quit(long tenantId, PublicId contentId, PublicId accountId, Instant now);

    /**
     * 组织者关闭报名（P0-4/8）：CAS {@code closed_at IS NULL}，关闭是终态事实（幂等空操作）。
     *
     * @return true = 本次关闭生效；false = 已被关闭（并发/重放）
     */
    boolean close(long tenantId, PublicId contentId, Instant now);

    /** 当前有效报名人数（withdrawn_at IS NULL）。 */
    long countActive(long tenantId, PublicId contentId);

    /** 某账号在该组局的成员行；从未报名为 empty。 */
    Optional<Member> findMember(long tenantId, PublicId contentId, PublicId accountId);

    /** 有效报名成员（withdrawn_at IS NULL，按加入时间升序）。 */
    List<Member> findMembers(long tenantId, PublicId contentId);

    /** 组局行的存储投影：{@code signedUpCount} 是条件 UPDATE 维护后的当前值。 */
    record PartyRow(PublicId contentId, PartyFacts facts, int signedUpCount, Instant closedAt) {

        public PartyRow(PublicId contentId, PartyFacts facts, int signedUpCount) {
            this(contentId, facts, signedUpCount, null);
        }
    }

    /** 成员行的存储投影：{@code withdrawnAt} 非 null = 已退出（保留行供重新激活）。 */
    record Member(PublicId accountId, Instant joinedAt, Instant withdrawnAt) {

        public boolean active() {
            return withdrawnAt == null;
        }
    }

    enum JoinOutcome {
        JOINED, REJOINED, ALREADY_JOINED, FULL, DEADLINE_PASSED,
        /** 组织者已关闭报名（P0-4/8）：join 恒拒绝，quit 与名册不受影响。 */
        CLOSED
    }

    enum QuitOutcome {
        QUIT, ALREADY_QUIT, NOT_A_MEMBER
    }
}
