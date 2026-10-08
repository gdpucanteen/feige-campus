package com.feige.v2.platform.port;

import java.time.LocalTime;
import java.time.ZoneId;
import java.util.Optional;
import java.util.Set;

import com.feige.v2.kernel.id.PublicId;

/**
 * 通知偏好端口：退订与免打扰时段（用户级事实，归 identity/social 侧存储）。
 *
 * <p>免打扰时段只推迟**非关键**渠道（短信、推送），站内事实照常落库，
 * 资金相关事件不受本端口影响 —— 那是 EventKind.Category 的队列隔离职责。
 */
public interface NotificationPreferenceGateway {

    Preference of(PublicId accountId);

    /**
     * 全量替换退订集合（论坛 B9 设置页写入口）：{@code muted_kinds} 之外的偏好列
     * （免打扰时段/渠道开关/推送 token）一律原样保留。空集 = 恢复全部接收。
     * 写入方负责校验 kind 合法性；缺失行视为首次配置并按表默认值补齐其余列。
     */
    void upsertMutedKinds(PublicId accountId, Set<String> mutedKinds);

    /** 设备级通道 token；缺失表示该渠道不可用，调用方应降级而不是报错。 */
    Optional<String> pushToken(PublicId accountId);

    Optional<String> phoneNumberForSms(PublicId accountId);

    /**
     * @param kinds        已退订的通知类型（{@code notification.kind}）
     * @param quietStart   免打扰开始（含），用户本地时区
     * @param quietEnd     免打扰结束（不含）；{@code start > end} 表示跨零点
     * @param quietZone    免打扰判定时区，绝不允许按服务器时区判定
     * @param smsDisabled  短信总开关
     * @param pushDisabled 推送总开关
     */
    record Preference(
            PublicId accountId,
            Set<String> kinds,
            LocalTime quietStart,
            LocalTime quietEnd,
            ZoneId quietZone,
            boolean smsDisabled,
            boolean pushDisabled) {

        public Preference {
            kinds = kinds == null ? Set.of() : Set.copyOf(kinds);
        }

        public static Preference allOn(PublicId accountId) {
            return new Preference(accountId, Set.of(), null, null, ZoneId.of("UTC"), false, false);
        }

        public boolean muted(String kind) {
            return kind != null && kinds.contains(kind);
        }

        public boolean smsAllowed() {
            return !smsDisabled;
        }

        public boolean pushAllowed() {
            return !pushDisabled;
        }

        /** 给定时刻是否落在免打扰窗口内（支持跨零点；未配置窗口则永不静默）。 */
        public boolean inQuietHours(java.time.Instant at) {
            if (quietStart == null || quietEnd == null || quietStart.equals(quietEnd)) {
                return false;
            }
            LocalTime local = LocalTime.ofInstant(at, quietZone == null ? ZoneId.of("UTC") : quietZone);
            if (quietStart.isAfter(quietEnd)) {
                return !local.isBefore(quietStart) || local.isBefore(quietEnd);
            }
            return !local.isBefore(quietStart) && local.isBefore(quietEnd);
        }
    }
}
