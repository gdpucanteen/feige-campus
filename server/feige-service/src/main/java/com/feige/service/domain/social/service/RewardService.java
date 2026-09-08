package com.feige.service.domain.social.service;

import com.baomidou.mybatisplus.extension.service.IService;
import com.feige.service.domain.social.entity.Reward;

/**
 * 悬赏Service接口
 */
public interface RewardService extends IService<Reward> {

    /**
     * 创建悬赏
     */
    Reward createReward(Reward reward, String userId);

    /**
     * 获取帖子悬赏信息
     */
    Reward getRewardByContentId(String contentId);

    /**
     * 领取悬赏(指定回答者)
     */
    void claimReward(String rewardId, String answerId, String userId);

    /**
     * 完成悬赏
     */
    void finishReward(String rewardId, String userId);

    /**
     * 管理端直接结赏（绕过发布者校验，状态流转与正常结赏 finishReward 完全一致: 1→2 并记录 end_time）
     * 幂等: 悬赏已是已完成(rewardState=2)时直接返回成功。
     *
     * @param rewardId   悬赏ID
     * @param operatorId 操作管理员ID（审计日志用）
     */
    void adminSettleReward(String rewardId, String operatorId);
}
