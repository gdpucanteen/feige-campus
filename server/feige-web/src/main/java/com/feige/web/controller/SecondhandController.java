package com.feige.web.controller;

import com.feige.common.exception.BusinessException;
import com.feige.common.result.CommonResult;
import com.feige.common.result.ErrorCode;
import com.feige.common.result.PageResult;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.feige.service.domain.trade.entity.Secondhand;
import com.feige.service.domain.trade.service.SecondhandService;
import com.feige.web.security.RateLimit;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import com.feige.web.util.RequestAttributes;
import jakarta.validation.Valid;
import java.math.BigDecimal;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import lombok.Data;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.*;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Objects;

/**
 * 二手交易控制器 — 对齐旧系统 SecondHandController
 * 路径: /v1/secondhand
 *
 * Bug Fix: 完全重写PublishRequest和API参数以适配 bbs_second_hand_order 表结构
 * P0修复: 新增 confirm(确认收货)、purchased(买家订单) 端点；detail/updateStatus 加限流；联系方式脱敏
 */
@RestController
@RequestMapping("/v1/secondhand")
@RequiredArgsConstructor
@Tag(name = "二手交易", description = "二手订单CRUD/搜索/状态管理")
public class SecondhandController {

    private final SecondhandService secondhandService;

    /**
     * DIM-A1: 分页参数契约 — pageSize 为标准参数名（与全仓 page/pageSize 惯例对齐），
     * size 为二手域历史兼容别名（旧客户端仍在传）。两者皆可传；同时传入时 pageSize 优先。
     */
    static int resolvePageSize(Integer pageSize, int size) {
        return pageSize != null ? pageSize : size;
    }

    @Operation(summary = "二手订单列表")
    @GetMapping
    public CommonResult<PageResult<Secondhand>> list(
            @RequestParam(defaultValue = "1") int page,
            @RequestParam(defaultValue = "10") int size,
            @RequestParam(required = false) Integer pageSize,
            @RequestParam(required = false) Integer schoolId,
            @RequestParam(required = false) String keyword,
            @RequestParam(required = false) String orderKind,
            @RequestParam(defaultValue = "latest") String sort,
            @RequestParam(required = false) BigDecimal minPrice,
            @RequestParam(required = false) BigDecimal maxPrice,
            @RequestParam(required = false) Integer conditionLevel,
            HttpServletRequest request
    ) {
        int effectiveSize = resolvePageSize(pageSize, size);
        // BUG-006/DATA-001: schoolId 从 JWT 获取，防止 NPE 和跨校访问
        Object schoolIdObj = request.getAttribute("schoolId");
        if (schoolIdObj != null) {
            Integer currentSchoolId = RequestAttributes.schoolIdInt(schoolIdObj);
            if (currentSchoolId != null) schoolId = currentSchoolId;
        }
        var p = secondhandService.pageSecondhandWithPrice(page, effectiveSize, schoolId, keyword, orderKind, sort, minPrice, maxPrice, conditionLevel);
        return CommonResult.ok(PageResult.from(p));
    }

    @Operation(summary = "二手订单详情")
    @GetMapping("/{id}")
    @RateLimit(key = "user", limit = RateLimit.RELAXED_LIMIT, window = RateLimit.RELAXED_WINDOW, name = "secondhand-detail")
    public CommonResult<Secondhand> detail(@PathVariable String id, HttpServletRequest request) {
        String userId = (String) request.getAttribute("userId");
        // H-4修复: 使用用户维度去重的浏览量计数
        secondhandService.incrementViewCount(id, userId);
        // P0(PM-二手): 浏览历史落库（服务端 @Async 异步 UPSERT，失败不影响主流程）
        secondhandService.recordViewHistory(id, userId);
        Secondhand item = secondhandService.getSecondhandDetail(id);
        // H-1修复: 联系方式脱敏 — 仅交易相关方（买家/卖家）可见完整联系方式
        boolean isSeller = Objects.equals(item.getPublisherId(), userId);
        boolean isBuyer = Objects.equals(item.getApplicantId(), userId);
        if (!isSeller && !isBuyer) {
            item.setOrderContact(null);
        }
        // P2-9.1: 低信用先审后发 —— 待审核(orderState=4)商品仅发布者可见，他人视为不存在
        // （admin 审核走后台列表，不经本端点）
        if (item.getOrderState() != null && item.getOrderState() == 4 && !isSeller) {
            throw new BusinessException(ErrorCode.NOT_FOUND, "商品不存在或审核中");
        }
        // P2: 想要人数（瞬态填充，供详情页"想要 N"展示）
        item.setWantCount(secondhandService.getWantCount(id));
        return CommonResult.ok(item);
    }

