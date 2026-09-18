package com.feige.v2.identity.port;

/**
 * 口令校验端口。
 *
 * <p>实现必须使用常量时间比较，并且不向调用方暴露"摘要长什么样"。
 */
public interface PasswordVerifier {

    boolean matches(String rawPassword, String passwordDigest);

    /** BCrypt cost 提升后旧摘要需要透明重算：为 true 时登录成功即旋转摘要（不改 passwordVersion）。 */
    boolean requiresRehash(String passwordDigest);

    /**
     * 登录名不存在时执行一次等价成本的假校验。
     *
     * <p>依据：真实校验要花几十毫秒，直接返回则"用户名不存在"能在 1ms 内被区分出来，
     * 等于把账号枚举接口开放给任何未登录访客。
     */
    void burnComparableVerificationTime(String rawPassword);
}
