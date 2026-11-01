package com.feige.v2.platform.port;

import java.time.LocalTime;
import java.time.ZoneId;
import java.util.LinkedHashSet;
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

    /**
     * 读取用户侧通知设置页（{@code /api/v2/users/notification-settings}）的全量投影。
     * 缺失行 = 未配置 = 全开（与 {@link Preference#allOn} 同口径）；免打扰时段缺失 = 未设置。
     */
    UserNotificationSettings userSettingsOf(PublicId accountId);

    /**
     * 全量 upsert 用户侧通知设置：只写 5 个总开关列与 quiet_start/quiet_end，
     * {@code muted_kinds}、{@code quiet_zone}、渠道开关与推送 token 一律原样保留。
     * 首次插入行按表默认值补齐其余列。
     */
    void upsertUserSettings(PublicId accountId, UserNotificationSettings settings);

    /** 设备级通道 token；缺失表示该渠道不可用，调用方应降级而不是报错。 */
    Optional<String> pushToken(PublicId accountId);

    Optional<String> phoneNumberForSms(PublicId accountId);

    /**
     * 把设置页的 5 个总开关折叠进有效退订集合。
     *
     * <p>{@code muted_kinds} 是细粒度退订（论坛 B9），5 个布尔列是设置页的总开关；
     * 二者必须合并后再交给投递判定，否则设置页会变成"只写库、不生效"的假控件。
     * 评论开关同时覆盖 {@code COMMENT} 与 {@code REPLY}；公告开关对应运营推送使用的
     * {@code SYSTEM_ANNOUNCEMENT}。
     */
    static Set<String> withUserSwitches(Set<String> mutedKinds,
                                        boolean commentEnabled,
                                        boolean likeEnabled,
                                        boolean messageEnabled,
                                        boolean followEnabled,
                                        boolean announcementEnabled) {
        Set<String> kinds = new LinkedHashSet<>(mutedKinds == null ? Set.of() : mutedKinds);
        if (!commentEnabled) {
            kinds.add("COMMENT");
            kinds.add("REPLY");
        }
        if (!likeEnabled) {
            kinds.add("LIKE");
        }
        if (!messageEnabled) {
            kinds.add("DIRECT_MESSAGE");
        }
        if (!followEnabled) {
            kinds.add("FOLLOW");
        }
        if (!announcementEnabled) {
            kinds.add("SYSTEM_ANNOUNCEMENT");
        }
        return Set.copyOf(kinds);
    }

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

    /**
     * 用户侧通知设置（设置页全量投影）。
     *
     * @param commentEnabled       评论提醒总开关
     * @param likeEnabled          点赞提醒总开关
     * @param messageEnabled      私信提醒总开关
     * @param followEnabled       关注提醒总开关
     * @param announcementEnabled 系统公告总开关
     * @param quietStart          免打扰开始（含）；null = 未设置
     * @param quietEnd            免打扰结束（不含）；null = 未设置
     */
    record UserNotificationSettings(
            boolean commentEnabled,
            boolean likeEnabled,
            boolean messageEnabled,
            boolean followEnabled,
            boolean announcementEnabled,
            LocalTime quietStart,
            LocalTime quietEnd) {

        /** 缺失行 = 未配置 = 全开 + 无免打扰窗口。 */
        public static UserNotificationSettings allOn() {
            return new UserNotificationSettings(true, true, true, true, true, null, null);
        }
    }
}
