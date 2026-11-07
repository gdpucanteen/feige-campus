package com.feige.v2.commerce.domain.errand;

import java.time.Duration;
import java.util.Objects;

import com.feige.v2.commerce.domain.support.Invariant;
import com.feige.v2.kernel.error.ErrorCode;

/**
 * 履约策略快照：订单创建时冻结，之后配置变化只影响新订单。
 * 历史订单的读取永远使用快照，后台不允许追溯修改。
 *
 * @param policyVersion            发布版本（配置中心 publishedVersion）
 * @param pickupEvidence           取货照片策略
 * @param deliveryEvidence         送达照片策略
 * @param phoneVisibleMinutes      完成后手机号继续展示分钟数（0–1440）
 * @param autoCompleteHours        待确认自动完结时长（1–720 小时）
 * @param receiptCodeMaxAttempts   收货码错误上限（3–10）
 * @param evidenceRetentionDays    证据保留天数（≥ 售后/仲裁/对账最长窗口）
 * @param postSaleWindowDays       自动完结后售后期天数（0–30）
 * @param riskExempt               是否豁免风险阻断（由风控显式给出，不是运营开关）
 * @param acceptWindowMinutes      付款后等待接单的时长（V147）
 * @param pickupWindowMinutes      接单后取货义务时长（V147）；超时判骑手违约
 * @param deliveryWindowMinutes    取货后送达义务时长（V147）；超时开救援任务
 * @param platformCommissionBps    平台从跑腿费抽成（万分点，V147）
 * @param riderDefaultBps          骑手违约扣款（万分点，V147）；0 = 不扣
 */
public record ErrandFulfillmentPolicy(
        int policyVersion,
        ErrandEvidencePolicy pickupEvidence,
        ErrandEvidencePolicy deliveryEvidence,
        int phoneVisibleMinutes,
        int autoCompleteHours,
        int receiptCodeMaxAttempts,
        int evidenceRetentionDays,
        int postSaleWindowDays,
        boolean riskExempt,
        int acceptWindowMinutes,
        int pickupWindowMinutes,
        int deliveryWindowMinutes,
        int platformCommissionBps,
        int riderDefaultBps) {

    public static final int PHONE_WINDOW_MAX_MINUTES = 24 * 60;
    public static final int AUTO_COMPLETE_MIN_HOURS = 1;
    public static final int AUTO_COMPLETE_MAX_HOURS = 30 * 24;
    public static final int RECEIPT_ATTEMPTS_MIN = 3;
    public static final int RECEIPT_ATTEMPTS_MAX = 10;
    public static final int POST_SALE_MAX_DAYS = 30;

    public ErrandFulfillmentPolicy {
        Invariant.check(policyVersion >= 1, ErrorCode.VALIDATION_FAILED, "策略版本非法: " + policyVersion);
        pickupEvidence = Objects.requireNonNull(pickupEvidence, "pickupEvidence");
        deliveryEvidence = Objects.requireNonNull(deliveryEvidence, "deliveryEvidence");
        Invariant.check(phoneVisibleMinutes >= 0 && phoneVisibleMinutes <= PHONE_WINDOW_MAX_MINUTES,
                ErrorCode.VALIDATION_FAILED, "手机号完成后展示窗口必须落在 0–1440 分钟: " + phoneVisibleMinutes);
        Invariant.check(autoCompleteHours >= AUTO_COMPLETE_MIN_HOURS
                        && autoCompleteHours <= AUTO_COMPLETE_MAX_HOURS,
                ErrorCode.VALIDATION_FAILED, "自动完结时长必须落在 1–720 小时: " + autoCompleteHours);
        Invariant.check(receiptCodeMaxAttempts >= RECEIPT_ATTEMPTS_MIN
                        && receiptCodeMaxAttempts <= RECEIPT_ATTEMPTS_MAX,
                ErrorCode.VALIDATION_FAILED, "收货码错误上限必须落在 3–10: " + receiptCodeMaxAttempts);
        Invariant.check(evidenceRetentionDays >= postSaleWindowDays,
                ErrorCode.VALIDATION_FAILED, "证据保留不得短于售后窗口");
        Invariant.check(postSaleWindowDays >= 0 && postSaleWindowDays <= POST_SALE_MAX_DAYS,
                ErrorCode.VALIDATION_FAILED, "售后窗口必须落在 0–30 天: " + postSaleWindowDays);
        // 快照读回也走这里，所以只判"窗口为正、比例不越界"这条算术底线，不复述配置端的取值域：
        // 配置域日后收窄时，已成单的历史快照不能因此读不出来。
        Invariant.check(acceptWindowMinutes > 0 && pickupWindowMinutes > 0 && deliveryWindowMinutes > 0,
                ErrorCode.VALIDATION_FAILED, "接单/取货/送达窗口必须为正");
        Invariant.check(platformCommissionBps >= 0 && platformCommissionBps <= 10_000,
                ErrorCode.VALIDATION_FAILED, "平台抽成必须落在 0~10000 万分点: " + platformCommissionBps);
        Invariant.check(riderDefaultBps >= 0 && riderDefaultBps <= 10_000,
                ErrorCode.VALIDATION_FAILED, "骑手违约扣款必须落在 0~10000 万分点: " + riderDefaultBps);
    }

    /** 不声明运营参数的快照：五格取 {@link ErrandOperationSettings#DEFAULTS}（V147 之前的硬编码口径）。 */
    public ErrandFulfillmentPolicy(int policyVersion, ErrandEvidencePolicy pickupEvidence,
                                   ErrandEvidencePolicy deliveryEvidence, int phoneVisibleMinutes,
                                   int autoCompleteHours, int receiptCodeMaxAttempts, int evidenceRetentionDays,
                                   int postSaleWindowDays, boolean riskExempt) {
        this(policyVersion, pickupEvidence, deliveryEvidence, phoneVisibleMinutes, autoCompleteHours,
                receiptCodeMaxAttempts, evidenceRetentionDays, postSaleWindowDays, riskExempt,
                ErrandOperationSettings.DEFAULTS.acceptWindowMinutes(),
                ErrandOperationSettings.DEFAULTS.pickupWindowMinutes(),
                ErrandOperationSettings.DEFAULTS.deliveryWindowMinutes(),
                ErrandOperationSettings.DEFAULTS.platformCommissionBps(),
                ErrandOperationSettings.DEFAULTS.effectiveRiderDefaultBps());
    }

    public Duration acceptWindow() {
        return Duration.ofMinutes(acceptWindowMinutes);
    }

    public Duration pickupWindow() {
        return Duration.ofMinutes(pickupWindowMinutes);
    }

    public Duration deliveryWindow() {
        return Duration.ofMinutes(deliveryWindowMinutes);
    }

    public ErrandEvidencePolicy evidenceFor(ErrandEvidenceStage stage) {
        return stage == ErrandEvidenceStage.PICKUP ? pickupEvidence : deliveryEvidence;
    }
}
