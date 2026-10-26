package com.feige.v2.platform.port;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

/**
 * 通知渠道按 kind 的配置端口（V111 {@code notification_channel_config}，GLOBAL）。
 *
 * <p>每一行描述"某一类通知（kind，如 TRADE_ORDER / SOCIAL_COMMENT）走哪些渠道、用哪个微信
 * 模板、跳哪个小程序页面"。配置是运维侧动作：模板 ID 必须先在微信公众平台申请到后填入，
 * 空 = 该渠道未配置，投递时适配器 fail-closed 降级为仅站内信。
 *
 * <p><b>读配置不做长缓存</b>：管理端改完配置立即生效。实现可做短缓存（秒级）或直接读库——
 * 投递路径对本端口的调用频次等于外部渠道投递次数，不是热点；这里不引入缓存失效复杂度。
 */
public interface NotificationChannelConfigPort {

    /** 单个 kind 的渠道配置视图。 */
    record ConfigView(
            String kind,
            String subscribeTemplateId,
            String officialTemplateId,
            String routeTemplate,
            ChannelFlags flags,
            FieldMapping fieldMapping,
            String updatedBy,
            Instant updatedAt) {

        public ConfigView {
            if (kind == null || kind.isBlank()) {
                throw new IllegalArgumentException("notification channel config kind 不得为空");
            }
            flags = flags == null ? ChannelFlags.allInApp() : flags;
            fieldMapping = fieldMapping == null ? FieldMapping.defaults() : fieldMapping;
        }

        /** subscribe/official 模板 ID 是否都未配置（该 kind 无外部渠道可用）。 */
        public boolean noExternalTemplate() {
            return (subscribeTemplateId == null || subscribeTemplateId.isBlank())
                    && (officialTemplateId == null || officialTemplateId.isBlank());
        }
    }

    /** 三路渠道开关：站内信恒开，订阅消息/服务号按配置。 */
    record ChannelFlags(boolean subscribe, boolean official, boolean inApp) {

        public static ChannelFlags allInApp() {
            return new ChannelFlags(false, false, true);
        }
    }

    /** 微信模板 data 字段名映射：默认 title→thing1、body→thing2（微信订阅消息最常见形状）。 */
    record FieldMapping(String titleField, String bodyField) {

        public static FieldMapping defaults() {
            return new FieldMapping("thing1", "thing2");
        }
    }

    Optional<ConfigView> findByKind(String kind);

    List<ConfigView> listAll();

    /**
     * upsert 一个 kind 的配置（管理端保存）。模板 ID 传 null/空白 = 清空（该渠道回落到未配置）。
     *
     * @param updatedBy 管理员账号（actorId 字符串），审计追溯用
     */
    void upsert(String kind, String subscribeTemplateId, String officialTemplateId,
                String routeTemplate, String channelFlagsJson, String fieldMappingJson, String updatedBy);
}