    /** 审计合规修复(实名制): 交易发布要求已绑定手机号(required=false 保持既有构造器兼容) */
    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private com.feige.service.domain.user.service.UserService userService;

    @Operation(summary = "发布二手订单")
    @PostMapping
    @RateLimit(key = "user", limit = 10, window = 60, name = "secondhand-publish")
    public CommonResult<Secondhand> publish(@Valid @RequestBody PublishRequest req, HttpServletRequest request) {
        String userId = (String) request.getAttribute("userId");
        // 审计合规修复(实名制): 交易发布前要求已绑定手机号(网络实名"后台实名"底线)
        if (userService != null && !userService.hasBoundPhone(userId)) {
            throw new com.feige.common.exception.BusinessException(com.feige.common.result.ErrorCode.FORBIDDEN,
                    "发布闲置前请先绑定手机号");
        }
        // H-2修复: schoolId 必须从 JWT 获取，JWT 无 schoolId 时直接拒绝（不回退到客户端值）
        Object schoolIdObj = request.getAttribute("schoolId");
        if (schoolIdObj == null) {
            throw new com.feige.common.exception.BusinessException(ErrorCode.VALIDATION_ERROR, "无法获取学校信息，请重新登录");
        }
        Integer schoolId = RequestAttributes.schoolIdInt(schoolIdObj);
        if (schoolId == null || schoolId <= 0) {
            // DIM-B2修复: 原 GBK/UTF-8 mojibake 文案恢复为正确中文（与上方 schoolId 缺失分支同义）
            throw new com.feige.common.exception.BusinessException(ErrorCode.VALIDATION_ERROR, "无法获取学校信息，请重新登录");
        }
        var cmd = new SecondhandService.PublishCommand(
                userId, schoolId, req.getOrderTitle(), req.getOrderContent(),
                req.getOrderStartPlace(), req.getOrderEndPlace(), req.getOrderCode(),
                req.getOrderContact(), req.getOrderImg(), req.getOrderRemark(),
                req.getOrderCost(), req.getOrderKind(), req.getConditionLevel(), req.getOrderDeadline(),
                req.getOriginPrice(), req.getNegotiable()
        );
        return CommonResult.ok(secondhandService.publishSecondhand(cmd), "发布成功");
    }

    @Operation(summary = "更新订单状态")
    @PutMapping("/{id}/status")
    @RateLimit(key = "user", limit = RateLimit.MODERATE_LIMIT, window = RateLimit.MODERATE_WINDOW, name = "secondhand-update-status")
    public CommonResult<Void> updateStatus(
            @PathVariable String id,
            @RequestParam int status,
            HttpServletRequest request
    ) {
        String userId = (String) request.getAttribute("userId");
        secondhandService.updateStatus(id, status, userId);
        return CommonResult.ok();
    }

    /**
     * PM-secondhand P0: 卖家降价 — 金额服务端校验（>0、scale≤2），仅本人在售商品可改
     */
    @Operation(summary = "卖家降价")
    @PutMapping("/{id}/price")
    @RateLimit(key = "user", limit = RateLimit.MODERATE_LIMIT, window = RateLimit.MODERATE_WINDOW, name = "secondhand-update-price")
    public CommonResult<Void> updatePrice(
            @PathVariable String id,
            @org.springframework.web.bind.annotation.RequestBody UpdatePriceRequest body,
            HttpServletRequest request
    ) {
        String userId = (String) request.getAttribute("userId");
        if (body == null || body.orderCost() == null) {
            throw new com.feige.common.exception.BusinessException(ErrorCode.VALIDATION_ERROR, "请填写新价格");
        }
        secondhandService.updatePrice(id, body.orderCost(), userId);
        return CommonResult.ok(null, "改价成功");
    }

    /** 降价请求体 */
    public record UpdatePriceRequest(BigDecimal orderCost) {}

    /**
     * PM-secondhand P1: 卖家填写发货单号 — 仅卖家本人、escrowState=0(已付款待发货)可操作，
     * 写入 delivery_no 并置 delivered_time；详情/订单列表透出两字段供买家查看物流单号。
     */
    @Operation(summary = "卖家填写发货单号")
    @PutMapping("/{id}/delivery")
    @RateLimit(key = "user", limit = RateLimit.MODERATE_LIMIT, window = RateLimit.MODERATE_WINDOW, name = "secondhand-delivery")
    public CommonResult<Void> markDelivered(
            @PathVariable String id,
            @org.springframework.web.bind.annotation.RequestBody DeliveryRequest body,
            HttpServletRequest request
    ) {
        String userId = (String) request.getAttribute("userId");
        if (userId == null) {
            throw new com.feige.common.exception.BusinessException(ErrorCode.UNAUTHORIZED);
        }
        if (body == null || body.deliveryNo() == null || body.deliveryNo().isBlank()) {
            throw new com.feige.common.exception.BusinessException(ErrorCode.VALIDATION_ERROR, "请填写运单号");
        }
        secondhandService.markDelivered(id, body.deliveryNo(), userId);
        return CommonResult.ok(null, "已标记发货");
    }

