package com.feige.service.domain.course.util;

import javax.crypto.Cipher;
import java.math.BigInteger;
import java.security.KeyFactory;
import java.security.PublicKey;
import java.security.spec.RSAPublicKeySpec;
import java.util.Base64;

/**
 * 正方教务系统登录密码 RSA 加密工具。
 *
 * <p>正方系统（/xtgl/login_slogin.html）登录时密码需 RSA 加密后以 {@code mm} 字段提交。
 * 前端 JS 的加密逻辑为：
 * <pre>
 *   rsaKey.setPublic(b64tohex(modulus), b64tohex(exponent));
 *   enPassword = hex2b64(rsaKey.encrypt(password));   // PKCS#1 v1.5 填充
 * </pre>
 * 公钥来自接口 {@code /xtgl/login_getPublicKey.html}，返回 JSON {@code {modulus, exponent}}，
 * 二者均为 Base64 编码的大整数字节。
 *
 * <p>本工具用标准 {@code java.security} 实现等价逻辑：Base64 解码得到 modulus/exponent 字节，
 * 构造 RSA 公钥，使用 {@code RSA/ECB/PKCS1Padding} 加密，结果再 Base64 编码。无需额外依赖。
 */
public final class ZhengfangRsaEncryptor {

    /** 正方多数实现 exponent 固定为 010001(十六进制) = 65537，解析失败时兜底 */
    private static final BigInteger DEFAULT_EXPONENT = BigInteger.valueOf(65537);

    private ZhengfangRsaEncryptor() {
    }

    /**
     * 使用 Base64 编码的 modulus/exponent 对明文密码进行 RSA 加密。
     *
     * @param password      明文密码
     * @param modulusBase64 公钥模数（Base64）
     * @param exponentBase64 公钥指数（Base64，可为空，空则用 65537）
     * @return Base64 编码的密文
     */
    public static String encrypt(String password, String modulusBase64, String exponentBase64) {
        if (password == null) {
            throw new IllegalArgumentException("password 不能为空");
        }
        if (modulusBase64 == null || modulusBase64.isBlank()) {
            throw new IllegalArgumentException("modulus 不能为空");
        }
        try {
            BigInteger modulus = new BigInteger(1, Base64.getDecoder().decode(modulusBase64));
            BigInteger exponent = parseExponent(exponentBase64);

            RSAPublicKeySpec keySpec = new RSAPublicKeySpec(modulus, exponent);
            KeyFactory keyFactory = KeyFactory.getInstance("RSA");
            PublicKey publicKey = keyFactory.generatePublic(keySpec);

            Cipher cipher = Cipher.getInstance("RSA/ECB/PKCS1Padding");
            cipher.init(Cipher.ENCRYPT_MODE, publicKey);
            byte[] encrypted = cipher.doFinal(password.getBytes(java.nio.charset.StandardCharsets.UTF_8));
            return Base64.getEncoder().encodeToString(encrypted);
        } catch (IllegalArgumentException e) {
            throw e;
        } catch (Exception e) {
            throw new IllegalStateException("正方密码 RSA 加密失败: " + e.getMessage(), e);
        }
    }

    private static BigInteger parseExponent(String exponentBase64) {
        if (exponentBase64 == null || exponentBase64.isBlank()) {
            return DEFAULT_EXPONENT;
        }
        try {
            return new BigInteger(1, Base64.getDecoder().decode(exponentBase64));
        } catch (Exception e) {
            return DEFAULT_EXPONENT;
        }
    }
}
