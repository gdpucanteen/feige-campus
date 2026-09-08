package com.feige.service.domain.social.service;

import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.feige.service.domain.social.entity.InviteCodeParticipant;
import com.feige.service.domain.social.entity.SevenDayCouple;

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

    // ============ 管理端查询 ============

    /**
     * 管理端: 按抽奖ID分页返回邀请码抽奖参与者名单（含中奖标记）
     *
     * @param lotteryId      邀请码抽奖活动ID（不存在时抛 NOT_FOUND）
     * @param page           页码
     * @param pageSize       页大小
     * @param callerSchoolId 调用方学校租户（null=平台超管，跳过租户校验；
     *                       非空且与活动 schoolId 不一致时抛 FORBIDDEN）
     */
    Page<InviteCodeParticipant> pageInviteCodeParticipants(String lotteryId, int page, int pageSize, Integer callerSchoolId);

    /**
     * 管理端: 分页返回七日情侣已成对名单（含双方 userId/昵称、批次、配对时间）
     *
     * @param page      页码
     * @param pageSize  页大小
     * @param schoolId  学校租户过滤（null=全部，仅超管使用）
     * @param batchNum  可选，批次号过滤
     */
    Page<SevenDayCouple> pageSevenDayCouples(int page, int pageSize, Integer schoolId, String batchNum);
}
