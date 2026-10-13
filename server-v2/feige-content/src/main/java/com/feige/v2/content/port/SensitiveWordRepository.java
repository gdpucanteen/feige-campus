package com.feige.v2.content.port;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

import com.feige.v2.kernel.id.PublicId;

/**
 * 本地敏感词库的管理面端口（V82）：词表 CRUD 与列表读取，管理用例专用。
 *
 * <p>与 {@link SensitiveWordPort}（发布链路的缓存读）刻意分开：应用服务（管理用例）
 * 需要的是写路径与即时一致的行视图；发布链路需要的是带缓存的词表快照。
 * 两者由同一实现承载（写路径顺手失效缓存），但端口分离让两边的调用方都看不见对方的复杂度。
 */
public interface SensitiveWordRepository {

    /**
     * 词表行视图。{@code revision} 是乐观锁版本：启用/停用按版本 CAS，
     * 后到者返回空由应用服务翻成 409。
     */
    record WordRow(PublicId id, long tenantId, String word, boolean enabled, long revision,
                   Instant createdAt, Instant updatedAt) {
    }

    /** 列表（单页有界，不含游标）：管理面词表量级小，一次取全再由调用方限制上限。 */
    List<WordRow> list(long tenantId, Boolean enabled, int limit);

    /** 按主键取行（租户谓词必带）；不存在或不属于本租户返回空。 */
    Optional<WordRow> find(long tenantId, PublicId id);

    /**
     * 插入一个词；返回新插入的行视图。(tenant_id, word) 撞唯一键时幂等返回空
     * （已存在，不重复插入）。成功后实现方必须失效该租户的读取缓存。
     */
    Optional<WordRow> insert(long tenantId, String word);

    /**
     * 启用/停用（版本 CAS）：{@code expectedRevision} 与当前行一致才生效并返回新版本；
     * 不一致或行不存在返回空。成功后实现方必须失效该租户的读取缓存。
     */
    Optional<Long> setEnabled(long tenantId, PublicId id, boolean enabled, long expectedRevision);

    /** 删除一个词（租户谓词必带）；行不存在返回 false。成功后实现方必须失效该租户的读取缓存。 */
    boolean delete(long tenantId, PublicId id);
}