    /** 发货单号请求体 */
    public record DeliveryRequest(String deliveryNo) {}

    /**
     * P0-1修复: 买家确认收货 — 暴露 confirmReceipt 端点
     * 触发担保交易打款给卖家（CAS + 补偿表）
     */
    @Operation(summary = "确认收货")
    @PutMapping("/{id}/confirm")
    @RateLimit(key = "user", limit = RateLimit.MODERATE_LIMIT, window = RateLimit.MODERATE_WINDOW, name = "secondhand-confirm")
    public CommonResult<Void> confirmReceipt(@PathVariable String id, HttpServletRequest request) {
        String userId = (String) request.getAttribute("userId");
        if (userId == null) {
            throw new com.feige.common.exception.BusinessException(ErrorCode.UNAUTHORIZED);
        }
        secondhandService.confirmReceipt(id, userId);
        return CommonResult.ok(null, "确认收货成功");
    }

    /**
     * T3.6: 二手商品下单（创建订单）
     * 入参仅 itemId，金额服务端取 Secondhand.orderCost，与 P1-T1.1 支付契约一致。
     * 下单后 orderState=1(待支付)，支付成功后由支付回调置 escrowState=0。
     */
    @Operation(summary = "二手商品下单")
    @PostMapping("/order")
    @RateLimit(key = "user", limit = 5, window = 60, name = "secondhand-order")
    public CommonResult<Secondhand> createOrder(@Valid @RequestBody CreateOrderRequest req, HttpServletRequest request) {
        String userId = (String) request.getAttribute("userId");
        if (userId == null) {
            throw new com.feige.common.exception.BusinessException(ErrorCode.UNAUTHORIZED);
        }
        Secondhand order = secondhandService.createOrder(req.getItemId(), userId);
        return CommonResult.ok(order, "下单成功");
    }

    @Operation(summary = "我的二手订单（卖家视角：我发布的）")
    @GetMapping("/my")
    public CommonResult<PageResult<Secondhand>> mySecondhand(
            @RequestParam(defaultValue = "1") int page,
            @RequestParam(defaultValue = "10") int size,
            @RequestParam(required = false) Integer pageSize,
            @RequestParam(defaultValue = "-1") int status,
            HttpServletRequest request
    ) {
        String userId = (String) request.getAttribute("userId");
        var p = secondhandService.pageUserSecondhand(page, resolvePageSize(pageSize, size), userId, status);
        return CommonResult.ok(PageResult.from(p));
    }

    /**
     * P0-4修复: 买家视角 — 我买到的订单（按 applicantId 查询）
     * V3-R2-4修复: 补 escrowState 查询参数（逗号分隔，如 "0" / "1" / "2,3,4"），
     * 订单中心三个担保 tab 的过滤下沉服务端，消除客户端二次过滤与分页的冲突
     */
    @Operation(summary = "我买到的二手订单（买家视角）")
    @GetMapping("/purchased")
    public CommonResult<PageResult<Secondhand>> myPurchased(
            @RequestParam(defaultValue = "1") int page,
            @RequestParam(defaultValue = "10") int size,
            @RequestParam(required = false) Integer pageSize,
            @RequestParam(defaultValue = "-1") int status,
            @RequestParam(required = false) String escrowState,
            HttpServletRequest request
    ) {
        String userId = (String) request.getAttribute("userId");
        var p = secondhandService.pagePurchasedSecondhand(page, resolvePageSize(pageSize, size), userId, status, parseEscrowStates(escrowState));
        return CommonResult.ok(PageResult.from(p));
    }

    /** 解析逗号分隔的 escrowState（如 "2,3,4"）；空串/缺省返回 null 表示不过滤 */
    private static java.util.List<Integer> parseEscrowStates(String escrowState) {
        if (escrowState == null || escrowState.isBlank()) {
            return null;
        }
        try {
            return java.util.Arrays.stream(escrowState.split(","))
                    .map(String::trim)
                    .filter(s -> !s.isEmpty())
                    .map(Integer::valueOf)
                    .toList();
        } catch (NumberFormatException e) {
            throw new com.feige.common.exception.BusinessException(ErrorCode.VALIDATION_ERROR, "escrowState 参数非法");
        }
    }

