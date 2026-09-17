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
}
