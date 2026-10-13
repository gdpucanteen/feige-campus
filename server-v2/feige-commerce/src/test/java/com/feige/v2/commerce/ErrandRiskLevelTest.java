package com.feige.v2.commerce;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import com.feige.v2.commerce.domain.errand.ErrandRiskLevel;

/**
 * 自动完结的风险门槛判据（P3-28 单一真源）。
 *
 * <p>这条规则此前在**全仓三处**各写了一份，且三份形状互不相同：
 * <ol>
 *   <li>完结门槛 {@code ErrandApplicationService#attemptAutoCompletion}：`!blocks || riskExempt && risk != CRITICAL`
 *       ——靠 {@code &&} 优先级才得到正确语义，最自然的读法会得到相反结论；</li>
 *   <li>阻断原因 {@code #evaluateBlockReason}：`blocks()` ——<b>不带豁免</b>，与门槛不同源；</li>
 *   <li>状态机 {@code ErrandFulfillmentTransitionPolicy}：`blocks() && !(riskExempt && risk != CRITICAL)`
 *       ——又一种等价但更绕的写法。</li>
 * </ol>
 * 三份现在都调用 {@link ErrandRiskLevel#blocksAutoCompletion(boolean)}。本用例把语义钉死在真值表上，
 * 防止任何一处再漂移——尤其是"CRITICAL 带豁免"这一格：把收益结给一张 critical 风险单在治理上不可接受。
 */
class ErrandRiskLevelTest {

    @ParameterizedTest(name = "{0} + riskExempt={1} → 阻断={2}")
    @CsvSource({
            "LOW,      false, false",
            "LOW,      true,  false",
            "MEDIUM,   false, true",
            "MEDIUM,   true,  false",
            "HIGH,     false, true",
            "HIGH,     true,  false",
            "CRITICAL, false, true",
            "CRITICAL, true,  true"
    })
    @DisplayName("真值表：只有 LOW 恒定放行；豁免只能救 MEDIUM/HIGH；CRITICAL 恒定阻断")
    void blocksAutoCompletionTruthTable(ErrandRiskLevel level, boolean riskExempt, boolean blocks) {
        assertThat(level.blocksAutoCompletion(riskExempt)).isEqualTo(blocks);
        // 无参版本只回答"该等级本身是否达到门槛"，与豁免无关（状态机以外的地方仍可能用到）
        assertThat(level.blocksAutoCompletion()).isEqualTo(level != ErrandRiskLevel.LOW);
    }

    @Test
    @DisplayName("豁免不是万能钥匙：CRITICAL 带豁免仍阻断，MEDIUM/HIGH 带豁免才放行")
    void criticalIsNeverExemptible() {
        assertThat(ErrandRiskLevel.CRITICAL.blocksAutoCompletion(true))
                .as("critical 风险单即使快照声称豁免也不得自动完结")
                .isTrue();
        assertThat(ErrandRiskLevel.HIGH.blocksAutoCompletion(true)).isFalse();
        assertThat(ErrandRiskLevel.MEDIUM.blocksAutoCompletion(true)).isFalse();
    }
}
