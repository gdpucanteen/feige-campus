package com.feige.v2.platform.ai;

import java.util.Objects;

import com.feige.v2.kernel.money.Money;

/**
 * AI 计费策略：按千 token 单价（分）+ 单回合上限 + 预估用量。
 *
 * <p>扣费是"先按预估扣、终止后按实际用量找差"，因此：
 * <ul>
 *   <li>预估偏高时退还差额（{@link #reconcile}）；</li>
 *   <li>预估偏低时补扣差额；</li>
 *   <li>回合失败时全额回补。</li>
 * </ul>
 * 三笔调整各自使用稳定幂等键，重复执行不会重复扣退。
 *
 * @param promptTokensPerThousandMinor  每千 prompt token 单价（分）
 * @param completionTokensPerThousandMinor 每千 completion token 单价（分）
 * @param estimatedPromptTokens         预估输入用量（含 RAG 上下文）
 * @param estimatedCompletionTokens     预估输出用量
 * @param maxTokensPerTurn              单回合 token 硬上限
 */
public record AiChargePolicy(
        long promptTokensPerThousandMinor,
        long completionTokensPerThousandMinor,
        String currency,
        int estimatedPromptTokens,
        int estimatedCompletionTokens,
        int maxTokensPerTurn) {

    public AiChargePolicy {
        Objects.requireNonNull(currency, "currency");
        if (promptTokensPerThousandMinor < 0 || completionTokensPerThousandMinor < 0) {
            throw new IllegalArgumentException("token 单价不得为负");
        }
        if (estimatedPromptTokens < 0 || estimatedCompletionTokens < 0) {
            throw new IllegalArgumentException("预估用量不得为负");
        }
        if (maxTokensPerTurn < 1) {
            throw new IllegalArgumentException("单回合 token 上限必须为正");
        }
    }

    /** 向上取整到分：宁可多估一分，也不能少收后无法解释。 */
    public Money priceOf(int promptTokens, int completionTokens) {
        long minor = ceilPerThousand(promptTokens, promptTokensPerThousandMinor)
                + ceilPerThousand(completionTokens, completionTokensPerThousandMinor);
        return Money.ofMinor(minor, currency);
    }

    public Money estimate() {
        return priceOf(estimatedPromptTokens, estimatedCompletionTokens);
    }

    /**
     * @param estimate 已扣金额
     * @return 差额；正数表示需要补扣，负数表示需要退回
     */
    public long deltaMinor(Money estimate, int actualPrompt, int actualCompletion) {
        return priceOf(actualPrompt, actualCompletion).minor() - estimate.minor();
    }

    private static long ceilPerThousand(int tokens, long pricePerThousand) {
        if (tokens == 0 || pricePerThousand == 0) {
            return 0L;
        }
        long product = Math.multiplyExact((long) tokens, pricePerThousand);
        return Math.floorDiv(Math.addExact(product, 999L), 1000L);
    }

    public static AiChargePolicy defaults() {
        return new AiChargePolicy(1L, 2L, Money.CNY, 1200, 400, 8000);
    }
}
