package com.feige.service.domain.social.service;

import java.util.List;
import java.util.Map;

/**
 * 企业微信服务接口
 * 任务#6: 进群弹窗 — 企微API集成
 */
public interface WeChatWorkService {

    /**
     * 获取企微 access_token
     */
    String getAccessToken(String corpId, String corpSecret);

    /**
     * 获取群成员列表
     */
    List<String> getGroupMemberIds(String accessToken, String groupId);

    /**
     * 检查用户是否在群中
     */
    boolean isUserInGroup(String userId, String schoolId);

    /**
     * 判断是否需要展示进群弹窗
     */
    Map<String, Object> checkPopup(String userId, String schoolId);

    /**
     * 记录弹窗"不再提醒"（幂等）
     * popupType 白名单校验在此执行，非法类型抛出 BusinessException
     */
    void setNoRemind(String userId, String popupType, Long schoolId);
}
