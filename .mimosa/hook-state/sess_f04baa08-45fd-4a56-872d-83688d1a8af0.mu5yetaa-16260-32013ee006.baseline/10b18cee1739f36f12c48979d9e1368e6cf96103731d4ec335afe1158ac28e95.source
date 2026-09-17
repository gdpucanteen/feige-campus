package main.java.com.feige.service.domain.content.util;

import java.util.Arrays;
import java.util.List;
import java.util.regex.Pattern;

/**
 * Q2: 反垃圾内容检测工具
 * 检测维度: 重复内容、广告链接、敏感词、频率限制
 */
public final class SpamDetectionUtil {

    private SpamDetectionUtil() {}

    // 广告链接正则
    private static final Pattern URL_PATTERN = Pattern.compile(
        "https?://[\\w-]+(\\.[\\w-]+)+[\\w.,@?^=%&:/~+#-]*"
    );

    // QQ/微信引流关键词
    private static final List<String> CONTACT_KEYWORDS = Arrays.asList(
        "加微信", "加v", "加V", "加Q", "加群", "微信号", "qq群", "QQ群",
        "扫码", "二维码", "私聊", "代购", "代刷", "兼职加"
    );

    // 敏感词（基础版，生产环境应接入第三方敏感词服务）
    private static final List<String> SENSITIVE_WORDS = Arrays.asList(
        "赌博", "色情", "枪支", "毒品", "代孕", "刷单", "套现",
        "办证", "发票", "黑客", "翻墙", "vpn", "VPN"
    );

    public static class SpamResult {
        private final boolean spam;
        private final String reason;
        private final int riskLevel; // 0=安全, 1=低风险, 2=中风险, 3=高风险

        public SpamResult(boolean spam, String reason, int riskLevel) {
            this.spam = spam;
            this.reason = reason;
            this.riskLevel = riskLevel;
        }

        public boolean isSpam() { return spam; }
        public String getReason() { return reason; }
        public int getRiskLevel() { return riskLevel; }
    }

    /**
     * 检测文本是否为垃圾内容
     */
    public static SpamResult detect(String text) {
        if (text == null || text.trim().isEmpty()) {
            return new SpamResult(false, "", 0);
        }

        // 1. 检测联系方式引流
        for (String keyword : CONTACT_KEYWORDS) {
            if (text.contains(keyword)) {
                return new SpamResult(true, "检测到联系方式引流: " + keyword, 3);
            }
        }

        // 2. 检测敏感词
        for (String word : SENSITIVE_WORDS) {
            if (text.contains(word)) {
                return new SpamResult(true, "检测到敏感词: " + word, 2);
            }
        }

        // 3. 检测广告链接（超过2个链接判定为广告）
        var matcher = URL_PATTERN.matcher(text);
        int urlCount = 0;
        while (matcher.find()) {
            urlCount++;
        }
        if (urlCount >= 2) {
            return new SpamResult(true, "检测到多个外部链接，疑似广告", 2);
        }

        // 4. 检测重复字符（如 "啊啊啊啊啊啊啊啊"）
        if (text.length() > 10) {
            int maxRepeat = 1;
            int currentRepeat = 1;
            for (int i = 1; i < text.length(); i++) {
                if (text.charAt(i) == text.charAt(i - 1)) {
                    currentRepeat++;
                    maxRepeat = Math.max(maxRepeat, currentRepeat);
                } else {
                    currentRepeat = 1;
                }
            }
            if (maxRepeat > 8) {
                return new SpamResult(true, "检测到大量重复字符", 1);
            }
        }

        // 5. 检测纯数字/乱码（连续无意义字符）
        if (text.length() > 20) {
            int chineseCount = 0;
            int letterCount = 0;
            int digitCount = 0;
            int otherCount = 0;
            for (char c : text.toCharArray()) {
                if (Character.UnicodeScript.of(c) == Character.UnicodeScript.HAN) chineseCount++;
                else if (Character.isLetter(c)) letterCount++;
                else if (Character.isDigit(c)) digitCount++;
                else otherCount++;
            }
            // 如果其他字符占比超过50%，判定为乱码
            if (otherCount > text.length() * 0.5) {
                return new SpamResult(true, "检测到乱码内容", 1);
            }
        }

        return new SpamResult(false, "", 0);
    }
}
