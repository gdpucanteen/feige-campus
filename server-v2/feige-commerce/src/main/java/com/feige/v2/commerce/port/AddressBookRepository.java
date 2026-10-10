package com.feige.v2.commerce.port;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

import com.feige.v2.commerce.domain.address.AddressBookEntry;
import com.feige.v2.kernel.id.PublicId;

/**
 * 地址簿仓储端口：(tenantId, accountId) 双键私有，读路径恒过滤软删行。
 *
 * <p>电话密文的加解密是适配器职责（AAD {@code address:<id>:phone}），端口两侧传领域对象
 * （明文中转）；实现不得把明文写入日志或错误信息。
 */
public interface AddressBookRepository {

    /** 全量在册条目，默认在前、最近使用在前、其余按创建时间倒序；地址簿有 50 条上限，无需分页。 */
    List<AddressBookEntry> listActive(long tenantId, PublicId accountId);

    /** 单条在册条目；不存在、非本人或已软删一律 empty（调用方按 404 答，不泄露存在性）。 */
    Optional<AddressBookEntry> findActive(long tenantId, PublicId accountId, PublicId id);

    /** 插入新条目；主键冲突按运行时异常抛出（应用服务用随机 UUIDv7，不预期冲突）。 */
    void insert(AddressBookEntry entry);

    /** CAS 更新（{@code WHERE version = expectedVersion}），并发落败返回 false（应用服务转 CONFLICT）。 */
    boolean update(AddressBookEntry entry, long expectedVersion);

    /** 把同账号其余条目的默认位清零（置顶/新默认的前置清场）；不推进这些行的版本。 */
    void clearDefaultsExcept(long tenantId, PublicId accountId, PublicId exceptId, Instant at);

    /** 默认条目被删后由"排序最前的存活条目"接管默认位（列表排序同一口径）；没有任何存活条目时静默跳过。 */
    void promoteFirstToDefault(long tenantId, PublicId accountId, Instant at);

    /** 仅推进 {@code lastUsedAt}（选择器选中即触达），不改地点事实、不推进版本与 {@code updatedAt}。 */
    void touchUsed(long tenantId, PublicId accountId, PublicId id, Instant at);

    /** 软删；幂等，目标不存在或已删时不报错（返回是否确有行被标记，仅用于测试观察）。 */
    boolean softDelete(long tenantId, PublicId accountId, PublicId id, Instant at);

    /** 在册条目计数（50 条上限的判定依据）。 */
    long countActive(long tenantId, PublicId accountId);
}
