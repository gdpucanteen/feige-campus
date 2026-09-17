package com.feige.service.domain.trade.service;

import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.baomidou.mybatisplus.extension.service.IService;
import com.feige.service.domain.trade.entity.Secondhand;
import java.util.List;

/**
 * 二手交易订单服务
 * 对齐旧系统 SecondHandOrder 的业务逻辑
 */
public interface SecondhandService extends IService<Secondhand> {

    /**
     * 分页查询二手订单列表（待接单的）
     */
    Page<Secondhand> pageSecondhand(int page, int size, Integer schoolId,
                                      String keyword, String orderKind, String sort);

    /**
     * 分页查询二手订单列表（支持价格区间过滤）
     */
    Page<Secondhand> pageSecondhandWithPrice(int page, int size, Integer schoolId,
                                              String keyword, String orderKind, String sort,
                                              java.math.BigDecimal minPrice, java.math.BigDecimal maxPrice,
                                              Integer conditionLevel);

    /**
     * 获取二手订单详情
     */
    Secondhand getSecondhandDetail(String id);

    /**
     * 发布二手订单
     */
    Secondhand publishSecondhand(PublishCommand cmd);

    /**
     * 更新订单状态
     */
    void updateStatus(String id, int status, String userId);

    /**
     * 卖家降价（仅本人在售商品可改价，CAS 防并发与状态冲突，同步重建 ES 索引）
     */
    void updatePrice(String id, java.math.BigDecimal price, String userId);

    /**
     * PM-二手 P1: 卖家填写/更正发货单号。
     * 前提: 卖家本人 + orderState=2(已售出) + escrowState=0(托管中/已付款待发货)。
     * 行为: CAS 写入 delivery_no 与 delivered_time；同单号重复提交幂等成功；
     *       托管中可更正单号（delivered_time 同步刷新）。
     */
    void markDelivered(String id, String deliveryNo, String userId);

    /**
     * 增加浏览量
     */
    void incrementViewCount(String id);

    /**
     * H-4: 增加浏览量（带用户ID，用户维度去重）
     * 同一用户24小时内对同一商品只计一次浏览
     */
    void incrementViewCount(String id, String userId);

    /**
     * 分页查询用户发布的二手订单
     */
    Page<Secondhand> pageUserSecondhand(int page, int size, String userId, int status);

    /**
     * P0-4: 分页查询用户买到的二手订单（买家视角，按 applicantId 查询）
     * @param status -1=全部, 0=在售(未使用), 1=待支付, 2=待收货/已售, 3=已下架
     * @param escrowStates 担保状态过滤（可空）: [0]=待收货, [1]=已完成, [2,3,4]=退款/售后 —
     *                     V3-R2-4修复: 状态过滤下沉服务端，避免客户端二次过滤与分页冲突
     */
    Page<Secondhand> pagePurchasedSecondhand(int page, int size, String userId, int status, java.util.List<Integer> escrowStates);

    /**
     * T3.6: 买家创建二手订单（下单）
     * 金额服务端取 Secondhand.orderCost，与 P1-T1.1 支付契约一致。
     * 订单状态机: 待支付(orderState=1) → 已支付/担保(escrowState=0) → 已放款/已退款
     * 幂等: 同一商品同一买家未支付订单不可重复下单。
     *
     * @param itemId  商品ID
     * @param buyerId 买家ID（从JWT获取）
     * @return 创建后的二手商品订单（含服务端金额）
     */
    Secondhand createOrder(String itemId, String buyerId);

    /**
     * BUG-P1-13: 买家确认收货，触发担保交易打款给卖家
     */
    void confirmReceipt(String id, String userId);

    /**
     * BUG-P1-13: 超时自动确认收货（7天未确认自动确认）
     */
    int autoConfirmEscrow();

    /**
     * P0-5: 释放超时未支付订单
     * 扫描 orderState=1(待支付) 且 escrowState IS NULL 且 startTime < 30分钟前 的订单，
     * CAS 释放回 orderState=0(在售) 并清空 applicantId。
     */
    int releaseExpiredOrders();

    /**
     * DIMC-03 (dim-consistency B-4): 卖家注销时回收在售商品 — 批量 CAS 下架（orderState 0→3）
     * 并删除对应 ES 索引，防止"卖家注销后商品仍可被下单支付，无人发货等 7 天强制放款"的资损争议面。
     * <p>仅处理在售(orderState=0)：RESERVED(1) 在途预订由 releaseExpiredOrders 超时释放，
     * 不在此触碰（BUG-5 在途支付保护）；SOLD(2)/托管中订单由 autoConfirmEscrow 兜底放款。
     * <p>失败仅 log.error 留人工兜底，绝不向调用方抛出。
     *
     * @param sellerId 注销卖家用户ID
     * @return 实际下架商品数量
     */
    int delistOnSaleItemsForDeletion(String sellerId);

