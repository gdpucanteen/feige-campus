package com.feige.v2.identity.port;

import java.util.List;
import java.util.Optional;

import com.feige.v2.identity.domain.ConsentRecord;
import com.feige.v2.kernel.id.PublicId;

/**
 * 用户协议同意事实存储端口（V-20 同意闭环，V144 {@code user_consent}）。
 *
 * <p>append-only：只有插入与读取，没有 update/delete。幂等由表上唯一键
 * {@code uk_user_consent (account_id, doc_key, doc_version)} 裁决——插入撞键由实现按
 * {@code DuplicateKeys} 口径翻译成 false，调用方据此回读既有行（不重复记时刻）。
 */
public interface ConsentRepository {

    /**
     * 追加一条同意事实。
     *
     * @return true = 新落一行；false = 撞唯一键（同账号对同协议版本已有同意，幂等重放）
     */
    boolean insert(ConsentRecord record);

    /** 按账号取全部同意事实（同意时间倒序；账号级事实，不按租户收窄）。 */
    List<ConsentRecord> listByAccount(PublicId accountId);

    /** 取账号对某协议某版本的既有同意（撞唯一键后的回读源）；不存在返回 empty。 */
    Optional<ConsentRecord> find(PublicId accountId, String docKey, String docVersion);
}