    @Operation(summary = "获取订单类型列表")
    @GetMapping("/categories")
    public CommonResult<List<CategoryVO>> categories() {
        return CommonResult.ok(List.of(
                new CategoryVO("数码电子", "📱"),
                new CategoryVO("图书教材", "📚"),
                new CategoryVO("服装鞋帽", "👕"),
                new CategoryVO("生活用品", "🛋️"),
                new CategoryVO("运动健身", "⚽"),
                new CategoryVO("其他", "📦"),
                new CategoryVO("免费送", "🎁")
        ));
    }

    // ==================== P1: 退款状态机 ====================

    /**
     * P1: 买家申请退款
     */
    @Operation(summary = "申请退款")
    @PutMapping("/{id}/refund/request")
    @RateLimit(key = "user", limit = RateLimit.MODERATE_LIMIT, window = RateLimit.MODERATE_WINDOW, name = "secondhand-refund-request")
    public CommonResult<Void> requestRefund(
            @PathVariable String id,
            @Valid @RequestBody RefundRequestDTO req,
            HttpServletRequest request) {
        String userId = (String) request.getAttribute("userId");
        if (userId == null) {
            throw new com.feige.common.exception.BusinessException(ErrorCode.UNAUTHORIZED);
        }
        // P0(PM-二手): 凭证图片随退款申请落库（≤6张，服务端校验）
        secondhandService.requestRefund(id, userId, req.getReason(), req.getEvidenceUrls());
        return CommonResult.ok(null, "退款申请已提交");
    }

    /**
     * P1: 卖家同意退款
     */
    @Operation(summary = "同意退款")
    @PutMapping("/{id}/refund/approve")
    @RateLimit(key = "user", limit = RateLimit.MODERATE_LIMIT, window = RateLimit.MODERATE_WINDOW, name = "secondhand-refund-approve")
    public CommonResult<Void> approveRefund(@PathVariable String id, HttpServletRequest request) {
        String userId = (String) request.getAttribute("userId");
        if (userId == null) {
            throw new com.feige.common.exception.BusinessException(ErrorCode.UNAUTHORIZED);
        }
        secondhandService.approveRefund(id, userId);
        return CommonResult.ok(null, "退款已同意");
    }

    /**
     * P1: 卖家拒绝退款
     */
    @Operation(summary = "拒绝退款")
    @PutMapping("/{id}/refund/reject")
    @RateLimit(key = "user", limit = RateLimit.MODERATE_LIMIT, window = RateLimit.MODERATE_WINDOW, name = "secondhand-refund-reject")
    public CommonResult<Void> rejectRefund(
            @PathVariable String id,
            @Valid @RequestBody RefundRequestDTO req,
            HttpServletRequest request) {
        String userId = (String) request.getAttribute("userId");
        if (userId == null) {
            throw new com.feige.common.exception.BusinessException(ErrorCode.UNAUTHORIZED);
        }
        secondhandService.rejectRefund(id, userId, req.getReason());
        return CommonResult.ok(null, "退款已拒绝");
    }

    /**
     * P0(PM-二手) P0-9: 买家/卖家申请客服介入（仲裁）
     * 前提: 交易双方之一 且 escrowState=3(退款申请中)，CAS 3→4(仲裁中)。
     * 仲裁期间 3 天自动退款暂停，由管理端仲裁工作台定责（强制放款/强制退款）。
     */
    @Operation(summary = "申请客服介入（仲裁）", description = "交易双方在退款申请中(escrowState=3)可申请，CAS 3→4 仲裁中")
    @PutMapping("/{id}/refund/arbitrate")
    @RateLimit(key = "user", limit = RateLimit.MODERATE_LIMIT, window = RateLimit.MODERATE_WINDOW, name = "secondhand-arbitrate")
    public CommonResult<Void> requestArbitration(
            @PathVariable String id,
            @Valid @RequestBody ArbitrateRequest req,
            HttpServletRequest request) {
        String userId = (String) request.getAttribute("userId");
        if (userId == null) {
            throw new com.feige.common.exception.BusinessException(ErrorCode.UNAUTHORIZED);
        }
        secondhandService.requestArbitration(id, userId, req.getReason());
        return CommonResult.ok(null, "已提交客服介入申请，平台将尽快仲裁");
    }

    // ==================== P1: 收藏/想要 ====================

