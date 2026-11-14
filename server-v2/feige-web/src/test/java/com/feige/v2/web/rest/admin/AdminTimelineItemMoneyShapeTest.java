package com.feige.v2.web.rest.admin;

import static org.assertj.core.api.Assertions.assertThat;

import java.lang.reflect.RecordComponent;
import java.util.Arrays;
import java.util.List;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * 时间线金额口径回归（审计 W1-13-money）。
 *
 * <p>契约 {@code AdminTimelineItem} 曾把 {@code fee}/{@code price} 声明成 {@code number/decimal}，
 * 与全仓「金额 = long minor + 币种」的约定相反：前端拿到的是"元"的浮点，把分当元的风险被推给页面。
 * 现改为 {@code feeMinor + feeCurrency} / {@code priceMinor + priceCurrency}。
 *
 * <p>本用例用反射钉 DTO 形状（不依赖 JSON 库）：一旦谁把字段改回 {@code BigDecimal fee}，
 * 组件名/类型断言当场红。字段名是 Jackson 的默认序列化名，因此也等于钉住了下发键名。
 */
class AdminTimelineItemMoneyShapeTest {

    private static List<RecordComponent> components() {
        return Arrays.asList(V2AdminModerationController.TimelineItem.class.getRecordComponents());
    }

    private static RecordComponent component(String name) {
        return components().stream().filter(c -> c.getName().equals(name)).findFirst()
                .orElseThrow(() -> new AssertionError("TimelineItem 缺少组件: " + name));
    }

    @Test
    @DisplayName("金额组件是 feeMinor(L)/feeCurrency(S) 与 priceMinor(L)/priceCurrency(S)，且不存在 decimal 的 fee/price")
    void moneyComponentsAreMinorUnitsWithCurrency() {
        assertThat(component("feeMinor").getType()).isEqualTo(Long.class);
        assertThat(component("feeCurrency").getType()).isEqualTo(String.class);
        assertThat(component("priceMinor").getType()).isEqualTo(Long.class);
        assertThat(component("priceCurrency").getType()).isEqualTo(String.class);

        List<String> names = components().stream().map(RecordComponent::getName).toList();
        assertThat(names).doesNotContain("fee", "price");
        // 不能再有"元"的浮点字段混进来
        assertThat(components()).allSatisfy(c ->
                assertThat(c.getType()).isNotEqualTo(java.math.BigDecimal.class));
    }

    @Test
    @DisplayName("组件顺序与构造点一致：14 项，金额紧跟在 role 之后、title 夹在两组金额之间")
    void componentOrderMatchesConstructionSites() {
        List<String> names = components().stream().map(RecordComponent::getName).toList();
        assertThat(names).containsExactly(
                "id", "excerpt", "state", "createdAt", "likeCount", "commentCount",
                "role", "feeMinor", "feeCurrency", "title", "priceMinor", "priceCurrency",
                "status", "refId");
    }
}
