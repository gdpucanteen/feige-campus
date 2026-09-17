package com.feige.common.validation;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Locale;
import java.util.MissingResourceException;
import java.util.ResourceBundle;

import static org.junit.jupiter.api.Assertions.*;

/**
 * DIM-I18N C 表修复守护测试: Bean Validation ValidationMessages bundle 四语言对齐
 *
 * 背景: 支付/打赏/提现等高曝光链路的 DTO 校验文案已改为 {key} 占位引用
 * ValidationMessages bundle（feige-common classpath 根）。若某个语言变体缺 key，
 * Hibernate Validator 会把 "{key}" 占位原样返回给用户（与 useCodeAsDefaultMessage 同类风险）。
 *
 * 校验:
 * 1. 12 个支付流校验 key 在全部 4 个语言 bundle（默认/en_US/zh_TW/ja_JP）中都存在；
 * 2. 所有 value 非空且不再是 {key} 自引用；
 * 3. 与 DTO 注解引用的 key 集合一致（此处以枚举清单为契约，feige-web 侧插值测试做端到端锚定）。
 */
@Tag("unit")
class ValidationMessagesI18nCoverageTest {

    private static final List<String> BASENAMES = List.of(
            "ValidationMessages",
            "ValidationMessages_en_US",
            "ValidationMessages_zh_TW",
            "ValidationMessages_ja_JP"
    );

    /** 高曝光（支付/打赏/提现链路）DTO 注解引用的全部 key */
    private static final List<String> PAYMENT_FLOW_KEYS = List.of(
            "payment.appid.not_blank",
            "payment.biz_type.not_blank",
            "payment.refund_amount.not_null",
            "payment.refund_amount.decimal_min",
            "payment.refund_order_num.not_blank",
            "admire.app_id.not_blank",
            "admire.target_id.not_blank",
            "admire.author_id.not_blank",
            "admire.amount.not_null",
            "admire.amount.decimal_min",
            "wallet.withdraw_amount.not_null",
            "wallet.withdraw_amount.decimal_min"
    );

    @Test
    @DisplayName("支付流校验 key 在全部4个语言bundle中都存在且非空")
    void allPaymentFlowKeysExistInAllBundles() {
        for (String key : PAYMENT_FLOW_KEYS) {
            for (String basename : BASENAMES) {
                String value = ResourceBundle.getBundle(basename, Locale.ROOT).getString(key);
                assertNotNull(value, () -> basename + " 缺失 key=" + key);
                assertFalse(value.isBlank(), () -> basename + " 的 key=" + key + " 是空值");
                assertFalse(value.startsWith("{"), () -> basename + " 的 key=" + key + " 仍是占位引用: " + value);
            }
        }
    }

    @Test
    @DisplayName("四个语言bundle的key集合完全一致（无缺失/无多余）")
    void bundleKeySetsAreAligned() {
        ResourceBundle base = ResourceBundle.getBundle("ValidationMessages", Locale.ROOT);
        List<String> baseKeys = base.keySet().stream().sorted().toList();
        assertFalse(baseKeys.isEmpty());
        assertEquals(PAYMENT_FLOW_KEYS.stream().sorted().toList(), baseKeys,
                "默认 bundle 的 key 集合必须与支付流契约清单精确一致（防止死 key / 漏 key）");
        for (String basename : BASENAMES.subList(1, BASENAMES.size())) {
            ResourceBundle bundle = ResourceBundle.getBundle(basename, Locale.ROOT);
            List<String> keys = bundle.keySet().stream().sorted().toList();
            assertEquals(baseKeys, keys, () -> basename + " 与默认 bundle key 集合不一致");
        }
    }

    @Test
    @DisplayName("默认 bundle 为简体中文，en_US/ja_JP 变体可独立解析")
    void localeVariantsResolve() {
        assertEquals("appId不能为空",
                ResourceBundle.getBundle("ValidationMessages", Locale.SIMPLIFIED_CHINESE)
                        .getString("payment.appid.not_blank"));
        assertEquals("appId is required",
                ResourceBundle.getBundle("ValidationMessages_en_US", Locale.ENGLISH)
                        .getString("payment.appid.not_blank"));
        assertDoesNotThrow(() -> ResourceBundle.getBundle("ValidationMessages_ja_JP", Locale.JAPAN)
                .getString("wallet.withdraw_amount.not_null"));
        assertThrows(MissingResourceException.class,
                () -> ResourceBundle.getBundle("ValidationMessages", Locale.ROOT).getString("no.such.key"));
    }
}
