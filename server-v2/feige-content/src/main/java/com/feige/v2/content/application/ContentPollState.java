package com.feige.v2.content.application;

import java.util.List;

import com.feige.v2.kernel.id.PublicId;

/**
 * 投票帖的读出口状态（详情与投票回执共用同一形状）。
 *
 * <p>{@code myOptionId} 是<b>读者维度</b>事实：只在详情出口按请求现算（缓存只存共享投影，
 * 绝不落 myVote）；未登录或未投为 null。选项顺序与 {@code content_poll_option.option_index} 一致。
 */
public record ContentPollState(PublicId contentId, List<OptionState> options, long totalVoters,
                               PublicId myOptionId) {

    public ContentPollState {
        options = options == null ? List.of() : List.copyOf(options);
    }

    /** 单个选项的展示态：计数为 0 也必须在场（新选项/冷门选项不能消失）。 */
    public record OptionState(PublicId optionId, String label, long voteCount) {
    }
}
