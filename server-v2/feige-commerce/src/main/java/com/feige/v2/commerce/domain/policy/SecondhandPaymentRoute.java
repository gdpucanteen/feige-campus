package com.feige.v2.commerce.domain.policy;

import com.feige.v2.kernel.error.ErrorCode;

/** 收款路由由服务端解析，随买家确认的报价冻结。 */
public record SecondhandPaymentRoute(String channel, String merchantId) {

    public SecondhandPaymentRoute {
        if (!"WECHAT".equals(channel) && !"WECHAT_FALLBACK".equals(channel) && !"TIANQUE".equals(channel)) {
            throw ErrorCode.VALIDATION_FAILED.of("不支持该二手收单渠道");
        }
        if (merchantId == null || merchantId.isBlank() || merchantId.length() > 64) {
            throw ErrorCode.VALIDATION_FAILED.of("二手收单商户号无效");
        }
    }
}
