package com.feige.service.domain.social.service;

import java.util.Map;

/**
 * 社交功能服务接口
 * 包含: 七日情侣 / 邀请码抽奖
 */
public interface SocialFeatureService {

    // ============ 七日情侣 ============

    /** 七日情侣报名 */
    Map<String, Object> sevenDaySignup(String userId, Integer schoolId, String batchNum, String sex, String education);

    /** 获取用户报名信息及配对状态 */
    Map<String, Object> sevenDayGetUserInfo(String userId, Integer schoolId, String batchNum);

    /** 心动广场 — 心动某人 */
    Map<String, Object> sevenDayLikePerson(String userId, Integer schoolId, String batchNum, String targetUserId, int likeState);

    /** 判断心动是否双向匹配 */
    Map<String, Object> sevenDayJudgeLikeState(String userId, Integer schoolId, String batchNum, String targetUserId);

    /** 退出心动广场 */
    void sevenDayQuitSquare(String userId, Integer schoolId, String batchNum);

    /** 获取我心动的用户列表 */
    Object sevenDayGetMyLikes(String userId, Integer schoolId, String batchNum);

    /** 获取心动我的用户列表 */
    Object sevenDayGetWhoLikesMe(String userId, Integer schoolId, String batchNum);

    // ============ 邀请码抽奖 ============

    /** 获取邀请码抽奖信息(首次进入自动注册) */
    Map<String, Object> inviteLotteryGetInfo(String userId, Integer schoolId);

    /** 输入邀请码获得额外抽奖码 */
    Map<String, Object> inviteLotteryEnterCode(String userId, Integer schoolId, String inputCode);

    /** 开奖 */
    Map<String, Object> inviteLotteryDraw(String userId, Integer schoolId);
}
