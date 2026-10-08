package com.feige.v2.content.port;

import java.util.Map;
import java.util.Optional;

import com.feige.v2.kernel.id.PublicId;

/**
 * 投票事实端口（content_poll_vote，V57）：一人一票，改票 = 更新选项。
 *
 * <p>计票口径：{@code countsByOption} 只统计本内容的有效票；{@code totalVoters} 与
 * 选项计数之和恒等（唯一键保证一人恰一行）。
 */
public interface PollVoteRepository {

    /**
     * 投票/改票。
     *
     * @return true = 本次写入（首票或改票）；false = 重复投同一选项（幂等空操作）
     */
    boolean vote(long tenantId, PublicId contentId, PublicId voterId, PublicId optionId);

    /** 选项 ID → 计数；未有任何票的选项不出现在结果里（调用方按 0 补齐）。 */
    Map<PublicId, Long> countsByOption(long tenantId, PublicId contentId);

    /** voter 在该投票帖当前投的选项；未投为 empty。 */
    Optional<PublicId> findMyOption(long tenantId, PublicId contentId, PublicId voterId);

    /** 该投票帖的总票数（= 总投票人数）。 */
    long totalVoters(long tenantId, PublicId contentId);
}
