package com.feige.service.domain.user.service;

import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.baomidou.mybatisplus.extension.service.IService;
import com.feige.service.domain.user.entity.User;

import java.util.List;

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
     * V58: 管理员忘记密码 — 向绑定手机号发送密码重置验证码
     * 与 sendSmsCode 同一 Redis 键空间（VERIFY_CODE_KEY + phoneHash），
     * 60秒手机号限频 + IP限频；由调用方完成管理员资格与账号存在性校验（防枚举）。
     * @param phone 已解密的明文手机号
     */
    void sendAdminPasswordResetCode(String phone);

    /**
     * V58: 管理员忘记密码 — 校验短信验证码并写入新密码哈希
     * 验证码一次性消费（防爆破次数上限 + 常量时间比较），
     * BCrypt 哈希由调用方（Web 层持有 PasswordEncoder）完成后传入。
     * @param user 已加载的目标账号（调用方完成管理员资格校验）
     * @param smsCode 用户输入的短信验证码
     * @param encodedNewPassword BCrypt 编码后的新密码哈希
     */
    void verifySmsCodeAndUpdatePassword(User user, String smsCode, String encodedNewPassword);

    /**
     * 手机号+验证码登录（OTP两段式）
     * @param encryptedPhone RSA加密的手机号
     * @param code 用户输入的验证码
     */
    LoginResult loginByPhone(String encryptedPhone, String code);

    /**
     * P2-7: 绑定邀请关系 — inviteCode 为邀请人 userId
     * 幂等：仅当被邀请人 inviter 为空时绑定并给邀请人发奖（+20 分，actionType=9）
     * 校验：邀请人存在且状态正常、不能邀请自己
     */
    void bindInviter(String newUserId, String inviteCode);

    /**
     * P2-7: 邀请排行榜 — 按成功邀请人数倒序，返回前 N 名（含昵称/头像/邀请人数）
     */
    java.util.List<java.util.Map<String, Object>> inviteRankTop(int limit);

    /**
     * 刷新Token
     * P1修复: 返回新的 accessToken + refreshToken（轮换），旧 refreshToken 自动失效
     */
    RefreshResult refreshToken(String refreshToken);

    /**
     * 获取用户公开信息
     */
    User getPublicUserInfo(String userId);

    /**
     * TECH-DEBT-004: 按昵称模糊搜索用户摘要（跨限界上下文门面方法）。
     * <p>供 content 等其他域的搜索场景使用，替代直接注入 UserMapper。
     * 仅返回未封禁(userState=0)用户，且只含公开字段（userId/nickName/headimgUrl/scores），
     * 不暴露 phone/password/openId 等敏感信息。
     *
     * @param keyword 昵称关键词（自动 trim、截断至30字符；空白时返回空列表）
     * @param limit   返回上限（&lt;=0 时返回空列表）
     */
    List<UserBrief> searchByNickname(String keyword, int limit);

    /**
     * 递增用户主页浏览量（原子操作）
     * 修复Bug#27: 原代码未实际递增浏览量
     */
    void incrementHomepageView(String userId);

    /**
     * 审计合规修复(实名制): 用户是否已绑定手机号(以 phoneHash 非空为准)——交易发布类入口的实名门槛判据
     */
    boolean hasBoundPhone(String userId);

    /**
     * 分页查询用户(管理后台) — 审计P1租户隔离重载: schoolId 非空时仅返回该校用户，null 为平台全量
     */
    Page<User> pageUsers(int page, int size, String keyword, Integer state, Integer schoolId);

    /**
     * 旧 4 参签名保留委托语义（既有调用方/单测兼容）
     */
    default Page<User> pageUsers(int page, int size, String keyword, Integer state) {
        return pageUsers(page, size, keyword, state, null);
    }

    /**
     * T2.4: 用户注销 — 真实清理流程，不是假注销。
     * <p>流程：
     * <ol>
     *   <li>校验用户存在且未已注销</li>
     *   <li>状态位置为 3（注销冷静期），记录注销请求时间</li>
     *   <li>个人信息字段立即匿名化（昵称/头像/手机号/邮箱/身份证/学号/openId/城市/简介/IP）</li>
     *   <li>冷静期（15天）到期后由 processPendingDeletions 完成物理清理</li>
     * </ol>
     *
     * @param userId 待注销用户ID
     */
    void deleteAccount(String userId);

    /**
     * T2.4: 处理冷静期到期的注销请求 — 完成物理清理。
     * <p>由定时任务调用，将冷静期到期的用户(userState=3)的关联内容匿名化，
     * 并将用户状态置为 4（已注销）。
     *
     * @return 已处理的注销数量
     */
    int processPendingDeletions();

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

    /**
     * P1修复: Token 刷新结果 — 包含新的 accessToken 和轮换后的 refreshToken
     */
    record RefreshResult(String accessToken, String refreshToken) {}

    /**
     * TECH-DEBT-004: 用户搜索摘要（只读，仅公开字段）。
     * 跨域搜索场景专用，禁止携带 phone/password/openId/unionId 等敏感字段。
     */
    record UserBrief(String userId, String nickName, String headimgUrl, int scores) {}
}