    /**
     * 记录“我想要”意向。关系按用户和商品唯一约束幂等，重复点击只返回当前计数。
     */
    @Operation(summary = "我想要商品")
    @PostMapping("/{id}/want")
    @RateLimit(key = "user", limit = 20, window = 60, name = "secondhand-want")
    public CommonResult<java.util.Map<String, Long>> want(@PathVariable String id, HttpServletRequest request) {
        String userId = (String) request.getAttribute("userId");
        if (userId == null) {
            throw new com.feige.common.exception.BusinessException(ErrorCode.UNAUTHORIZED);
        }
        long count = secondhandService.wantItem(id, userId);
        return CommonResult.ok(java.util.Map.of("wantCount", count));
    }

    /**
     * P1: 收藏/取消收藏商品
     */
    @Operation(summary = "收藏/取消收藏")
    @PostMapping("/{id}/favorite")
    @RateLimit(key = "user", limit = 20, window = 60, name = "secondhand-favorite")
    public CommonResult<Boolean> toggleFavorite(@PathVariable String id, HttpServletRequest request) {
        String userId = (String) request.getAttribute("userId");
        if (userId == null) {
            throw new com.feige.common.exception.BusinessException(ErrorCode.UNAUTHORIZED);
        }
        boolean favorited = secondhandService.toggleFavorite(id, userId);
        return CommonResult.ok(favorited, favorited ? "已收藏" : "已取消收藏");
    }

    /**
     * P1: 检查是否已收藏
     */
    @Operation(summary = "检查收藏状态")
    @GetMapping("/{id}/favorite")
    public CommonResult<Boolean> checkFavorite(@PathVariable String id, HttpServletRequest request) {
        String userId = (String) request.getAttribute("userId");
        if (userId == null) {
            return CommonResult.ok(false);
        }
        return CommonResult.ok(secondhandService.isFavorited(id, userId));
    }

    /**
     * P1: 我的收藏列表
     */
    @Operation(summary = "我的收藏")
    @GetMapping("/favorites")
    public CommonResult<PageResult<Secondhand>> myFavorites(
            @RequestParam(defaultValue = "1") int page,
            @RequestParam(defaultValue = "10") int size,
            @RequestParam(required = false) Integer pageSize,
            HttpServletRequest request
    ) {
        String userId = (String) request.getAttribute("userId");
        var p = secondhandService.pageUserFavorites(page, resolvePageSize(pageSize, size), userId);
        return CommonResult.ok(PageResult.from(p));
    }

    /**
     * P0(PM-二手): 商品收藏数（DB 事实源实时 count）
     */
    @Operation(summary = "商品收藏数")
    @GetMapping("/{id}/favorite/count")
    public CommonResult<Long> favoriteCount(@PathVariable String id) {
        return CommonResult.ok(secondhandService.countItemFavorites(id));
    }

    // ==================== P0(PM-二手): 浏览历史/相似推荐/卖家主页 ====================

    /**
     * P0(PM-二手): 我的浏览历史（按最近浏览时间倒序，user×item 去重）
     */
    @Operation(summary = "我的浏览历史")
    @GetMapping("/history")
    public CommonResult<PageResult<Secondhand>> myViewHistory(
            @RequestParam(defaultValue = "1") int page,
            @RequestParam(defaultValue = "10") int size,
            @RequestParam(required = false) Integer pageSize,
            HttpServletRequest request
    ) {
        String userId = (String) request.getAttribute("userId");
        if (userId == null) {
            throw new com.feige.common.exception.BusinessException(ErrorCode.UNAUTHORIZED);
        }
        var p = secondhandService.pageUserViewHistory(page, resolvePageSize(pageSize, size), userId);
        return CommonResult.ok(PageResult.from(p));
    }

    /**
     * P0(PM-二手): 相似推荐 — 同分类+价格带±50% 排除自身 Top N
     */
    @Operation(summary = "相似推荐（看了又看）")
    @GetMapping("/{id}/similar")
    public CommonResult<List<Secondhand>> similarItems(
            @PathVariable String id,
            @RequestParam(defaultValue = "6") int size,
            @RequestParam(required = false) Integer pageSize
    ) {
        return CommonResult.ok(secondhandService.getSimilarItems(id, resolvePageSize(pageSize, size)));
    }

    /**
     * P0(PM-二手): 卖家主页数据 — 用户名片 + 在售/已售计数 + 信用聚合
     */
    @Operation(summary = "卖家主页数据")
    @GetMapping("/seller/{sellerId}/profile")
    public CommonResult<java.util.Map<String, Object>> sellerProfile(@PathVariable String sellerId) {
        return CommonResult.ok(secondhandService.getSellerProfile(sellerId));
    }

