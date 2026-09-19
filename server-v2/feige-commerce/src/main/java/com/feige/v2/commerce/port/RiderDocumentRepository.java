package com.feige.v2.commerce.port;

import java.util.List;
import java.util.Optional;

import com.feige.v2.commerce.domain.errand.RiderDocument;
import com.feige.v2.kernel.id.PublicId;

/**
 * 骑手材料仓储端口（{@code errand_rider_document}，V18 新表）。
 *
 * <p>唯一性由主键 {@code (account_id, doc_type)} 承担：同一骑手同一类型只有一行当前记录。
 * 这条键是"材料清单"这件事的全部——V16/V17 用生成列表达"只允许一条 OPEN 行"的写法在这里不需要，
 * 因为撤回态仍占用同一个槽位（换材料是把这一行改掉，不是再插一行）。
 *
 * <p>没有批量 upsert：写路径一律"读现值 → 构造新值 → {@link #compareAndSet}"，
 * 让"撤回与重投并发"表现为其中一方 CAS 失败，而不是两行互盖后留下一个说不清的时间线。
 */
public interface RiderDocumentRepository {

    /** 该骑手在该校的全部材料（含已撤回），按类型名稳定排序，供"已提交材料"清单与撤回前置检查。 */
    List<RiderDocument> findByRider(long tenantId, PublicId riderId);

    Optional<RiderDocument> find(long tenantId, PublicId riderId, RiderDocument.Type type);

    /** 首次提交某类材料；主键冲突返回 false（同类型已有行，调用方改走 {@link #compareAndSet}）。 */
    boolean insert(RiderDocument document);

    /** 整行替换：{@code WHERE account_id = ? AND doc_type = ? AND tenant_id = ? AND version = ?}。 */
    boolean compareAndSet(RiderDocument next, long expectVersion);
}
