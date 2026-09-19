package com.feige.v2.infrastructure.ai;

import com.feige.v2.platform.ai.AiGatewayPort;

/**
 * 未接入 AI 供应商时的网关：{@code available()=false}，任何回合都以
 * {@link ProviderUnavailableException}（retryable）拒绝。
 *
 * <p>刻意不返回"空流"或"直接 done"：{@code AiApplicationService} 的扣费/回补语义是
 * "没拿到终止帧即失败并回补已扣额度"，一个假装成功的空回合会把额度扣掉却不产生任何内容，
 * 且对账时看不出差异。渠道配齐后由真适配器替换本 Bean。
 */
public final class UnconfiguredAiGatewayAdapter implements AiGatewayPort {

    @Override
    public String provider() {
        return "unconfigured";
    }

    @Override
    public boolean available() {
        return false;
    }

    @Override
    public Turn open(TurnRequest request) throws ProviderUnavailableException {
        throw new ProviderUnavailableException("未接入 AI 供应商，回合不可用（配置 feige.v2.ai.* 后生效）", true);
    }
}