    /**
     * P0(PM-二手): 卖家在售商品列表（公开视角，仅 orderState=0）
     */
    @Operation(summary = "卖家在售商品列表")
    @GetMapping("/seller/{sellerId}/items")
    public CommonResult<PageResult<Secondhand>> sellerItems(
            @PathVariable String sellerId,
            @RequestParam(defaultValue = "1") int page,
            @RequestParam(defaultValue = "10") int size,
            @RequestParam(required = false) Integer pageSize
    ) {
        var p = secondhandService.pageSellerItems(sellerId, page, resolvePageSize(pageSize, size));
        return CommonResult.ok(PageResult.from(p));
    }

    // ========== DTO ==========
    @Data
    public static class PublishRequest {
        @NotBlank private String orderTitle;
        private String orderContent;
        private String orderStartPlace;
        private String orderEndPlace;
        private String orderCode;
        private String orderContact;
        private String orderImg;
        private String orderRemark;
        @NotNull private BigDecimal orderCost;
        /** P0(PM-二手): 划线原价（可选，展示用） */
        private BigDecimal originPrice;
        /** P0(PM-二手): 可议价标签 0=否 1=可小刀（可空视为0） */
        private Integer negotiable;
        private String orderKind;
        /** P1: 成色 0=全新 1=几乎全新 2=轻微使用痕迹 3=明显使用痕迹 */
        private Integer conditionLevel;
        private Integer schoolId; // H-2: schoolId 从JWT获取，此字段仅兼容保留
        private LocalDateTime orderDeadline;
    }

    public record CategoryVO(String name, String icon) {}

    /**
     * T3.6: 下单请求 DTO — 仅接受 itemId，金额由服务端控制
     */
    @Data
    public static class CreateOrderRequest {
        @NotBlank(message = "商品ID不能为空")
        private String itemId;
    }

    // ==================== P3: 校园鱼塘/配送/自提 ====================

    @Operation(summary = "P3: 获取鱼塘列表")
    @GetMapping("/fishtanks")
    public CommonResult<List<java.util.Map<String, Object>>> getFishtanks(
            HttpServletRequest request
    ) {
        String userId = (String) request.getAttribute("userId");
        // SEC修复: schoolId 从 JWT 获取，防止跨校数据访问
        Object schoolIdObj = request.getAttribute("schoolId");
        int schoolId = RequestAttributes.schoolIdOrZero(schoolIdObj);
        return CommonResult.ok(secondhandService.getFishtanks(userId, schoolId));
    }

    @Operation(summary = "P3: 鱼塘内商品列表")
    @GetMapping("/fishtanks/{fishtankId}/items")
    public CommonResult<PageResult<Secondhand>> getFishtankItems(
            @PathVariable String fishtankId,
            @RequestParam(defaultValue = "1") int page,
            @RequestParam(defaultValue = "10") int size,
            @RequestParam(required = false) Integer pageSize
    ) {
        Page<Secondhand> p = secondhandService.getFishtankItems(fishtankId, page, resolvePageSize(pageSize, size));
        return CommonResult.ok(PageResult.from(p));
    }

    @Operation(summary = "P3: 创建跑腿配送订单")
    @PostMapping("/{id}/delivery")
    public CommonResult<java.util.Map<String, Object>> createDelivery(
            @PathVariable String id,
            @Valid @RequestBody DeliveryDTO dto,
            HttpServletRequest request
    ) {
        String userId = (String) request.getAttribute("userId");
        return CommonResult.ok(secondhandService.createDeliveryOrder(id, userId, dto.getDeliveryAddress(), dto.getDeliveryFee()));
    }

    @Operation(summary = "P3: 获取自提点列表")
    @GetMapping("/pickup-points")
    public CommonResult<List<java.util.Map<String, Object>>> getPickupPoints(
            HttpServletRequest request
    ) {
        // SEC修复: schoolId 从 JWT 获取，防止跨校数据访问
        Object schoolIdObj = request.getAttribute("schoolId");
        int schoolId = RequestAttributes.schoolIdOrZero(schoolIdObj);
        return CommonResult.ok(secondhandService.getPickupPoints(schoolId));
    }

    @Operation(summary = "P3: 设置订单自提点")
    @PutMapping("/{id}/pickup-point")
    public CommonResult<Void> setPickupPoint(
            @PathVariable String id,
            @RequestParam String pickupPointId,
            HttpServletRequest request
    ) {
        String userId = (String) request.getAttribute("userId");
        secondhandService.setOrderPickupPoint(id, pickupPointId, userId);
        return CommonResult.ok(null, "自提点已设置");
    }

