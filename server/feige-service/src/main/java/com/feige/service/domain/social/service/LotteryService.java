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

    /**
     * V41: 自动开奖 — 扫描"截止时间已到且未开奖(state=0)"的抽奖逐个执行开奖。
     * 复用手动开奖核心逻辑（CAS 抢锁 + SecureRandom 摇号 + 核销码签发 + 中奖通知），
     * 单个抽奖人数不足等业务性失败按既有语义回退 state 并跳过，不影响其余。
     * @return 本轮成功开奖的抽奖数量
     */
    int autoDrawDueLotteries();

    /**
     * V41: 查询当前用户在某抽奖中的结果（是否中奖/核销码/领取状态）。
     * 中奖记录缺核销码时（存量数据）懒生成并回写。
     */
    Map<String, Object> getMyResult(String lotteryId, String userId, Integer schoolId);

    /**
     * V41: 中奖名单（仅创建者或管理员）— 供创建者核对中奖者并逐个按码核销。
     */
    List<?> getWinners(String lotteryId, String operatorUserId, Integer schoolId);

    /**
     * V41: 领奖核销 — 创建者或管理员按中奖者出示的核销码核销（CAS 防重复）。
     * 对齐 V37 活动核销模式。
     * @return 核销结果（中奖人/奖品/核销时间/已核销数）
     */
    Map<String, Object> verifyPrizeByCode(String recordId, String code, String operatorUserId);
}
