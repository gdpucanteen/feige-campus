package com.feige.v2.commerce.port;

import java.time.Instant;
import java.util.Optional;
import com.feige.v2.commerce.domain.policy.SecondhandPayoutHoldSettings;
import com.feige.v2.kernel.id.PublicId;

/**
 * 售后冻结天数的租户级配置（运营后台自助填写）。
 *
 * <p>fail-closed：仓储读取抛错必须让调用失败，不得拿默认值继续放行提现——写死 1 天会悄悄改掉运营的口径。
 */
public interface SecondhandPayoutHoldSettingsRepository {

    Optional<SecondhandPayoutHoldSettings> find(long tenantId);

    void save(long tenantId, SecondhandPayoutHoldSettings settings, PublicId updatedBy, Instant at);
}
