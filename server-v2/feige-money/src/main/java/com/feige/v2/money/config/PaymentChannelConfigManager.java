package com.feige.v2.money.config;

import java.util.List;
import java.util.Map;

import com.feige.v2.money.domain.payment.PaymentChannel;

/**
 * 支付渠道凭据保险柜的管理面（V119）：后台自助上传/保存/启停，安全底线不降。
 *
 * <p>三条硬边界（实现方必须兑现，交付层与页面据此设计）：
 * <ol>
 *   <li><b>明文只进不出</b>——保存时服务端校验材料（构造网关/验签器即解析 PEM 与密钥，
 *       坏材料拒绝保存且不动现网装配），加密落库；状态视图只回"来源/启停/字段是否已配置/
 *       标识尾缀"，任何路径不回明文与密文。</li>
 *   <li><b>即时生效</b>——保存/启停原子换入运行时注册表；停用是收款入口的 kill switch
 *       （503），退款与查询链路不受开关影响。</li>
 *   <li><b>解密失败 fail-closed 到部署基线</b>——密钥轮换后旧密文解不开时按"无 DB 配置"
 *       回退环境装配并在状态视图明示，绝不带着空网关假装可用。</li>
 * </ol>
 *
 * <p>非机密参数（回调地址、超时、网关 URL 等）继续来自部署环境——它们不是秘密，
 * 且与域名/网络拓扑耦合，留在 .env 是对的；保险柜只管凭据本体。
 */
public interface PaymentChannelConfigManager {

    /**
     * 保存微信渠道凭据（覆盖环境装配并启用收款）。
     *
     * @throws com.feige.v2.kernel.error.V2Exception 材料非法（PEM/密钥解析失败）→ 400 语义，
     *         拒绝保存且现网装配保持原状。
     */
    ChannelConfigReceipt saveWechat(WechatCredentialBundle bundle, String updatedBy);

    /**
     * 保存天阙 PaaS 渠道凭据（覆盖环境装配并启用收款；天阙历史 MD5 协议不经保险柜）。
     */
    ChannelConfigReceipt saveTianque(TianqueCredentialBundle bundle, String updatedBy);

    /** 启停开关：停用=收款入口 503；启用要求已有可用装配（环境或保险柜）。 */
    ChannelConfigReceipt setEnabled(PaymentChannel channel, boolean enabled, String updatedBy);

    /** 收款入口可用性（ChannelPaymentSupport 据此拦截 kill switch）。 */
    boolean isCollectable(PaymentChannel channel);

    /**
     * 当前注册表行（渠道未注册返回 null）：入口只拦"显式停用"，
     * 未装配的受理/退避语义交给商户号路由与 worker 外呼层。
     */
    RuntimeChannelRegistry.RegisteredChannel runtimeChannelOf(PaymentChannel channel);

    /** 状态视图（脱敏）：每渠道一行。 */
    RuntimeChannelStatus status();

    /** 微信凭据束（六项全必填；机密字段仅存在于保存请求的服务端内存）。 */
    record WechatCredentialBundle(String appId, String merchantId, String certificateSerial,
                                  String apiV3KeyBase64, String merchantPrivateKeyPem,
                                  String platformCertificatePem) {
    }

    /** 天阙 PaaS 凭据束（五项全必填）。 */
    record TianqueCredentialBundle(String orgId, String gatewayUrl, String appid,
                                   String merchantPrivateKeyPem, String platformPublicKeyPem) {
    }

    /** 保存/启停回执（脱敏：只带渠道、启停、来源与版本）。 */
    record ChannelConfigReceipt(PaymentChannel channel, boolean enabled,
                                RuntimeChannelRegistry.Source source, long version) {
    }

    /**
     * 状态视图行：{@code fields} 的 key 是字段名（与页面文案对应）、value 是脱敏状态
     * （{@code null}=未配置；非 null=尾缀掩码）。{@code decryptFailure} 非空时表示
     * 保险柜密文已不可解（如密钥轮换），当前回退到 {@code source} 指示的装配。
     */
    record RuntimeChannelStatus(List<StatusRow> rows) {
        public RuntimeChannelStatus {
            rows = List.copyOf(rows);
        }

        public record StatusRow(PaymentChannel channel, boolean enabled,
                                RuntimeChannelRegistry.Source source, boolean dbConfigured,
                                String decryptFailure, Map<String, String> maskedFields) {
            public StatusRow {
                // 机密字段以 null 表达"已配置不展示"——Map.copyOf 拒 null，用 unmodifiableMap 保语义
                maskedFields = maskedFields == null ? Map.of()
                        : java.util.Collections.unmodifiableMap(new java.util.LinkedHashMap<>(maskedFields));
            }

            /** 访问器返回防御拷贝（EI_EXPOSE_REP）：null 值语义保留。 */
            @Override
            public Map<String, String> maskedFields() {
                return maskedFields == null ? Map.of()
                        : java.util.Collections.unmodifiableMap(new java.util.LinkedHashMap<>(maskedFields));
            }
        }
    }
}
