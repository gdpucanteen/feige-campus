package com.feige.v2.commerce.domain.trade;

import java.time.Duration;

import com.feige.v2.commerce.domain.support.Invariant;
import com.feige.v2.commerce.domain.trade.SecondhandChannelComplaint.Channel;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;

/** School, channel or merchant response policy. A null enabled flag inherits the next scope. */
public record SecondhandComplaintPolicy(long tenantId, Channel channel, String merchantRef,
                                        Boolean enabled, Integer responseMinutes, PublicId escalationAssignee,
                                        PublicId updatedBy,
                                        long version) {
    public record Scope(Channel channel, String merchantRef) {
        public Scope {
            if (channel == null) {
                Invariant.check(merchantRef == null, ErrorCode.VALIDATION_FAILED, "学校级规则不能带商户编号");
            } else if (merchantRef != null) {
                merchantRef = SecondhandChannelComplaint.reference(merchantRef, "商户编号");
            }
        }
    }

    public SecondhandComplaintPolicy {
        Invariant.check(tenantId > 0, ErrorCode.VALIDATION_FAILED, "学校编号无效");
        merchantRef = new Scope(channel, merchantRef).merchantRef();
        Invariant.check(enabled != null, ErrorCode.VALIDATION_FAILED, "必须明确策略开关");
        Invariant.check(enabled || (responseMinutes == null && escalationAssignee == null),
                ErrorCode.VALIDATION_FAILED, "禁用规则不能带响应时限或升级人");
        Invariant.check(!Boolean.TRUE.equals(enabled)
                        || (responseMinutes != null && responseMinutes >= 1 && responseMinutes <= 43_200),
                ErrorCode.VALIDATION_FAILED, "响应时限须为 1～43200 分钟");
        Invariant.check(version >= 0, ErrorCode.VALIDATION_FAILED, "策略版本无效");
    }

    public record Effective(boolean enabled, Duration responseAfter, PublicId escalationAssignee,
                            Channel sourceChannel, String sourceMerchantRef) { }
}
