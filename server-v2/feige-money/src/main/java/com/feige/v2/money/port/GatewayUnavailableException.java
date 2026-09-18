package com.feige.v2.money.port;

import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.error.V2Exception;

/**
 * 渠道不可用/超时/限流。
 *
 * <p>刻意携带 {@code retryable=true} 的 {@link ErrorCode#PAYMENT_GATEWAY_UNAVAILABLE}：
 * 上层 worker 只能据此重放任务并计入重试预算，绝不能把它当作"支付失败"落库，
 * 否则会出现渠道实际成功而本地失败的假差异。
 */
public class GatewayUnavailableException extends V2Exception {

    private final boolean channelMayHaveAccepted;

    public GatewayUnavailableException(String detail, Throwable cause) {
        this(detail, cause, false);
    }

    /**
     * @param channelMayHaveAccepted 请求已发出但结果未知（读超时等）：
     *                               补偿流程必须先查询渠道，禁止直接重发扣款请求
     */
    public GatewayUnavailableException(String detail, Throwable cause, boolean channelMayHaveAccepted) {
        super(ErrorCode.PAYMENT_GATEWAY_UNAVAILABLE, detail, cause);
        this.channelMayHaveAccepted = channelMayHaveAccepted;
    }

    public boolean channelMayHaveAccepted() {
        return channelMayHaveAccepted;
    }
}
