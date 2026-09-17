package com.feige.service.domain.payment.entity;

import com.baomidou.mybatisplus.annotation.*;
import lombok.Data;
import lombok.experimental.Accessors;
import java.io.Serializable;
import java.time.LocalDateTime;

/**
 * 支付配置实体 — 存储微信支付/随行付配置
 * 管理后台「小程序管理 → 支付配置」页面操作此表
 * 配置保存后动态生效，无需重启服务
 */
@Data
@Accessors(chain = true)
@TableName("pay_config")
public class PayConfig implements Serializable {

    @TableId(value = "id", type = IdType.AUTO)
    private Long id;

    /** 配置类型: wechat=微信支付, tianque=随行付 */
    @TableField("config_type")
    private String configType;

    /** 微信小程序AppID */
    @TableField("app_id")
    private String appId;

    /** 微信小程序AppSecret */
    @TableField("app_secret")
    private String appSecret;

    /** 商户号 */
    @TableField("mch_id")
    private String mchId;

    /** APIv3密钥 */
    @TableField("api_v3_key")
    private String apiV3Key;

    /** 商户证书序列号 */
    @TableField("mch_serial_no")
    private String mchSerialNo;

    /** 商户私钥文件内容(PEM格式Base64) */
    @TableField("private_key_content")
    private String privateKeyContent;

    /** 支付回调URL */
    @TableField("notify_url")
    private String notifyUrl;

    /** 退款回调URL */
    @TableField("refund_notify_url")
    private String refundNotifyUrl;

    /** 提现回调URL */
    @TableField("transfer_notify_url")
    private String transferNotifyUrl;

    /** 随行付商户密钥 */
    @TableField("tianque_merchant_key")
    private String tianqueMerchantKey;

    /** 是否启用: 0=禁用, 1=启用 */
    @TableField("enabled")
    private Integer enabled;

    @TableField(value = "create_time", fill = FieldFill.INSERT)
    private LocalDateTime createTime;

    @TableField(value = "update_time", fill = FieldFill.INSERT_UPDATE)
    private LocalDateTime updateTime;
}
