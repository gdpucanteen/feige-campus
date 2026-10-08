package com.feige.v2.identity.port;

import java.util.Optional;

import com.feige.v2.kernel.id.PublicId;

/**
 * 微信 openid ↔ 账号绑定仓储端口（V56 {@code wechat_binding}）。
 *
 * <p>双向唯一：一个 openid 绑一个账号（uk_wechat_openid），一个账号只绑一个微信号
 * （uk_wechat_account）。换绑走客服/管理端（删行重绑），本端口不做历史追加。
 *
 * <p>手机号归属（2026-10-06 Account.phone 聚合改造）：微信手机号授权解出的号码经
 * 既有注册链路写入账号聚合（Account.phone_ciphertext/phone_hmac_index，与口令注册同密级），
 * 本表不再留存明文副本——V59 已删除 phone 列，绑定表只表达"openid ↔ 账号"归属事实。
 */
public interface WechatBindingRepository {

    Optional<WechatBindingView> findByOpenid(String openid);

    Optional<WechatBindingView> findByAccount(long tenantId, PublicId accountId);

    /** @return false = 该 openid 已绑定（幂等重放，不产生新行） */
    boolean insert(long tenantId, PublicId accountId, String openid);

    /** 绑定视图：归属事实（本端口只服务绑定查询，聚合在 identity 域）。 */
    record WechatBindingView(PublicId accountId, long tenantId, String openid) {
    }
}
