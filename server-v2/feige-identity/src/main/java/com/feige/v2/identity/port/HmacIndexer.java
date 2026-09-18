package com.feige.v2.identity.port;

/**
 * 学号等敏感标识的索引端口。
 *
 * <p>两种输出刻意使用不同密钥体系：
 * <ul>
 *   <li>{@link #digest(String)}：无密钥的不可逆摘要，与密文列配对用于校验加密未被篡改；</li>
 *   <li>{@link #index(String)}：带密钥的 HMAC，用于等值查询（"这个学号是否已被占用"）。
 *       轮换 HMAC 密钥只需重建索引列，不影响密文列，反之亦然。</li>
 * </ul>
 * HMAC 索引可能被离线字典攻击还原（学号空间很小），因此它只能用于"是否相同"的判定，
 * 不得当成脱敏结果展示，也不得进事件负载。
 */
public interface HmacIndexer {

    String digest(String plaintext);

    String index(String plaintext);
}