    /**
     * P1: 买家申请退款
     * 前提: escrowState=0(托管中) 才可申请
     * 流程: 设置 escrowState=3(退款申请中), 记录 appealReason/appealTime
     * @param id     商品/订单ID
     * @param userId 买家ID
     * @param reason 退款原因
     */
    void requestRefund(String id, String userId, String reason);

    /**
     * P0(PM-二手): 买家申请退款（带凭证图片）
     * evidenceUrls 为 OSS 图片 URL 列表（≤6张），序列化为 JSON 存 refund_evidence，
     * 管理端仲裁列表/详情透传展示。
     *
     * @param id           商品/订单ID
     * @param userId       买家ID
     * @param reason       退款原因
     * @param evidenceUrls 凭证图片URL（可空）
     */
    void requestRefund(String id, String userId, String reason, java.util.List<String> evidenceUrls);

    /**
     * P0(PM-二手): 买家/卖家申请客服介入（仲裁）
     * 前提: 请求方为交易双方之一 且 escrowState=3(退款申请中)
     * 流程: CAS escrowState 3→4(仲裁中)，追加申请理由到 appealReason，
     *      刷新 appealTime 暂停 3 天自动退款，订阅消息通知对方。
     *
     * @param id     商品/订单ID
     * @param userId 申请人ID（买家或卖家）
     * @param reason 申请介入理由
     */
    void requestArbitration(String id, String userId, String reason);

    /**
     * P1: 卖家同意退款
     * 前提: escrowState=3(退款申请中)
     * 流程: 调用微信原路退款, escrowState 3→2(已退款)
     * @param id     商品/订单ID
     * @param userId 卖家ID
     */
    void approveRefund(String id, String userId);

    /**
     * P1: 卖家拒绝退款
     * 前提: escrowState=3(退款申请中)
     * 流程: escrowState 3→0(恢复托管中), 清空 appealReason
     * @param id     商品/订单ID
     * @param userId 卖家ID
     * @param reason 拒绝原因
     */
    void rejectRefund(String id, String userId, String reason);

    /**
     * P1: 超时自动同意退款
     * 买家申请退款后3天卖家未处理 → 自动同意退款
     * @return 自动退款笔数
     */
    int autoApproveRefund();

    /**
     * P2-9.3: 发货超时自动退款
     * 买家付款(orderState=2, escrowState=0)后 72h 卖家仍未填运单号 → 自动原路退款 + 卖家信用扣分
     * @return 自动退款笔数
     */
    int autoRefundUnshippedOrders();

    /**
     * P1: 收藏/想要商品
     * @param itemId 商品ID
     * @param userId 用户ID
     * @return true=收藏成功, false=取消收藏
     */
    boolean toggleFavorite(String itemId, String userId);

    /**
     * P1: 查询用户是否已收藏某商品
     */
    boolean isFavorited(String itemId, String userId);

    /**
     * P1: 分页查询用户收藏的商品
     */
    Page<Secondhand> pageUserFavorites(int page, int size, String userId);

    /**
     * P0(PM-二手): 统计商品收藏数（DB 事实源实时 count；Redis favcount 仅缓存）
     */
    long countItemFavorites(String itemId);

    /**
     * 记录用户对商品的购买意向（幂等），并返回最新想要人数。
     * 重复请求不会重复计数；本人商品和非在售商品由服务端拒绝。
     */
    long wantItem(String itemId, String userId);

    /**
     * P2: "我想要"人数统计（detail 接口展示用）
     */
    long getWantCount(String itemId);

    // ==================== P2: 评价体系 ====================

    /**
     * P2: 提交交易评价（订单完成后双向评价）
     * @param orderId 订单/商品ID
     * @param userId  评价人ID
     * @param role    评价角色: "buyer"=买家评卖家, "seller"=卖家评买家
     * @param rating  评分 1-5
     * @param comment 评价内容
     */
    void submitReview(String orderId, String userId, String role, int rating, String comment);

    /**
     * P2-9.6: 带交易标签的评价（tags 逗号分隔，最多5个各10字）
     */
    void submitReview(String orderId, String userId, String role, int rating, String comment, String tags);

    /**
     * P2: 查询商品的评价列表
     */
    List<java.util.Map<String, Object>> getItemReviews(String itemId);

