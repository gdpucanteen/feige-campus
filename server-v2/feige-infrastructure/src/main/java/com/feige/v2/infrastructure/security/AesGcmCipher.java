package com.feige.v2.infrastructure.security;

import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.Arrays;
import java.util.Base64;

import javax.crypto.Cipher;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;

/**
 * AES-256-GCM 字段级加解密（Outbox 负载、正文、手机号、学号等密文列的唯一实现入口）。
 *
 * <p>容器格式：{@code [1B version][12B iv][ciphertext||16B tag]}。GCM 自带认证，
 * 任何篡改/换密钥/截断都会以解密失败暴露，而不是产出脏数据。
 * AAD 用于把"这条密文属于哪一行/哪个字段"绑进认证范围，防止密文在行间搬运。
 */
public final class AesGcmCipher {

    private static final byte VERSION = 0x01;
    private static final int IV_LENGTH = 12;
    private static final int TAG_BITS = 128;

    private final SecretKeySpec key;
    private final SecureRandom random = new SecureRandom();

    public AesGcmCipher(byte[] keyBytes) {
        if (keyBytes == null || keyBytes.length != 32) {
            throw new IllegalArgumentException("AES-256 密钥必须是 32 字节，实际 "
                    + (keyBytes == null ? "null" : keyBytes.length));
        }
        this.key = new SecretKeySpec(keyBytes, "AES");
    }

    public static AesGcmCipher fromBase64(String base64Key) {
        byte[] decoded = Base64.getDecoder().decode(base64Key.getBytes(StandardCharsets.UTF_8));
        try {
            return new AesGcmCipher(decoded);
        } finally {
            Arrays.fill(decoded, (byte) 0);
        }
    }

    public byte[] encrypt(byte[] plaintext, String associatedData) {
        if (plaintext == null) {
            throw new IllegalArgumentException("plaintext 不能为 null，需要存 NULL 请传 SQL NULL");
        }
        try {
            byte[] iv = new byte[IV_LENGTH];
            random.nextBytes(iv);
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.ENCRYPT_MODE, key, new GCMParameterSpec(TAG_BITS, iv));
            if (associatedData != null) {
                cipher.updateAAD(associatedData.getBytes(StandardCharsets.UTF_8));
            }
            byte[] body = cipher.doFinal(plaintext);
            return ByteBuffer.allocate(1 + IV_LENGTH + body.length)
                    .put(VERSION)
                    .put(iv)
                    .put(body)
                    .array();
        } catch (GeneralSecurityException ex) {
            throw new IllegalStateException("加密失败", ex);
        }
    }

    public byte[] encrypt(String plaintext, String associatedData) {
        return encrypt(plaintext.getBytes(StandardCharsets.UTF_8), associatedData);
    }

    public byte[] decrypt(byte[] container, String associatedData) {
        if (container == null || container.length <= 1 + IV_LENGTH) {
            throw new IllegalArgumentException("密文容器长度非法");
        }
        if (container[0] != VERSION) {
            throw new IllegalArgumentException("不支持的密文版本: " + container[0]);
        }
        byte[] iv = Arrays.copyOfRange(container, 1, 1 + IV_LENGTH);
        byte[] body = Arrays.copyOfRange(container, 1 + IV_LENGTH, container.length);
        try {
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.DECRYPT_MODE, key, new GCMParameterSpec(TAG_BITS, iv));
            if (associatedData != null) {
                cipher.updateAAD(associatedData.getBytes(StandardCharsets.UTF_8));
            }
            return cipher.doFinal(body);
        } catch (GeneralSecurityException ex) {
            throw new IllegalStateException("密文校验失败（被篡改、密钥不匹配或 AAD 不一致）", ex);
        }
    }

    public String decryptToText(byte[] container, String associatedData) {
        return new String(decrypt(container, associatedData), StandardCharsets.UTF_8);
    }

    /** 摘要工具：给"只需比对、不需还原"的完整性校验用（如导入逐行 checksum）。 */
    public static String sha256Hex(byte[] value) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            return java.util.HexFormat.of().formatHex(digest.digest(value));
        } catch (GeneralSecurityException ex) {
            throw new IllegalStateException(ex);
        }
    }
}
