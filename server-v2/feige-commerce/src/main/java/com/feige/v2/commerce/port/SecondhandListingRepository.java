package com.feige.v2.commerce.port;

import java.time.Instant;
import java.util.List;
import java.util.Map;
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

    /** 持有商品行锁时记录卖家确认，保持商品修改时间和版本。 */
    default boolean recordSaleConfirmation(long tenantId, PublicId listingId, Instant confirmedAt) {
        throw ErrorCode.CAPABILITY_NOT_CONFIGURED.of("在售确认存储未配置");
    }

    /** 持有商品行锁时，以所见版本关闭在售商品并同时记录线下成交。 */
    default boolean recordOfflineSale(long tenantId, PublicId listingId, long expectedVersion, Instant soldAt) {
        throw ErrorCode.CAPABILITY_NOT_CONFIGURED.of("线下售出存储未配置");
    }

    default List<SaleReminderItem> scanSaleReminders(long tenantId, Instant firstCutoff,
                                                   SaleReminderCursor after, int limit) {
        return List.of();
    }

    default Optional<SaleReminderCandidate> findSaleReminderForUpdate(long tenantId, PublicId listingId) {
        return Optional.empty();
    }

    default boolean recordSaleReminder(long tenantId, PublicId listingId, Instant anchor, Instant sentAt, int ordinal) {
        throw ErrorCode.CAPABILITY_NOT_CONFIGURED.of("在售提醒进度存储未配置");
    }

    default boolean recordSaleExpiryWarning(long tenantId, PublicId listingId, Instant anchor,
                                            Instant warnedAt, Instant deadline) {
        throw ErrorCode.CAPABILITY_NOT_CONFIGURED.of("在售宽限期存储未配置");
    }

    default boolean hideExpiredSale(long tenantId, PublicId listingId, Instant anchor, Instant at) {
        throw ErrorCode.CAPABILITY_NOT_CONFIGURED.of("在售到期隐藏存储未配置");
    }

    record SaleReminderCandidate(PublicId sellerId, Instant anchor, int sentCount, Instant lastSentAt,
                                 String category, Instant expiryWarnedAt, Instant expiryDeadline) {
    }

    record SaleReminderCursor(Instant anchor, PublicId listingId) {
    }

    record SaleReminderItem(SaleReminderCursor cursor, int sentCount, Instant lastSentAt, String category,
                            Instant expiryWarnedAt, Instant expiryDeadline) {
    }

    Optional<SecondhandListing> findById(PublicId listingId);

    /**
     * 租户内读取：适配器必须在 SQL 中同时限定主键与租户，且只映射命中的行。
     * 跨校与不存在都返回空，由应用层统一翻译为 404；默认实现仅用于非持久化替身。
     */
    default Optional<SecondhandListing> findByIdInTenant(PublicId listingId, long tenantId) {
        return findById(listingId).filter(listing -> listing.tenantId() == tenantId);
    }

    /**
     * 租户内锁定读取：订单创建与消息销毁使用同一商品行作为并发闸门。
     * 真实持久化实现必须把锁保持到当前事务提交；默认实现仅供非持久化替身使用。
     */
    default Optional<SecondhandListing> findByIdInTenantForUpdate(PublicId listingId, long tenantId) {
        return findByIdInTenant(listingId, tenantId);
    }

    /** Bounded same-school, same-seller sampling for the PC review detail. Digests are never public. */
    default PhotoReviewSample sampleSellerPhotos(long tenantId, PublicId sellerId, PublicId listingId,
            String category, List<PublicId> currentMedia, Instant since, Instant until, int limit) {
        return new PhotoReviewSample(List.of(), Map.of(), 0, false);
    }

    record PhotoReviewCandidate(PublicId listingId, String title, Instant createdAt, List<PublicId> mediaIds) {
        public PhotoReviewCandidate {
            mediaIds = List.copyOf(mediaIds);
        }
    }

    record PhotoReviewSample(List<PhotoReviewCandidate> candidates, Map<PublicId, String> verifiedDigests,
                             int examinedCount, boolean truncated) {
        public PhotoReviewSample {
            candidates = List.copyOf(candidates);
            verifiedDigests = Map.copyOf(verifiedDigests);
        }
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

    /** 卖家自助视图；ON_SALE 聚合在售、锁单与审核中。 */
    enum SellerState {
        ON_SALE, REMOVED, OFFLINE_SOLD
    }

    /** 按卖家自助视图过滤；游标必须绑定同一视图，禁止跨状态翻页。 */
    CursorPage<SecondhandListing> findPageBySeller(long tenantId, PublicId sellerId, SellerState state,
                                                  String cursor, int pageSize);

    /**
     * 校内浏览：只暴露 {@code ON_SALE} 且未软删的商品。
     *
     * <p>状态过滤固定在端口里而不是交给调用方传参：把"能不能被别人看到"交给请求参数，
     * 就等于让任一次漏传过滤条件的查询把下架/草稿商品推到前台。
     *
     * @param filter 展示过滤条件（全可空 = 不过滤；min > max 在构造期即 400）
     */
    CursorPage<SecondhandListing> findPageByTenantForBrowse(long tenantId, ListingFilter filter, String cursor,
                                                            int pageSize);

    record HomeCandidate(PublicId listingId, PublicId sellerId) {}

    default List<HomeCandidate> homeCandidates(long tenantId, PublicId anchor, boolean featured, int limit) {
        throw ErrorCode.CAPABILITY_NOT_CONFIGURED.of("首页推荐未装配");
    }

    default List<SecondhandListing> homeListings(long tenantId, List<PublicId> ids) {
        throw ErrorCode.CAPABILITY_NOT_CONFIGURED.of("首页推荐未装配");
    }

    default CursorPage<SecondhandListing> homeRemainder(long tenantId, PublicId anchor, List<PublicId> excluded,
                                                      PublicId after, int limit) {
        throw ErrorCode.CAPABILITY_NOT_CONFIGURED.of("首页推荐未装配");
    }

    /**
     * 浏览/橱窗共用的展示过滤（V65 批次）：字段全可空，null = 该维度不过滤。
     *
     * <p>{@code keyword} 搜标题并应用本校有效词表，{@code category} 仍按不区分大小写的子串筛选。
     * 标题及类目子串中的 % 与 _ 按字面量处理。
     * {@code conditionLevel} 精确匹配，价格是闭区间。min > max 在构造期即拒绝：
     * 一个空集语义的区间要么 400 要么返回空页，静默吞掉区间只会让调用方把"筛选无结果"
     * 当成"库里没货"。
     *
     * <p>{@code sort}（P1）默认 {@link Sort#LATEST}（UUIDv7 时间倒序，历史游标即资源 ID）；
     * 价格/好评排序走 (排序键, id) 复合键游标，游标编码随排序方式变化，调用方不得跨排序方式混用游标。
     */
    record ListingFilter(String keyword, String category, SecondhandListing.ConditionLevel conditionLevel,
                         Long minPriceMinor, Long maxPriceMinor, Sort sort, PublicId campusId) {

        public ListingFilter(String keyword, String category, SecondhandListing.ConditionLevel conditionLevel,
                Long minPriceMinor, Long maxPriceMinor, Sort sort) {
            this(keyword, category, conditionLevel, minPriceMinor, maxPriceMinor, sort, null);
        }

        public ListingFilter {
            if (minPriceMinor != null && maxPriceMinor != null && minPriceMinor > maxPriceMinor) {
                throw ErrorCode.VALIDATION_FAILED.of("价格区间非法：下限 " + minPriceMinor + " 大于上限 "
                        + maxPriceMinor);
            }
            sort = sort == null ? Sort.LATEST : sort;
        }

        public boolean isEmpty() {
            return keyword == null && category == null && conditionLevel == null
                    && minPriceMinor == null && maxPriceMinor == null && sort == Sort.LATEST && campusId == null;
        }
    }

    /**
     * 浏览列表排序口径（P1）。LATEST 为历史默认，其余启用复合键集游标。
     *
     * <p>V153（P2-3）：新增 {@link #CURATED}——管理员人工编排的顺序，键为 {@code rank} 列
     * （NULL 视为排在所有已编排商品之后），同 rank 按 id 升序。管理员把一条商品拖到第 N 位，
     * 写的就是 {@code rank}；其它三种排序不受影响（它们按价格/好评，与 rank 无关）。
     */
    enum Sort {
        LATEST, PRICE_ASC, PRICE_DESC, RATING_DESC, CURATED
    }

    /**
     * 写入人工编排位（V153）：{@code orderedIds} 按先后顺序落 {@code rank = 步长×序号}。
     *
     * <p>步长留缝（10）而非 0/1/2 连号：管理员只想把一条插到第 2、3 位之间时，
     * 只需要改一条的 rank，不必把后面几十条全部重写。整批重排仍由本方法一次覆盖。
     *
     * <p>只动本租户、未软删、且 {@code ON_SALE} 的行；不在列表里的商品保持原 rank，
     * 因此"编排一部分"不会把未选中的商品清空成未编排。返回实际写入的行数——
     * 传了不属于本租户/已下架的 id 时行数会小于入参个数，由调用方决定是否提示。
     */
    int writeCuratedRank(long tenantId, java.util.List<PublicId> orderedIds);

    /**
     * 用户主页在售橱窗（契约 {@code GET /users/{id}/listings}）：只出 {@code ON_SALE} 且
     * <b>非匿名</b>且未软删的商品，按 ID 游标升序。
     *
     * <p>匿名商品不进橱窗是端口内固定的口径而不是调用方开关：把匿名商品挂回实名主页
     * 等于去匿名化，破坏匿名承诺——任何一次"忘了传过滤"都不能把它放出来。
     */
    CursorPage<SecondhandListing> findPageBySellerForShowcase(long tenantId, PublicId sellerId, String cursor,
                                                              int pageSize);

    /**
     * 编辑用条件更新（V65 批次）：与 {@link #compareAndSet} 同一套 CAS 谓词
     * （{@code id + state + version + deleted_at IS NULL}），但额外覆盖价格列——
     * 编辑改价（降价）是本用例的核心语义，而 compareAndSet 刻意不含价格（下架不得顺手改价）。
     * description 密文按同一 AES-GCM 组件重加密（AAD 绑商品 ID，与 insert 同路径）。
     */
    boolean updateFields(SecondhandListing next, SecondhandListing.State expectedState, long expectVersion);

    /**
     * 软删（P2-4）：REMOVED 商品的删除出口——只写 {@code deleted_at}，不改 state。
     *
     * <p>条件谓词与 CAS 同规约：{@code id + tenant + state=REMOVED + version + deleted_at IS NULL}，
     * 影响行数 0 = 并发已被别人推进（重复删除/状态被改），由应用层翻译成 409。
     * 删除后所有读路径的 {@code deleted_at IS NULL} 固定过滤自动生效，商品从"我发布的"等全部视图消失。
     */
    boolean softDelete(PublicId listingId, long tenantId, SecondhandListing.State expectedState,
                       long expectVersion, java.time.Instant at);

    /**
     * 想要计数批量（列表页 wantCount 的 N+1 收口）：一条 GROUP BY，
     * 不在清单里的商品不出现（读取方按 0 兜底）。空集合返回空 map，不发查询。
     */
    java.util.Map<PublicId, Long> wantCountsIn(long tenantId, java.util.Collection<PublicId> listingIds);

    /**
     * 订单卡封面批量取（订单视图快照）：listingId → media_ids 首个（封面）。
     * 未软删过滤固定成立；无图或商品已软删的条目在返回 Map 中缺席——交付层以缺席渲染"无图占位"，
     * 不编造默认封面。订单列表一页一次批量查询，禁止逐单 N+1。
     */
    java.util.Map<PublicId, PublicId> coverMediaIdsIn(long tenantId, java.util.Collection<PublicId> listingIds);

    /**
     * 浏览数原子递增（读路径累加事实）。不走 CAS 版本轴：浏览数是展示口径的计数器，
     * 与状态机并发迁移无关，{@code UPDATE ... SET view_count = view_count + 1} 单条语句即可。
     * 商品不存在或已软删时静默返回 false（详情读路径已先行裁决过可见性），调用方不得据此 4xx。
     */
    boolean incrementViewCount(PublicId listingId);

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

    /**
     * 与 {@link #findOnlineBySellerOrdered} 同序同谓词，但用 {@code SELECT ... FOR UPDATE} 取行：
     * <b>必须在工作单元（事务）内调用</b>。
     *
     * <p>存在理由（多副本到期处理）：配额守卫先按计数算"超额 N 件"再逐件下架。两个副本若都按
     * 同一份陈旧计数各删 N 件，卖家会被删到低于保留额度。用锁定读把同一卖家的行串行化：
     * 后到的事务会等前一个提交，再按<b>当前真实在线数</b>重算超额量，最多删到保留额度为止。
     */
    List<SecondhandListing> lockOnlineBySellerOrdered(long tenantId, PublicId sellerId, int limit);

    /** 卖家在线计数分组（V46 到期处理扫描）：仅 ON_SALE/LOCKED，未软删。 */
    List<SellerOnlineCount> countOnlineGroupBySeller(long tenantId);

    /**
     * 管理端用户行为时间线：该卖家的全部商品（含已售/已下架），按 ID 倒序（最新在前）游标翻页。
     * 软删过滤固定成立；cursor 语义为"小于"（旧于本页末条）。
     */
    CursorPage<SecondhandListing> findAdminTimelinePage(long tenantId, PublicId sellerId, String cursor, int limit);

    /** 有在线商品的租户（到期处理扫描的租户枚举）。 */
    List<Long> tenantsWithOnline();

    /** 仍在售的历史匿名商品作者提醒候选；未实现的非持久化替身返回空。 */
    default CursorPage<LegacyListingNotice> findLegacyAnonymousNoticePage(String cursor, int pageSize) {
        return CursorPage.empty();
    }

    record LegacyListingNotice(long tenantId, PublicId sellerId, PublicId listingId) { }

    record SellerOnlineCount(PublicId sellerId, long onlineCount) {
    }
}
