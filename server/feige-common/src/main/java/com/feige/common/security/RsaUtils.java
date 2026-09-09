package com.feige.common.security;

import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import com.feige.common.exception.BusinessException;
import com.feige.common.result.ErrorCode;
import javax.crypto.BadPaddingException;
import javax.crypto.Cipher;
import javax.crypto.IllegalBlockSizeException;
import javax.crypto.spec.OAEPParameterSpec;
import javax.crypto.spec.PSource;
import java.math.BigInteger;
import java.nio.charset.StandardCharsets;
import java.security.*;
import java.security.spec.MGF1ParameterSpec;
import java.security.spec.PKCS8EncodedKeySpec;
import java.security.spec.RSAPrivateKeySpec;
import java.security.spec.RSAPublicKeySpec;
import java.util.Base64;

/**
 * RSA-OAEP 工具类 — 用于手机号加密传输
 * 前端公钥加密 → 后端私钥解密
 * 
 * Bug Fix #11: 修复公钥提取逻辑 — 使用RSAPrivateKeySpec获取modulus
 * 而非错误地用RSAPublicKeySpec从私钥中提取
 */
@Slf4j
@Component
public class RsaUtils {

    private final PrivateKey privateKey;
    private final PublicKey publicKey;
    private final String publicKeyBase64;

    public RsaUtils(
            @Value("${rsa.private-key-base64:}") String privateKeyBase64,
            @Value("${rsa.dev-key-file:}") String devKeyFile
    ) throws Exception {
        KeyFactory kf = KeyFactory.getInstance("RSA");

        // BUG-P0-1 修复: 使用局部变量避免 final 字段在 try/catch 中重复赋值
        // Java 编译器不允许 final 字段在 try 块和 catch 块中都被赋值，
        // 因为无法静态确定 try 块中的异常发生在赋值之前还是之后。
        // 解决方案: 先用局部变量持有结果，在构造函数末尾一次性赋值给 final 字段。
        PrivateKey loadedKey;

        if (privateKeyBase64 != null && !privateKeyBase64.isEmpty()) {
            // 从配置的PKCS8私钥恢复
            byte[] keyBytes = Base64.getDecoder().decode(privateKeyBase64);
            PKCS8EncodedKeySpec spec = new PKCS8EncodedKeySpec(keyBytes);
            loadedKey = kf.generatePrivate(spec);
            log.info("RSA私钥已从配置加载");
        } else if (devKeyFile != null && !devKeyFile.isEmpty()) {
            // INFRA-026修复: 开发环境从文件加载固定密钥对，避免每次启动生成新密钥
            // 文件格式: Base64编码的PKCS8私钥
            try {
                String fileContent = java.nio.file.Files.readString(java.nio.file.Paths.get(devKeyFile)).trim();
                byte[] keyBytes = Base64.getDecoder().decode(fileContent);
                PKCS8EncodedKeySpec spec = new PKCS8EncodedKeySpec(keyBytes);
                loadedKey = kf.generatePrivate(spec);
                log.info("RSA私钥已从开发环境密钥文件加载: {}", devKeyFile);
            } catch (Exception e) {
                log.warn("从文件加载RSA密钥失败，回退到生成临时密钥: file={}, error={}", devKeyFile, e.getMessage());
                loadedKey = generateTemporaryKeyPair();
            }
        } else {
            // 开发环境: 自动生成RSA密钥对
            loadedKey = generateTemporaryKeyPair();
            log.warn("RSA私钥未配置，使用临时密钥对（仅限开发环境，生产环境请配置rsa.private-key-base64或rsa.dev-key-file）");
        }

        // 一次性赋值给 final 字段
        this.privateKey = loadedKey;

        // Bug Fix #11: 正确从私钥提取公钥
        // 1. 使用 RSAPrivateKeySpec 获取 modulus
        RSAPrivateKeySpec privateSpec = kf.getKeySpec(privateKey, RSAPrivateKeySpec.class);
        // 2. 用 modulus + 标准公钥指数(65537) 构造公钥
        RSAPublicKeySpec publicSpec = new RSAPublicKeySpec(
            privateSpec.getModulus(),
            BigInteger.valueOf(65537)  // RSA标准公钥指数 F4
        );
        this.publicKey = kf.generatePublic(publicSpec);

        // 3. 编码为X.509格式（前端使用的标准格式）
        this.publicKeyBase64 = Base64.getEncoder().encodeToString(
            publicKey.getEncoded()  // X.509 SubjectPublicKeyInfo 格式
        );
    }

