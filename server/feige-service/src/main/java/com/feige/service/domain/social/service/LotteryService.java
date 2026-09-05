package com.feige.service.domain.social.service;

import com.baomidou.mybatisplus.extension.service.IService;
import com.feige.service.domain.social.entity.LotteryActivity;

import java.util.List;
import java.util.Map;

/**
 * 抽奖Service接口
 */
public interface LotteryService extends IService<LotteryActivity> {

    /**
     * 创建抽奖活动（含奖品）
     * @return 抽奖活动ID
     */
    String createLottery(String userId, String contentId, Integer schoolId,
                         String title, String description, String joinCondition,
                         Integer minParticipants, String deadlineStr,
                         List<Map<String, Object>> prizesData);

    /**
     * 用户参与抽奖
     */
    void participate(String lotteryId, String userId);

    default void participate(String lotteryId, String userId, Integer schoolId) {
        participate(lotteryId, userId);
    }

    /**
     * 手动开奖
     * @return 中奖结果
     */
    Map<String, Object> drawLottery(String lotteryId, String userId);

    default Map<String, Object> drawLottery(String lotteryId, String userId, Integer schoolId) {
        return drawLottery(lotteryId, userId);
    }

    /**
     * 根据帖子ID获取抽奖详情
     */
    Map<String, Object> getLotteryByContentId(String contentId);

    default Map<String, Object> getLotteryByContentId(String contentId, Integer schoolId) {
        return getLotteryByContentId(contentId);
    }

    /**
     * 获取奖项列表
     */
    List<?> getPrizes(String lotteryId);

    default List<?> getPrizes(String lotteryId, Integer schoolId) {
        return getPrizes(lotteryId);
    }

    /**
     * 取消抽奖活动
     */
    void cancelLottery(String lotteryId, String userId);

    default void cancelLottery(String lotteryId, String userId, Integer schoolId) {
        cancelLottery(lotteryId, userId);
    }

    /**
     * 检查用户是否已参与
     */
    boolean checkParticipated(String lotteryId, String userId);

    default boolean checkParticipated(String lotteryId, String userId, Integer schoolId) {
        return checkParticipated(lotteryId, userId);
    }
}
