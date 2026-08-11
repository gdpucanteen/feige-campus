package com.feige.service.domain.user.service;

import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.baomidou.mybatisplus.extension.service.IService;
import com.feige.service.domain.user.entity.User;

public interface UserService extends IService<User> {

    /**
     * 微信登录
     */
    LoginResult loginByWechat(String code, String schoolAppId);

    /**
     * 发送手机验证码（OTP）
     * @param encryptedPhone RSA加密的手机号
     * @param clientIp 客户端IP（用于限频）
     */
    void sendSmsCode(String encryptedPhone, String clientIp);

    /**
     * 手机号+验证码登录（OTP两段式）
     * @param encryptedPhone RSA加密的手机号
     * @param code 用户输入的验证码
     */
    LoginResult loginByPhone(String encryptedPhone, String code);

    /**
     * 刷新Token
     */
    String refreshToken(String refreshToken);

    /**
     * 获取用户公开信息
     */
    User getPublicUserInfo(String userId);

    /**
     * 递增用户主页浏览量（原子操作）
     * 修复Bug#27: 原代码未实际递增浏览量
     */
    void incrementHomepageView(String userId);

    /**
     * 分页查询用户(管理后台)
     */
    Page<User> pageUsers(int page, int size, String keyword, Integer state);

    /**
     * 登录结果
     * @param accessToken 访问令牌
     * @param refreshToken 刷新令牌
     * @param user 用户信息
     * @param needSelectSchool PM-001: 是否需要选择学校（schoolId=0 时为 true，前端引导选学校）
     */
    record LoginResult(String accessToken, String refreshToken, User user, boolean needSelectSchool) {

        /** 向后兼容: 默认 needSelectSchool=false */
        public LoginResult(String accessToken, String refreshToken, User user) {
            this(accessToken, refreshToken, user, false);
        }
    }
}