    /**
     * P2: 查询用户是否已评价某订单
     */
    boolean hasReviewed(String orderId, String userId);

    // ==================== P2: 卖家信用分 ====================

    /**
     * P2: 获取卖家信用摘要（交易X单·好评率X%·平均评分X）
     * @param sellerId 卖家ID
     * @return 信用摘要 Map
     */
    java.util.Map<String, Object> getSellerCredit(String sellerId);

    // ==================== P2: 举报/拉黑 ====================

    /**
     * P2: 举报二手商品
     * @param itemId  商品ID
     * @param userId  举报人ID
     * @param reason  举报原因
     * @param description 详细描述
     */
    void reportItem(String itemId, String userId, String reason, String description);

    /**
     * P2: 拉黑/取消拉黑用户（复用 BlockRecordService）
     * @param targetId 目标用户ID
     * @param userId   操作人ID
     * @return true=拉黑, false=取消
     */
    boolean toggleBlockUser(String targetId, String userId);

    /**
     * P2: 检查是否已拉黑某用户
     */
    boolean isBlocked(String userId, String targetId);

    // ==================== P2: 一键转卖 ====================

    /**
     * P2: 一键转卖 — 从已发布历史复制预填
     * @param itemId 原商品ID
     * @param userId 操作人ID（必须是原发布者）
     * @return 预填的发布命令
     */
    PublishCommand createResellCommand(String itemId, String userId);

    // ==================== P2: ES搜索 ====================

    /**
     * P2: ES全文搜索二手商品
     * @param keyword 搜索关键词
     * @param schoolId 学校ID (0=全部)
     * @param page 页码
     * @param size 每页数量
     * @return 匹配的商品列表
     */
    List<Secondhand> esSearch(String keyword, int schoolId, int page, int size);

    // ==================== P2: 管理员仲裁 ====================

    /**
     * P2: 管理员强制放款给卖家
     * 前提: escrowState in (0, 3, 4) — 托管中/退款申请中/纠纷中
     * 流程: escrowState → 1(已确认), 打款给卖家
     *
     * @param id         商品ID
     * @param operatorId 操作管理员用户ID（资金定责审计日志用，E2-1修复）
     */
    void adminForceRelease(String id, String operatorId);

    /**
     * P2: 管理员强制退款给买家
     * 前提: escrowState in (0, 3, 4) — 托管中/退款申请中/纠纷中
     * 流程: 调用微信退款, escrowState → 2(已退款)
     *
     * @param id         商品ID
     * @param operatorId 操作管理员用户ID（资金定责审计日志用，E2-1修复）
     */
    void adminForceRefund(String id, String operatorId);

    /**
     * 管理端真删除二手商品（软删 + 清理 ES 索引）
     * 在途担保交易（escrowState in (0,3,4): 托管中/退款申请中/纠纷中）拒绝删除，
     * escrowState 终态（null/1已放款/2已退款）允许删除。
     *
     * @param id         商品ID（不存在或已删除时抛 NOT_FOUND）
     * @param operatorId 操作管理员ID（审计日志用）
     */
    void adminDeleteItem(String id, String operatorId);

    // ==================== P3: 智能定价建议 ====================

    /**
     * P3: 智能定价建议 — 同分类历史成交价中位数
     * @param orderKind 商品分类
     * @param schoolId 学校ID
     * @return {median, min, max, sampleSize} 建议售价区间
     */
    java.util.Map<String, Object> getPriceSuggestion(String orderKind, int schoolId);

    // ==================== P3: 擦亮/重发 ====================

    /**
     * P3: 擦亮商品 — 24h冷却，刷新曝光权重
     * @param itemId 商品ID
     * @param userId 操作人ID（必须是发布者）
     * @return true=擦亮成功, false=冷却中
     */
    boolean bumpItem(String itemId, String userId);

    // ==================== P3: 个性化推荐 ====================

    /**
     * P3: 个性化推荐 — 冷启动：同校+同分类+热度
     * @param userId 用户ID
     * @param schoolId 学校ID
     * @param size 返回数量
     * @return 推荐商品列表
     */
    List<Secondhand> getRecommendations(String userId, int schoolId, int size);

    // ==================== P3: 资金可视化 ====================

    /**
     * P3: 卖家收入明细
     * @param sellerId 卖家ID
     * @param page 页码
     * @param size 每页数量
     * @return 已放款交易列表
     */
    Page<Secondhand> getSellerIncome(String sellerId, int page, int size);

    /**
     * P3: 买家支出明细
     * @param buyerId 买家ID
     * @param page 页码
     * @param size 每页数量
     * @return 已完成交易列表
     */
    Page<Secondhand> getBuyerSpending(String buyerId, int page, int size);

