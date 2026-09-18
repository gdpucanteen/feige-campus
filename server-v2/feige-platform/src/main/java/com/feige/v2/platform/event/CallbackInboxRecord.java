package com.feige.v2.platform.event;

import java.time.Instant;
import java.util.Objects;

import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.error.V2Exception;

/**
 * 支付渠道回调 Inbox：先落原始事实，再判定。
 *
 * <p>渠道在重试窗口内会反复投递同一 {@code notificationId}；本表保证重复投递只处理一次，
 * 并且原始密文永久可查（争议核验的唯一依据）。验签失败不删除记录，只标记状态，
 * 否则攻击面与故障都无从追溯。
 */
public final class CallbackInboxRecord {

    public enum DecryptState {
        OK, BAD_SIGNATURE, BAD_DECRYPT, UNKNOWN_MERCHANT, MISSING_ORDER
    }

    public enum ProcessState {
        RECEIVED, APPLIED, DUPLICATE, REJECTED, MANUAL
    }

    private final String id;
    private final String channel;
    private final String notificationId;
    private final byte[] rawPayload;
    private final Instant receivedAt;
    private DecryptState decryptState;
    private ProcessState processState;
    private String outTradeNo;
    private Long amountMinor;
    private String currency;
    private String merchantId;
    private String paymentOrderId;
    private String replayOf;
    private Instant processedAt;
    private long version;

    public CallbackInboxRecord(String id, String channel, String notificationId, byte[] rawPayload, Instant receivedAt) {
        this.id = Objects.requireNonNull(id, "id");
        this.channel = Objects.requireNonNull(channel, "channel");
        this.notificationId = Objects.requireNonNull(notificationId, "notificationId");
        this.rawPayload = Objects.requireNonNull(rawPayload, "rawPayload").clone();
        this.receivedAt = Objects.requireNonNull(receivedAt, "receivedAt");
        this.decryptState = null;
        this.processState = ProcessState.RECEIVED;
        this.version = 1L;
    }

    public String id() {
        return id;
    }

    public String channel() {
        return channel;
    }

    public String notificationId() {
        return notificationId;
    }

    public byte[] rawPayload() {
        return rawPayload.clone();
    }

    public Instant receivedAt() {
        return receivedAt;
    }

    public DecryptState decryptState() {
        return decryptState;
    }

    public ProcessState processState() {
        return processState;
    }

    public String outTradeNo() {
        return outTradeNo;
    }

    public Long amountMinor() {
        return amountMinor;
    }

    public String currency() {
        return currency;
    }

    public String merchantId() {
        return merchantId;
    }

    public String paymentOrderId() {
        return paymentOrderId;
    }

    public String replayOf() {
        return replayOf;
    }

    public Instant processedAt() {
        return processedAt;
    }

    public long version() {
        return version;
    }

    public boolean verified() {
        return decryptState == DecryptState.OK;
    }

    public CallbackInboxRecord recordIdentity(String outTradeNo, Long amountMinor, String currency, String merchantId) {
        this.outTradeNo = outTradeNo;
        this.amountMinor = amountMinor;
        this.currency = currency;
        this.merchantId = merchantId;
        this.version++;
        return this;
    }

    public CallbackInboxRecord markDecrypt(DecryptState state) {
        this.decryptState = Objects.requireNonNull(state, "state");
        if (state != DecryptState.OK) {
            this.processState = ProcessState.REJECTED;
        }
        this.version++;
        return this;
    }

    public CallbackInboxRecord bindOrder(String paymentOrderId) {
        if (decryptState != DecryptState.OK) {
            throw new V2Exception(ErrorCode.PAYMENT_CALLBACK_SIGNATURE_INVALID, "未通过验签的回调不得绑定订单");
        }
        this.paymentOrderId = Objects.requireNonNull(paymentOrderId, "paymentOrderId");
        this.version++;
        return this;
    }

    public CallbackInboxRecord markApplied(Instant now) {
        requirePending();
        this.processState = ProcessState.APPLIED;
        this.processedAt = now;
        this.version++;
        return this;
    }

    public CallbackInboxRecord markDuplicate(String firstRecordId) {
        this.processState = ProcessState.DUPLICATE;
        this.replayOf = Objects.requireNonNull(firstRecordId, "firstRecordId");
        this.version++;
        return this;
    }

    /** 无法自动收敛的回调转人工：必须留人工处置时间戳，不得静默丢弃。 */
    public CallbackInboxRecord markManual(Instant now) {
        this.processState = ProcessState.MANUAL;
        this.processedAt = Objects.requireNonNull(now, "now");
        this.version++;
        return this;
    }

    private void requirePending() {
        if (processState != ProcessState.RECEIVED) {
            throw new V2Exception(ErrorCode.CONFLICT, "回调已处理，当前状态 " + processState);
        }
    }
}