    // ==================== P3: 智能定价/擦亮/推荐/资金 ====================

    @Operation(summary = "P3: 智能定价建议")
    @GetMapping("/price-suggestion")
    public CommonResult<java.util.Map<String, Object>> getPriceSuggestion(
            @RequestParam(required = false) String orderKind,
            HttpServletRequest request
    ) {
        // SEC修复: schoolId 从 JWT 获取，防止跨校数据访问
        Object schoolIdObj = request.getAttribute("schoolId");
        int schoolId = RequestAttributes.schoolIdOrZero(schoolIdObj);
        return CommonResult.ok(secondhandService.getPriceSuggestion(orderKind, schoolId));
    }

    @Operation(summary = "P3: 擦亮商品（24h冷却）")
    @PutMapping("/{id}/bump")
    public CommonResult<Boolean> bumpItem(@PathVariable String id, HttpServletRequest request) {
        String userId = (String) request.getAttribute("userId");
        boolean success = secondhandService.bumpItem(id, userId);
        if (!success) {
            return CommonResult.ok(false, "擦亮冷却中（每24小时一次）");
        }
        return CommonResult.ok(true, "擦亮成功");
    }

    @Operation(summary = "P3: 个性化推荐")
    @GetMapping("/recommend")
    public CommonResult<List<Secondhand>> getRecommendations(
            @RequestParam(defaultValue = "10") int size,
            @RequestParam(required = false) Integer pageSize,
            HttpServletRequest request
    ) {
        String userId = (String) request.getAttribute("userId");
        // SEC修复: schoolId 从 JWT 获取，防止跨校数据访问
        Object schoolIdObj = request.getAttribute("schoolId");
        int schoolId = RequestAttributes.schoolIdOrZero(schoolIdObj);
        return CommonResult.ok(secondhandService.getRecommendations(userId, schoolId, resolvePageSize(pageSize, size)));
    }

    @Operation(summary = "P3: 卖家收入明细")
    @GetMapping("/income")
    public CommonResult<PageResult<Secondhand>> getSellerIncome(
            @RequestParam(defaultValue = "1") int page,
            @RequestParam(defaultValue = "10") int size,
            @RequestParam(required = false) Integer pageSize,
            HttpServletRequest request
    ) {
        String userId = (String) request.getAttribute("userId");
        Page<Secondhand> p = secondhandService.getSellerIncome(userId, page, resolvePageSize(pageSize, size));
        return CommonResult.ok(PageResult.from(p));
    }

    @Operation(summary = "P3: 买家支出明细")
    @GetMapping("/spending")
    public CommonResult<PageResult<Secondhand>> getBuyerSpending(
            @RequestParam(defaultValue = "1") int page,
            @RequestParam(defaultValue = "10") int size,
            @RequestParam(required = false) Integer pageSize,
            HttpServletRequest request
    ) {
        String userId = (String) request.getAttribute("userId");
        Page<Secondhand> p = secondhandService.getBuyerSpending(userId, page, resolvePageSize(pageSize, size));
        return CommonResult.ok(PageResult.from(p));
    }

    // ==================== P2: ES搜索 ====================

