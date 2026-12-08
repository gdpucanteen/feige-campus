package com.feige.v2.commerce.domain.trade;

import java.time.Instant;

import com.feige.v2.commerce.domain.support.Invariant;
import com.feige.v2.contracts.tenant.ActiveTenant;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;

/** A manually recorded channel complaint and its independent local handling state. */
public record SecondhandChannelComplaint(PublicId id, long tenantId, ExternalKey external,
        LocalStatus localStatus, LinkedOrder linkedOrder, Observation observation, Handling handling, long version,
        PublicId createdBy, Instant createdAt, PublicId updatedBy, Instant updatedAt) {

    public enum Channel { WECHAT, TIANQUE }
    public enum LocalStatus { OPEN, IN_PROGRESS, CLOSED }
    public enum ChannelStatus { RECEIVED, ACTION_REQUIRED, PROCESSING, CLOSED }

    public record ExternalKey(Channel channel, String merchantRef, String complaintRef) {
        public ExternalKey {
            Invariant.requireNonNull(channel, ErrorCode.VALIDATION_FAILED, "请选择投诉渠道");
            merchantRef = reference(merchantRef, "商户编号");
            complaintRef = reference(complaintRef, "渠道投诉号");
        }
    }

    public record LinkedOrder(PublicId id, String orderNo) { }

    public record Handling(PublicId assigneeId, Instant responseDueAt, Instant escalatedAt, PublicId escalatedBy) { }

    public boolean overdueAt(Instant now) {
        return localStatus != LocalStatus.CLOSED && handling != null && handling.responseDueAt() != null
                && !handling.responseDueAt().isAfter(now);
    }

    public record Observation(ChannelStatus status, String sourceRef, Instant verifiedAt, PublicId verifiedBy) {
        public Observation {
            Invariant.requireNonNull(status, ErrorCode.VALIDATION_FAILED, "请选择已核实的渠道状态");
            sourceRef = reference(sourceRef, "核实来源编号");
            Invariant.requireNonNull(verifiedAt, ErrorCode.VALIDATION_FAILED, "渠道核实时刻不可缺失");
            Invariant.requireNonNull(verifiedBy, ErrorCode.VALIDATION_FAILED, "渠道核实人不可缺失");
        }
    }

    public static SecondhandChannelComplaint open(PublicId id, ActiveTenant operator, ExternalKey key, Instant now) {
        return open(id, operator, key, now, null);
    }

    public static SecondhandChannelComplaint open(PublicId id, ActiveTenant operator, ExternalKey key,
                                                  Instant now, Instant responseDueAt) {
        Handling handling = responseDueAt == null ? null : new Handling(null, responseDueAt, null, null);
        return new SecondhandChannelComplaint(id, operator.tenantId(), key, LocalStatus.OPEN, null, null, handling,
                1, operator.actorId(), now, operator.actorId(), now);
    }

    public SecondhandChannelComplaint update(ActiveTenant operator, LocalStatus state, LinkedOrder order,
                                             Observation observation, Handling handling, Instant now) {
        operator.requireSameTenant(tenantId);
        return new SecondhandChannelComplaint(id, tenantId, external, state, order, observation, handling, version + 1,
                createdBy, createdAt, operator.actorId(), now);
    }

    public static String reference(String value, String label) {
        String ref = value == null ? "" : value.strip();
        Invariant.check(ref.matches("[A-Za-z0-9][A-Za-z0-9._:/@-]{0,95}"), ErrorCode.VALIDATION_FAILED,
                label + "须为 1～96 位编号字符");
        return ref;
    }
}
