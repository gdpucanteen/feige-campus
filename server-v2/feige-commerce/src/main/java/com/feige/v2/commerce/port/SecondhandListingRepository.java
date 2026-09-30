package com.feige.v2.commerce.port;

import java.util.List;
import java.util.Optional;

import com.feige.v2.commerce.domain.trade.SecondhandListing;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.pagination.CursorPage;

/**
 * 二手商品仓储端口（{@code secondhand_listing} 的 V18 形态）。
 *
 * <p><b>为什么这里曾经是一片空白</b>：V1 建表时没有成色/类目/图片/联系策略/浏览数这些列，
 * 任何适配器都只能把聚合的一部分写出去、读回另一部分，于是上一次会话直接把孤儿端口与孤儿服务删掉了。
 * V18 补齐五列之后，本端口才有可信的实现；描述正文走 V1 已有的 {@code description_ciphertext}
 * （字段级加密，AAD 绑定商品 ID）。
 *
 * <p>{@link #compareAndSet} 与订单侧同规约：调用方把读到的 {@code expectedState + expectVersion}
 * 原样带进 {@code WHERE id = ? AND state = ? AND version = ?}，影响行数 0 即并发失败。
 * 商品状态会随订单生命周期被动迁移（LOCKED/SOLD），没有条件更新就会出现
 * "两个买家各拿一份 ON_SALE 快照、谁都能把商品标成自己的成交"。
 *
 * <p>两个翻页方法都自带租户谓词，不存在"按 ID 直取再判租户"的读法可用于列表；
 * 软删（{@code deleted_at IS NULL}）在端口内固定成立，调用方无法关掉它。
 */
public interface SecondhandListingRepository {

    Optional<SecondhandListing> findById(PublicId listingId);

    /** 租户内读取：跨校商品必须表现为"不存在"，所以这里抛 {@code TENANT_MISMATCH} 而不是静默过滤。 */
    default Optional<SecondhandListing> findByIdInTenant(PublicId listingId, long tenantId) {
        return findById(listingId).filter(listing -> {
            if (listing.tenantId() != tenantId) {
                throw ErrorCode.TENANT_MISMATCH.of("商品 " + listingId + " 不属于租户 " + tenantId);
            }
            return true;
        });
    }

    /** 新增商品；主键冲突返回 false（幂等键重放时由上层按已存在处理）。 */
    boolean insert(SecondhandListing listing);

    /** 条件更新：期望态 + 期望版本都不匹配即 false，绝不退化成读—改—写。 */
    boolean compareAndSet(SecondhandListing next, SecondhandListing.State expectedState, long expectVersion);

    /**
     * "我发布的"：同一卖家的全部未软删商品（含 REMOVED/SOLD 终态——卖家要能看到自己已下架的历史）。
     * 按 ID 升序游标翻页（UUIDv7 即创建序）。
     */
    CursorPage<SecondhandListing> findPageBySeller(long tenantId, PublicId sellerId, String cursor, int pageSize);

    /**
     * 校内浏览：只暴露 {@code ON_SALE} 且未软删的商品。
     *
     * <p>状态过滤固定在端口里而不是交给调用方传参：把"能不能被别人看到"交给请求参数，
     * 就等于让任一次漏传过滤条件的查询把下架/草稿商品推到前台。
     *
     * @param keyword 标题模糊匹配（不区分大小写子串，% 与 _ 按字面量处理）；null/空白 = 不过滤
     */
    CursorPage<SecondhandListing> findPageByTenantForBrowse(long tenantId, String keyword, String cursor,
                                                            int pageSize);

    /**
     * 卖家有效在线商品数（配额口径：仅 ON_SALE/LOCKED，未软删）。
     *
     * <p>配额判定必须用服务端计数——前端计数可被并发与弱网打穿。已售/已下架是否释放额度
     * 是登记在配置版本里的口径（V41 起：释放，计数只看在架两态）。
     */
    long countOnlineBySeller(long tenantId, PublicId sellerId);

    /**
     * 管理端按状态分页（V43 审核队列）：租户谓词进端口，state 必填（默认 REVIEWING 由调用方传），
     * 软删过滤固定成立。游标为商品 ID（UUIDv7），与全域游标分页同口径。
     */
    CursorPage<SecondhandListing> findPageByState(long tenantId, SecondhandListing.State state, String cursor,
                                                  int pageSize);

    /**
     * 卖家商品状态统计（V45 档案）：按状态聚合计数（未软删），reviewing/rejected 单列——
     * 审核治理视角需要它们与在售数分开看。
     */
    ListingStats listingStatsFor(long tenantId, PublicId sellerId);

    /** 档案统计视图（有界数字）。 */
    record ListingStats(long total, long onSale, long reviewing, long rejected, long sold) {
    }

    /**
     * 卖家在线商品清单（V46 到期处理）：ON_SALE/LOCKED 按 created_at 升序（旧→新），
     * 供"从旧到新下架至额度内"的执行与预览共用同一口径。
     */
    List<SecondhandListing> findOnlineBySellerOrdered(long tenantId, PublicId sellerId, int limit);

    /** 卖家在线计数分组（V46 到期处理扫描）：仅 ON_SALE/LOCKED，未软删。 */
    List<SellerOnlineCount> countOnlineGroupBySeller(long tenantId);

    /** 有在线商品的租户（到期处理扫描的租户枚举）。 */
    List<Long> tenantsWithOnline();

    record SellerOnlineCount(PublicId sellerId, long onlineCount) {
    }
}
