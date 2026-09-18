package com.feige.v2.platform.media;

import java.util.Locale;
import java.util.Optional;

/**
 * 服务端魔数识别：只看字节，不信任何客户端声明。
 *
 * <p>这是伪装扩展名攻击（{@code avatar.jpg} 实为 {@code MZ} 开头的 PE 可执行文件）的唯一有效拦截点：
 * 声明的扩展名与 MIME 只用于**交叉验证**，类型判定结果一律来自本类。
 */
public final class MediaTypeSniffer {

    /** 判型所需的最小前缀字节数：RIFF 容器要到第 12 字节才能确认子类型。 */
    public static final int MIN_PREFIX_BYTES = 12;

    private static final char WILDCARD = '?';

    private MediaTypeSniffer() {
    }

    public static Optional<MediaType> sniff(byte[] prefix) {
        if (prefix == null || prefix.length < MIN_PREFIX_BYTES) {
            return Optional.empty();
        }
        String hex = toHex(prefix);
        for (MediaType type : MediaType.values()) {
            for (String magic : type.magicHex()) {
                if (matches(magic, hex)) {
                    return Optional.of(type);
                }
            }
        }
        return Optional.empty();
    }

    /** 已知危险文件头的可读名字，只用于审计文案；放行与否仍由白名单决定。 */
    public static String describeKnownDanger(byte[] prefix) {
        if (prefix == null || prefix.length < 2) {
            return "EMPTY";
        }
        String hex = toHex(prefix);
        if (hex.startsWith("4d5a")) {
            return "PE_EXECUTABLE(MZ)";
        }
        if (hex.startsWith("7f454c46")) {
            return "ELF";
        }
        if (hex.startsWith("504b0304")) {
            return "ZIP_CONTAINER";
        }
        if (hex.startsWith("d0cf11e0")) {
            return "OLE_COMPOUND";
        }
        if (hex.startsWith("3c3f786d6c")) {
            return "XML";
        }
        return "UNKNOWN";
    }

    private static boolean matches(String magicHex, String actualHex) {
        if (actualHex.length() < magicHex.length()) {
            return false;
        }
        for (int i = 0; i < magicHex.length(); i++) {
            char expected = magicHex.charAt(i);
            if (expected == WILDCARD) {
                continue;
            }
            if (Character.toLowerCase(actualHex.charAt(i)) != Character.toLowerCase(expected)) {
                return false;
            }
        }
        return true;
    }

    public static String toHex(byte[] bytes) {
        StringBuilder builder = new StringBuilder(bytes.length * 2);
        for (byte value : bytes) {
            builder.append(String.format(Locale.ROOT, "%02x", value));
        }
        return builder.toString();
    }
}
