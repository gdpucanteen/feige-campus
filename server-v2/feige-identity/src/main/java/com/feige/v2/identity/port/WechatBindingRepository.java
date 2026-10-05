package com.feige.v2.identity.port;

import java.util.Optional;

import com.feige.v2.kernel.id.PublicId;

/**
 * 微信 openid ↔ 账号绑定仓储端口（V56 {@code wechat_binding}）。
 *
 * <p>双向唯一：一个 openid 绑一个账号（uk_wechat_openid），一个账号只绑一个微信号
 * （uk_wechat_account）。换绑走客服/管理端（删行重绑），本端口不做历史追加。
 */
public interface WechatBindingRepository {

    Optional<WechatBindingView> findByOpenid(String openid);

    Optional<WechatBindingView> findByAccount(long tenantId, PublicId accountId);

    /** @return false = 该 openid 已绑定（幂等重放，不产生新行） */
    boolean insert(long tenantId, PublicId accountId, String openid, String phone);

    /** 登记手机号授权事实（微信手机号授权接口解出的号码）。 */
    void updatePhone(long tenantId, PublicId accountId, String phone);

    /** 绑定视图：归属事实（本端口只服务绑定查询，聚合在 identity 域）。 */
    record WechatBindingView(PublicId accountId, long tenantId, String openid, String phone) {
    }
}
