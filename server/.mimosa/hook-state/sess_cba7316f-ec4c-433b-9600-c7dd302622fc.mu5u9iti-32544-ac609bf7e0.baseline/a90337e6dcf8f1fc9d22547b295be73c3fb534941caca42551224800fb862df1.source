package com.feige.service.domain.errand.service;

import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.baomidou.mybatisplus.extension.service.IService;
import com.feige.service.domain.errand.entity.ErrandOrder;

/**
 * 跑腿订单服务接口
 */
public interface ErrandOrderService extends IService<ErrandOrder> {

    // ===== P1-2: 大厅排序白名单（仅允许以下取值，其他值一律回退最新排序）=====
    String SORT_LATEST = "latest";
    String SORT_PRICE_DESC = "price_desc";
    String SORT_PRICE_ASC = "price_asc";

    /** 发布跑腿订单 */
    ErrandOrder publishErrand(ErrandOrder order);

    /**
     * 获取跑腿大厅列表（兼容旧签名：默认最新排序，无金额区间）
     */
    default Page<ErrandOrder> pageErrandList(int page, int pageSize, int schoolId, String orderKind) {
        return pageErrandList(page, pageSize, schoolId, orderKind, SORT_LATEST, null, null);
    }

    /**
     * P1-2: 获取跑腿大厅列表（支持排序白名单 + 金额区间过滤）
     *
     * @param sort    排序白名单取值：SORT_LATEST / SORT_PRICE_DESC / SORT_PRICE_ASC，
     *                null 或白名单外取值一律回退 SORT_LATEST（禁止把外部字符串拼进 SQL）
     * @param minCost 金额区间下限（含），null 不过滤
     * @param maxCost 金额区间上限（含），null 不过滤；min > max 抛 VALIDATION_ERROR
     */
    Page<ErrandOrder> pageErrandList(int page, int pageSize, int schoolId, String orderKind,
                                     String sort, java.math.BigDecimal minCost, java.math.BigDecimal maxCost);

    /** 获取订单详情 */
    ErrandOrder getErrandDetail(String id);

    /** 接单 */
    void acceptErrand(String id, String userId);

    /** 确认完成 */
    void confirmFinish(String id, String userId);

    /** 取消订单 */
    void cancelErrand(String id, String userId);

    /**
     * V4-R1-1: 管理端取消订单 — APPEALING 显式拒绝（唯一出口是仲裁裁决 arbitrateErrand），
     * 其余可取消状态（PENDING/PAID/ACCEPTED）复用与用户取消相同的退款语义
     * （CAS 置 CANCELLED + 通知骑手 + 已支付且骑手未结算时 afterCommit 原路退款）。
     *
     * @param id         订单ID
     * @param operatorId 操作管理员用户ID（审计日志）
     */
    void adminCancelErrand(String id, String operatorId);

    /** 获取我的订单(发布/接单) */
    Page<ErrandOrder> pageMyErrand(int page, int pageSize, String userId, int role);

    /** 申诉 */
    void appealErrand(String id, String userId, String reason);

    /**
     * P0-6: 申诉仲裁（管理端客服判责）
     *
     * @param orderId    订单ID（必须处于 APPEALING=7 状态）
     * @param refund     true=判取消退款（7→CANCELLED，自动原路退款）；false=判继续履行（7→FINISHED，结算骑手收益）
     * @param operatorId 操作管理员用户ID
     * @param remark     仲裁备注（追加到订单申诉原因字段，供两端展示）
     * @return true=仲裁成功；false=订单不存在或并发状态冲突
     */
    boolean arbitrateErrand(String orderId, boolean refund, String operatorId, String remark);

    /** 内部API: 更新订单状态 (供 Feign 调用) */
    boolean updateErrandStatus(String orderId, Integer status);

    /** 内部API: 分配骑手 (供 Feign 调用) */
    boolean assignRider(String orderId, String riderId);

    // ===== BUG-P2-7: 跑腿订单超时自动取消 =====

    /** 定时取消超时未接单的订单 */
    int cancelExpiredOrders();

    // ===== DIMC-03: 注销用户在途跑腿单清理 =====

    /**
     * DIMC-03 (dim-consistency B-3): 用户注销时清理其名下在途跑腿单，返回处理单数。
     * <ul>
     *   <li>发布者侧 PENDING(0)/PAID(1)：复用 doCancelWithRefund 语义 — CAS 置 CANCELLED
     *       + 通知骑手 + 已支付单原路退款（afterCommit/同步降级，失败由 retryCancelledRefunds 兜底）；</li>
     *   <li>发布者侧 ACCEPTED(2)：骑手已接单，直接取消会让骑手履约白干（新纠纷），
     *       转 APPEALING(7) 平台代管仲裁队列 — APPEALING 是唯一带管理端裁决出口的状态
     *       （arbitrateErrand: 7→5 结算骑手 / 7→10 退款取消）；不走 EXCEPTION(99)，
     *       因其无任何代码出口（VALID_TRANSITIONS 无 99 键且 canCancel=false），只会制造新死局；</li>
     *   <li>骑手侧 ACCEPTED(2)（applicantId=本人）：接单骑手注销，发布者无人履约，
     *       CAS 置 CANCELLED + 原路退款发布者 + 通知发布者。</li>
     * </ul>
     * <p>逐单 try-catch：单笔冲突/异常仅 log.error 留人工兜底，不中断其余订单，绝不向调用方抛出。
     *
     * @param userId 注销用户ID
     * @return 实际处理的在途单数量（取消 + 转仲裁）
     */
    int cleanupInFlightOrdersForDeletion(String userId);

    // ===== BUG-P2-24: 跑腿订单评价系统 =====

    /** 订单评价（1-5星 + 评价标签 + 评价内容；V40 起双向: 发布者评骑手 / 骑手评发布者，方向由评价人身份推断） */
    com.feige.service.domain.errand.entity.ErrandRating rateErrand(String orderId, String raterId, int score, String tags, String content);

    /** 获取订单评价列表 */
    java.util.List<com.feige.service.domain.errand.entity.ErrandRating> getRatingsByOrderId(String orderId);

    // ===== V40: 跑腿取送凭证照片 =====

    /** 凭证类型: 取件凭证 */
    String EVIDENCE_TYPE_PICKUP = "pickup";
    /** 凭证类型: 送达凭证 */
    String EVIDENCE_TYPE_DELIVER = "deliver";

    /**
     * V40: 骑手上传跑腿取送凭证照片（服务端只存 OSS URL）。
     * 校验: type 白名单(pickup/deliver) / 仅本单骑手(applicantId) / URL 必须 https 且 ≤512 字符 /
     * 状态白名单（ACCEPTED 或 FINISHED，即接单后至完成后均可补传；CAS 防订单终态后被改写）。
     *
     * @param orderId 订单ID
     * @param userId  当前用户ID（必须是该订单的接单骑手）
     * @param type    凭证类型: EVIDENCE_TYPE_PICKUP / EVIDENCE_TYPE_DELIVER
     * @param photoUrl OSS 图片 URL（https，≤512）
     */
    void uploadEvidence(String orderId, String userId, String type, String photoUrl);
}
