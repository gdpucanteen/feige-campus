package com.feige.v2.commerce.domain.address;

import java.time.Instant;
import java.util.Objects;

import com.feige.v2.commerce.domain.support.Invariant;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;

/**
 * 地址簿条目聚合：一个账号在自己学校里的常用收发件地址。
 *
 * <p>建模口径（V70）：
 * <ul>
 *   <li>(tenantId, accountId) 私有资产——任何读写在仓储层都带双键，跨账号同租户按不存在处理；</li>
 *   <li>{@code phone} 在领域对象里是<b>明文中转形态</b>：只活在单个请求的内存里，
 *       落库由适配器加密（AAD 绑行）、出网由交付层脱敏，本对象不序列化、不进日志；</li>
 *   <li>{@code isDefault} 即"置顶"：列表按默认在前排序，写路径由应用服务保证同账号至多一条；</li>
 *   <li>软删除（{@code deletedAt} 非空 = 已删）：读路径恒过滤，条目不可复活除非 DBA 干预；</li>
 *   <li>乐观锁 {@code version}：并发编辑后到者收 {@code CONFLICT}，不允许静默覆盖。</li>
 * </ul>
 */
public record AddressBookEntry(
        PublicId id,
        long tenantId,
        PublicId accountId,
        String pointName,
        String doorDetail,
        String contactName,
        String phone,
        boolean isDefault,
        Instant lastUsedAt,
        long version,
        Instant createdAt,
        Instant updatedAt,
        Instant deletedAt) {

    public AddressBookEntry {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(accountId, "accountId");
        pointName = Invariant.requireText(pointName, ErrorCode.VALIDATION_FAILED, "地址簿地点名称不能为空");
        if (tenantId <= 0) {
            throw ErrorCode.TENANT_CONTEXT_MISSING.of("地址簿条目缺少租户归属");
        }
        if (version < 1) {
            throw ErrorCode.VALIDATION_FAILED.of("地址簿条目版本必须从 1 起: " + version);
        }
        Objects.requireNonNull(createdAt, "createdAt");
        Objects.requireNonNull(updatedAt, "updatedAt");
    }

    /** 新建条目（version=1、时间戳同一时刻）；{@code id} 由应用服务生成，保持领域不依赖 ID 发生器。 */
    public static AddressBookEntry newEntry(PublicId id, long tenantId, PublicId accountId, String pointName,
                                            String doorDetail, String contactName, String phone,
                                            boolean isDefault, Instant now) {
        return new AddressBookEntry(id, tenantId, accountId, pointName, doorDetail, contactName, phone,
                isDefault, null, 1, now, now, null);
    }

    /**
     * 编辑产出新实例：版本 +1（与适配器 CAS 的期望版本配对），{@code updatedAt} 推进；
     * {@code lastUsedAt} 与软删态原样保留。
     */
    public AddressBookEntry withDetails(String pointName, String doorDetail, String contactName, String phone,
                                        boolean isDefault, long expectedVersion, Instant now) {
        return new AddressBookEntry(id, tenantId, accountId, pointName, doorDetail, contactName, phone,
                isDefault, lastUsedAt, expectedVersion + 1, createdAt, now, deletedAt);
    }

    /** 置顶（设为默认地址）产出新实例；地点与联系事实不变。 */
    public AddressBookEntry pinned(long expectedVersion, Instant now) {
        return new AddressBookEntry(id, tenantId, accountId, pointName, doorDetail, contactName, phone,
                true, lastUsedAt, expectedVersion + 1, createdAt, now, deletedAt);
    }

    /** 该条目是否仍在册（未软删）。 */
    public boolean active() {
        return deletedAt == null;
    }
}
