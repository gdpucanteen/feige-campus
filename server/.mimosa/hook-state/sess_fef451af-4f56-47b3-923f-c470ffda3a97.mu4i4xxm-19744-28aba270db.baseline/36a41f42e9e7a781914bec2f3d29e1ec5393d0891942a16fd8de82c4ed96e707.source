package com.feige.common.event;

/**
 * 用户注册事件 — 由 User 上下文发布
 * <p>
 * 消费方: Social 上下文（初始化用户社交数据）、Operation 上下文（统计注册量）
 * </p>
 *
 * @param userId   用户ID
 * @param schoolId 学校ID
 * @param registerType 注册方式（wechat=微信, phone=手机号）
 */
public class UserRegisteredEvent extends DomainEvent {

    private final String userId;
    private final Integer schoolId;
    private final String registerType;

    public UserRegisteredEvent(String userId, Integer schoolId, String registerType) {
        this.userId = userId;
        this.schoolId = schoolId;
        this.registerType = registerType;
    }

    public String getUserId() { return userId; }
    public Integer getSchoolId() { return schoolId; }
    public String getRegisterType() { return registerType; }
}
