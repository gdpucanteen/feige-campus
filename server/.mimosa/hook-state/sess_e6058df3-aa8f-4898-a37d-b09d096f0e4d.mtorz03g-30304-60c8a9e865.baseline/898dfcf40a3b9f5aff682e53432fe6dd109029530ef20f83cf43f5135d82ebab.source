package com.feige.service.domain.operation.service;

/**
 * 弹窗"不再提醒"服务（operation 限界上下文）
 * 对外暴露弹窗免打扰的查询与设置能力，供其他限界上下文通过服务调用，
 * 避免跨上下文直接访问 PopupNoRemindMapper。
 */
public interface PopupNoRemindService {

    /**
     * 判断用户是否已对指定弹窗类型设置"不再提醒"
     */
    boolean hasNoRemind(String userId, String popupType, Long schoolId);

    /**
     * 设置"不再提醒"（幂等：已存在则忽略）
     * @param popupType 弹窗类型，必须在白名单内
     */
    void setNoRemind(String userId, String popupType, Long schoolId);
}