    /** 非对称算法标识（密钥对生成用，仅开发环境临时密钥） */
    private static final String KEY_PAIR_ALGORITHM = "RSA";

    /**
     * INFRA-026修复: 生成临时RSA密钥对（仅开发环境）
     */
    private PrivateKey generateTemporaryKeyPair() throws Exception {
        KeyPairGenerator kpg = KeyPairGenerator.getInstance(KEY_PAIR_ALGORITHM);
        kpg.initialize(3072);
        KeyPair kp = kpg.generateKeyPair();
        return kp.getPrivate();
    }

    /**
     * 获取公钥Base64（X.509格式，前端用于加密）
     */
    public String getPublicKeyBase64() {
        return publicKeyBase64;
    }

    /**
     * 使用私钥解密（双格式兼容：RSA-OAEP-SHA256 优先，PKCS#1 v1.5 回退）
     * <p>
     * BUG-1修复:
     * 1. JCA 转换名 "RSA/ECB/OAEPWithSHA-256AndMGF1Padding" 只固定 OAEP 主摘要为 SHA-256，
     *    MGF1 的哈希默认落到 SHA-1。而前端 Web Crypto RSA-OAEP（小程序 rsa.ts / H5，
     *    importKey 时 hash:'SHA-256'）按 W3C 规范主摘要与 MGF1 均使用 SHA-256，
     *    两者密文格式不兼容，按默认参数解密必然抛 BadPaddingException。
     *    故解密时显式传入 OAEPParameterSpec 固定 digest=SHA-256 且 MGF1=SHA-256。
     * 2. 管理后台登录（apps/admin auth.ts）历史上使用 JSEncrypt，其密文为 PKCS#1 v1.5
     *    填充（JSEncrypt 不支持 OAEP），按 OAEP 解密会抛 BadPaddingException。
     *    此时回退 "RSA/ECB/PKCS1Padding" 再试，实现双格式平滑兼容：
     *    两类客户端（WebCrypto-OAEP / JSEncrypt-PKCS1）的密文均可在后端解密，
     *    加密侧各客户端保持现状（OAEP 仍为首选格式），无需前端同步发版。
     */
    public String decrypt(String encryptedBase64) {
        try {
            byte[] input = Base64.getDecoder().decode(encryptedBase64);
            byte[] decrypted;
            try {
                // 优先: OAEP(digest=SHA-256, MGF1=SHA-256) — 与 Web Crypto RSA-OAEP(SHA-256) 密文对齐
                Cipher cipher = Cipher.getInstance("RSA/ECB/OAEPWithSHA-256AndMGF1Padding");
                cipher.init(Cipher.DECRYPT_MODE, privateKey,
                        new OAEPParameterSpec("SHA-256", "MGF1", MGF1ParameterSpec.SHA256, PSource.PSpecified.DEFAULT));
                decrypted = cipher.doFinal(input);
            } catch (BadPaddingException | IllegalBlockSizeException e) {
                // 回退: PKCS#1 v1.5 — 兼容 JSEncrypt（管理后台登录）产出的密文
                Cipher cipher = Cipher.getInstance("RSA/ECB/PKCS1Padding");
                cipher.init(Cipher.DECRYPT_MODE, privateKey);
                decrypted = cipher.doFinal(input);
            }
            return new String(decrypted, StandardCharsets.UTF_8);
        } catch (Exception e) {
            log.error("RSA解密失败: {}", e.getMessage());
            throw new BusinessException(ErrorCode.SYSTEM_ERROR, "解密失败");
        }
    }

    /**
     * HMAC-SHA256 哈希（用于手机号索引查询）
     * 将手机号生成不可逆哈希，用于数据库等值查询
     * <p>
     * COMMON-RSA-01修复: secret 通过参数传入，调用方应使用 @Value 配置注入而非硬编码。
     * 本方法保持 static 以兼容现有调用方，但调用方（如 AuthController、UserServiceImpl）
     * 均通过 @Value("${security.hmac-secret}") 从 Spring 配置注入 secret，
     * 配置文件中使用环境变量占位符 ${HMAC_SECRET}，禁止硬编码。
     */
    public static String hmacSha256(String data, String secret) {
        try {
            javax.crypto.Mac mac = javax.crypto.Mac.getInstance("HmacSHA256");
            mac.init(new javax.crypto.spec.SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
            byte[] hash = mac.doFinal(data.getBytes(StandardCharsets.UTF_8));
            return Base64.getEncoder().encodeToString(hash);
        } catch (Exception e) {
            throw new BusinessException(ErrorCode.SYSTEM_ERROR, "HMAC计算失败");
        }
    }
}
