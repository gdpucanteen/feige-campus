package com.feige.v2.identity.port;

/**
 * 口令散列端口（实现在 infrastructure，BCrypt cost 由配置给出且不低于 10）。
 *
 * <p>domain/application 只拿到摘要字符串，永远看不到 salt 与算法参数：
 * 一旦摘要被误写进日志或事件，攻击者至少还要面对 BCrypt 的成本。
 */
public interface PasswordHasher {

    /** @return 自描述摘要（含算法与 cost），不得为空 */
    String hash(String rawPassword);
}