    @Operation(summary = "P2: ES全文搜索二手商品")
    @GetMapping("/search")
    public CommonResult<List<Secondhand>> esSearch(
            @RequestParam String keyword,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "10") int size,
            @RequestParam(required = false) Integer pageSize,
            HttpServletRequest request
    ) {
        // SEC修复: schoolId 从 JWT 获取，防止跨校数据访问
        Object schoolIdObj = request.getAttribute("schoolId");
        int schoolId = RequestAttributes.schoolIdOrZero(schoolIdObj);
        return CommonResult.ok(secondhandService.esSearch(keyword, schoolId, page, resolvePageSize(pageSize, size)));
    }

    // ==================== P2: 评价体系 ====================

    @Operation(summary = "P2: 提交交易评价")
    @PostMapping("/{id}/review")
    public CommonResult<Void> submitReview(
            @PathVariable String id,
            @Valid @RequestBody ReviewDTO dto,
            HttpServletRequest request) {
        String userId = (String) request.getAttribute("userId");
        secondhandService.submitReview(id, userId, dto.getRole(), dto.getRating(), dto.getComment(), dto.getTags());
        return CommonResult.ok(null);
    }
    @Operation(summary = "P2: 获取商品评价列表")
    @GetMapping("/{id}/reviews")
    public CommonResult<List<java.util.Map<String, Object>>> getItemReviews(@PathVariable String id) {
        return CommonResult.ok(secondhandService.getItemReviews(id));
    }

    @Operation(summary = "P2: 查询是否已评价")
    @GetMapping("/{id}/reviewed")
    public CommonResult<Boolean> hasReviewed(@PathVariable String id, HttpServletRequest request) {
        String userId = (String) request.getAttribute("userId");
        return CommonResult.ok(secondhandService.hasReviewed(id, userId));
    }

    // ==================== P2: 卖家信用分 ====================

    @Operation(summary = "P2: 获取卖家信用摘要")
    @GetMapping("/credit/{sellerId}")
    public CommonResult<java.util.Map<String, Object>> getSellerCredit(@PathVariable String sellerId) {
        return CommonResult.ok(secondhandService.getSellerCredit(sellerId));
    }

    // ==================== P2: 举报/拉黑 ====================

    @Operation(summary = "P2: 举报二手商品")
    @PostMapping("/{id}/report")
    @com.feige.web.security.RateLimit(key = "user", limit = 5, window = 3600, name = "secondhand-report")
    public CommonResult<Void> reportItem(
            @PathVariable String id,
            @Valid @RequestBody ReportDTO dto,
            HttpServletRequest request) {
        String userId = (String) request.getAttribute("userId");
        secondhandService.reportItem(id, userId, dto.getReason(), dto.getDescription());
        return CommonResult.ok(null);
    }

    @Operation(summary = "P2: 拉黑/取消拉黑用户")
    @PostMapping("/block/{targetId}")
    public CommonResult<Boolean> toggleBlock(@PathVariable String targetId, HttpServletRequest request) {
        String userId = (String) request.getAttribute("userId");
        return CommonResult.ok(secondhandService.toggleBlockUser(targetId, userId));
    }

    @Operation(summary = "P2: 检查是否已拉黑")
    @GetMapping("/block/check/{targetId}")
    public CommonResult<Boolean> isBlocked(@PathVariable String targetId, HttpServletRequest request) {
        String userId = (String) request.getAttribute("userId");
        return CommonResult.ok(secondhandService.isBlocked(userId, targetId));
    }

    // ==================== P2: 一键转卖 ====================

    @Operation(summary = "P2: 一键转卖（预填发布信息）")
    @GetMapping("/{id}/resell")
    public CommonResult<com.feige.service.domain.trade.service.SecondhandService.PublishCommand> createResell(
            @PathVariable String id, HttpServletRequest request) {
        String userId = (String) request.getAttribute("userId");
        return CommonResult.ok(secondhandService.createResellCommand(id, userId));
    }

    /**
     * P1: 退款请求 DTO
     * P0(PM-二手): 增加 evidenceUrls 凭证图片（≤6张 OSS URL），管理端仲裁列表透传展示
     */
    @Data
    public static class RefundRequestDTO {
        @NotBlank(message = "原因不能为空")
        private String reason;
        /** P0(PM-二手): 退款凭证图片URL（≤6张，可空） */
        private java.util.List<String> evidenceUrls;
    }

    /**
     * P0(PM-二手): 申请客服介入 DTO
     */
    @Data
    public static class ArbitrateRequest {
        @NotBlank(message = "申请理由不能为空")
        private String reason;
    }

    /**
     * P2: 评价 DTO
     */
    @Data
    public static class ReviewDTO {
        /** C表#14修复: 角色白名单 — 防止角色伪造影响评价归属逻辑 */
        @NotBlank(message = "角色不能为空")
        @jakarta.validation.constraints.Pattern(regexp = "buyer|seller", message = "角色仅允许 buyer 或 seller")
        private String role; // buyer / seller
        @NotNull(message = "评分不能为空")
        @jakarta.validation.constraints.Min(value = 1, message = "评分范围1-5星")
        @jakarta.validation.constraints.Max(value = 5, message = "评分范围1-5星")
        private Integer rating; // 1-5
        @jakarta.validation.constraints.Size(max = 500, message = "评价内容不能超过500字")
        private String comment;
        /** P2-9.6: 交易标签（选填，逗号分隔，如：出货快,描述相符；最多5个各10字） */
        @jakarta.validation.constraints.Size(max = 100, message = "标签过长")
        private String tags;
    }

    /**
     * P2: 举报 DTO
     */
    @Data
    public static class ReportDTO {
        @NotBlank(message = "举报原因不能为空")
        private String reason;
        private String description;
    }

    /**
     * P3: 配送订单 DTO
     */
    @Data
    public static class DeliveryDTO {
        @NotBlank(message = "配送地址不能为空")
        private String deliveryAddress;
        @NotNull(message = "配送费不能为空")
        private java.math.BigDecimal deliveryFee;
    }
}