    /**
     * P3: Admin 在途资金监控
     * @return {totalEscrow, escrowCount, totalRefundPending, refundPendingCount}
     */
    java.util.Map<String, Object> getEscrowFundSummary();

    // ==================== P3: 校园鱼塘 ====================

    /**
     * P3: 获取用户所属的鱼塘列表（宿舍楼/学院/社团）
     * 基于用户 schoolId + schoolAreaName 自动匹配
     * @param userId 用户ID
     * @param schoolId 学校ID
     * @return 鱼塘列表
     */
    List<java.util.Map<String, Object>> getFishtanks(String userId, int schoolId);

    /**
     * P3: 获取鱼塘内商品列表
     * @param fishtankId 鱼塘ID
     * @param page 页码
     * @param size 每页数量
     * @return 商品列表
     */
    Page<Secondhand> getFishtankItems(String fishtankId, int page, int size);

    // ==================== P3: 跑腿联动配送 ====================

    /**
     * P3: 为二手交易创建跑腿订单
     * 买家下单后可选"跑腿送达"，复用 errand 域骑手体系
     * @param orderId 二手交易订单ID
     * @param userId 买家ID
     * @param deliveryAddress 配送地址
     * @param deliveryFee 配送费
     * @return 跑腿订单信息
     */
    java.util.Map<String, Object> createDeliveryOrder(String orderId, String userId, String deliveryAddress, java.math.BigDecimal deliveryFee);

    // ==================== P3: 自提点/验货 ====================

    /**
     * P3: 获取校园自提点列表
     * @param schoolId 学校ID
     * @return 自提点列表
     */
    List<java.util.Map<String, Object>> getPickupPoints(int schoolId);

    /**
     * P3: 设置订单自提点
     * @param orderId 订单ID
     * @param pickupPointId 自提点ID
     * @param userId 操作人ID
     */
    void setOrderPickupPoint(String orderId, String pickupPointId, String userId);

    // ==================== P0(PM-二手): 浏览历史/相似推荐/卖家主页 ====================

    /**
     * P0(PM-二手): 记录商品浏览历史（异步，失败不影响主流程）
     * 同一用户重复浏览仅刷新最近浏览时间（UPSERT）。
     */
    void recordViewHistory(String itemId, String userId);

    /**
     * P0(PM-二手): 我的浏览历史（按最近浏览时间倒序，按 user×item 去重）
     */
    Page<Secondhand> pageUserViewHistory(int page, int size, String userId);

    /**
     * P0(PM-二手): 相似推荐 — 同分类+价格带±50% 排除自身 Top N（SQL 实现）
     * @param itemId 当前商品ID
     * @param size   返回数量（1-50，越界收敛）
     */
    List<Secondhand> getSimilarItems(String itemId, int size);

    /**
     * P0(PM-二手): 卖家主页数据 — 用户名片(昵称/头像/注册天数) + 信用聚合
     * （在售数/已售数/好评率/平均评分，复用 getSellerCredit 聚合逻辑）
     */
    java.util.Map<String, Object> getSellerProfile(String sellerId);

    /**
     * P0(PM-二手): 卖家在售商品列表（公开视角，仅 orderState=0）
     */
    Page<Secondhand> pageSellerItems(String sellerId, int page, int size);

    /**
     * 发布命令（P0 扩展: 划线原价 originPrice + 可议价标签 negotiable）
     */
    record PublishCommand(
            String publisherId, Integer schoolId, String orderTitle, String orderContent,
            String orderStartPlace, String orderEndPlace, String orderCode,
            String orderContact, String orderImg, String orderRemark,
            java.math.BigDecimal orderCost, String orderKind, Integer conditionLevel,
            java.time.LocalDateTime orderDeadline,
            java.math.BigDecimal originPrice, Integer negotiable
    ) {
        /** 兼容 14 参旧调用（存量测试/转卖等）: 划线价与议价标签置空 */
        public PublishCommand(
                String publisherId, Integer schoolId, String orderTitle, String orderContent,
                String orderStartPlace, String orderEndPlace, String orderCode,
                String orderContact, String orderImg, String orderRemark,
                java.math.BigDecimal orderCost, String orderKind, Integer conditionLevel,
                java.time.LocalDateTime orderDeadline
        ) {
            this(publisherId, schoolId, orderTitle, orderContent,
                    orderStartPlace, orderEndPlace, orderCode,
                    orderContact, orderImg, orderRemark,
                    orderCost, orderKind, conditionLevel,
                    orderDeadline, null, null);
        }
    }
}
