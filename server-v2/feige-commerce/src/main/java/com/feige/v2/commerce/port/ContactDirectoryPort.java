package com.feige.v2.commerce.port;

import java.util.Optional;

import com.feige.v2.kernel.id.PublicId;

/**
 * 联系方式目录端口：按账号取真实/脱敏手机号。明文只从 {@code account.phone_ciphertext}
 * 解密而来（AAD {@code account:<id>:phone}），实现不得记录明文、不得落入日志；
 * 账号没有手机号或解密失败返回 empty，由调用方展示"未绑定/不可用"，不得伪造号码。
 */
public interface ContactDirectoryPort {

    /** 真实手机号（E.164 或国内 11 位明文）；仅供窗口内的订单参与方与授权管理员敏感查看。 */
    Optional<String> realPhone(long tenantId, PublicId accountId);

    /** 服务端产出的脱敏手机号（如 138****5678）；前端不得二次拼接。 */
    Optional<String> maskedPhone(long tenantId, PublicId accountId);

    /** 账号是否绑定过手机号（窗口展示"未绑定"与"已隐藏"的区分依据）。 */
    boolean hasPhone(long tenantId, PublicId accountId);
}
