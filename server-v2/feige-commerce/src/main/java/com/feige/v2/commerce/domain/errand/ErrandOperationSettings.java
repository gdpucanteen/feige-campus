package com.feige.v2.commerce.domain.errand;

import com.feige.v2.commerce.domain.support.Invariant;
import com.feige.v2.kernel.error.ErrorCode;

/**
 * 跑腿运营参数（V147）：配置中心里"按校可调、缺省值等于上线前硬编码值"的那一批。
 *
 * <p>两类生效口径，配置页必须如实告知运营：
 * <ul>
 *   <li><b>下单冻结</b>（接单/取货/送达窗口、平台抽成、骑手违约扣款）：决定在途订单的期限与资金，
 *       进 {@link ErrandFulfillmentPolicy} 快照，改配置只影响新订单——若热读，把取货窗口从
 *       2 小时改成 30 分钟会让全部在途单在下一轮扫描被判违约扣款；</li>
 *   <li><b>动作时读取</b>（配额、距离、收货码锁定与重生成冷却、定位阈值、催单次数、价值声明上限）：
 *       是当下这次动作的闸门，不构成对已成单双方的承诺，发布后立即生效。</li>
 * </ul>
 *
 * @param acceptWindowMinutes              付款后等待接单的时长（下单冻结）
 * @param pickupWindowMinutes              接单后取货义务时长；超时判骑手违约（下单冻结）
 * @param deliveryWindowMinutes            取货后送达义务时长；超时开救援任务（下单冻结）
 * @param platformCommissionBps            平台从跑腿费抽成（万分点，向下取整到分；下单冻结）
 * @param riderDefaultBps                  骑手违约扣款（万分点，向上取整到分；下单冻结）
 * @param riderDefaultEnabled              是否扣违约金；关闭时快照的扣款比例记 0（下单冻结）
 * @param riderDailyQuota                  骑手当日接单配额（动作时）
 * @param riderMaxDistanceMeters           骑手可接配送距离上限（动作时）
 * @param receiptCodeLockMinutes           收货码错误达上限后的锁定时长（动作时）
 * @param receiptRegenerateCooldownSeconds 收货码重生成冷却（动作时）
 * @param locationStaleMinutes             多久没有新定位标记失联（动作时）
 * @param locationJumpMeters               相邻定位点距离超过该值标记跳点（动作时）
 * @param urgeMaxPerOrder                  每单催单次数上限，0 = 不限（禁用催单用 urgeCooldownMinutes=0；动作时）
 * @param itemValueCeilingMinor            价值声明上限（分），0 = 不设校级上限（仍受平台上限约束；动作时）
 */
public record ErrandOperationSettings(
        int acceptWindowMinutes,
        int pickupWindowMinutes,
        int deliveryWindowMinutes,
        int platformCommissionBps,
        int riderDefaultBps,
        boolean riderDefaultEnabled,
        int riderDailyQuota,
        int riderMaxDistanceMeters,
        int receiptCodeLockMinutes,
        int receiptRegenerateCooldownSeconds,
        int locationStaleMinutes,
        int locationJumpMeters,
        int urgeMaxPerOrder,
        long itemValueCeilingMinor) {

    public static final int ACCEPT_WINDOW_MIN_MINUTES = 30;
    public static final int ACCEPT_WINDOW_MAX_MINUTES = 2880;
    public static final int PICKUP_WINDOW_MIN_MINUTES = 15;
    public static final int PICKUP_WINDOW_MAX_MINUTES = 2880;
    public static final int DELIVERY_WINDOW_MIN_MINUTES = 30;
    public static final int DELIVERY_WINDOW_MAX_MINUTES = 5760;
    public static final int BPS_MAX = 1000;
    public static final int RIDER_QUOTA_MIN = 1;
    public static final int RIDER_QUOTA_MAX = 100;
    public static final int RIDER_DISTANCE_MIN_METERS = 100;
    public static final int RIDER_DISTANCE_MAX_METERS = 50_000;
    public static final int RECEIPT_LOCK_MIN_MINUTES = 5;
    public static final int RECEIPT_LOCK_MAX_MINUTES = 240;
    public static final int RECEIPT_COOLDOWN_MIN_SECONDS = 30;
    public static final int RECEIPT_COOLDOWN_MAX_SECONDS = 3600;
    public static final int LOCATION_STALE_MIN_MINUTES = 1;
    public static final int LOCATION_STALE_MAX_MINUTES = 30;
    public static final int LOCATION_JUMP_MIN_METERS = 50;
    public static final int LOCATION_JUMP_MAX_METERS = 1000;
    public static final int URGE_MAX_PER_ORDER_LIMIT = 20;

    /** 平台对价值声明的绝对上限（分）：契约 {@code itemValueMinor.maximum} 同值，校级上限不得越过它。 */
    public static final long ITEM_VALUE_PLATFORM_MAX_MINOR = 10_000_000L;

    /** 缺省值 = V147 之前的硬编码口径；存量配置行与存量订单快照按它回填，上线行为不变。 */
    public static final ErrandOperationSettings DEFAULTS = new ErrandOperationSettings(
            120, 120, 240, 300, 100, true, 20, 5000, 30, 120, 3, 150, 0, 500_000L);

    public ErrandOperationSettings {
        requireRange(acceptWindowMinutes, ACCEPT_WINDOW_MIN_MINUTES, ACCEPT_WINDOW_MAX_MINUTES, "接单等待时长（分钟）");
        requireRange(pickupWindowMinutes, PICKUP_WINDOW_MIN_MINUTES, PICKUP_WINDOW_MAX_MINUTES, "取货时限（分钟）");
        requireRange(deliveryWindowMinutes, DELIVERY_WINDOW_MIN_MINUTES, DELIVERY_WINDOW_MAX_MINUTES, "送达时限（分钟）");
        requireRange(platformCommissionBps, 0, BPS_MAX, "平台抽成（万分点）");
        requireRange(riderDefaultBps, 0, BPS_MAX, "骑手违约扣款（万分点）");
        requireRange(riderDailyQuota, RIDER_QUOTA_MIN, RIDER_QUOTA_MAX, "骑手当日接单配额");
        requireRange(riderMaxDistanceMeters, RIDER_DISTANCE_MIN_METERS, RIDER_DISTANCE_MAX_METERS, "骑手配送距离上限（米）");
        requireRange(receiptCodeLockMinutes, RECEIPT_LOCK_MIN_MINUTES, RECEIPT_LOCK_MAX_MINUTES, "收货码锁定时长（分钟）");
        requireRange(receiptRegenerateCooldownSeconds, RECEIPT_COOLDOWN_MIN_SECONDS, RECEIPT_COOLDOWN_MAX_SECONDS,
                "收货码重生成冷却（秒）");
        requireRange(locationStaleMinutes, LOCATION_STALE_MIN_MINUTES, LOCATION_STALE_MAX_MINUTES, "定位失联阈值（分钟）");
        requireRange(locationJumpMeters, LOCATION_JUMP_MIN_METERS, LOCATION_JUMP_MAX_METERS, "定位跳点阈值（米）");
        requireRange(urgeMaxPerOrder, 0, URGE_MAX_PER_ORDER_LIMIT, "每单催单次数上限");
        Invariant.check(itemValueCeilingMinor >= 0 && itemValueCeilingMinor <= ITEM_VALUE_PLATFORM_MAX_MINOR,
                ErrorCode.VALIDATION_FAILED,
                "价值声明上限（分）必须落在 0~" + ITEM_VALUE_PLATFORM_MAX_MINOR + ": " + itemValueCeilingMinor);
    }

    /** 进订单快照的违约扣款比例：关闭违约扣款 = 0，后续扣款链路按"无扣款"走。 */
    public int effectiveRiderDefaultBps() {
        return riderDefaultEnabled ? riderDefaultBps : 0;
    }

    private static void requireRange(int value, int min, int max, String label) {
        Invariant.check(value >= min && value <= max, ErrorCode.VALIDATION_FAILED,
                label + "必须落在 " + min + "~" + max + ": " + value);
    }
}
