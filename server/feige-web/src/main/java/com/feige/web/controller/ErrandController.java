package com.feige.web.controller;

import com.feige.common.result.CommonResult;
import com.feige.common.result.PageResult;
import com.feige.service.domain.errand.entity.ErrandOrder;
import com.feige.service.domain.errand.service.ErrandOrderService;
import com.feige.web.dto.ErrandPublishDTO;
import com.feige.web.dto.ErrandRateDTO;
import com.feige.web.security.RateLimit;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import com.feige.web.util.RequestAttributes;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.util.StringUtils;
import org.springframework.web.bind.annotation.*;

import java.util.Objects;

/**
 * 跑腿订单控制器 — 迁移自原始 ErrandOrderController
 * 原始路径: /errandOrder/* → 新路径: /v1/errand/*
 */
@Slf4j
@RestController
@RequestMapping("/v1/errand")
@RequiredArgsConstructor
@Tag(name = "跑腿管理", description = "跑腿订单发布/接单/完成/申诉")
public class ErrandController {

    private final ErrandOrderService errandOrderService;

    /** 审计合规修复(实名制): 跑腿发布要求已绑定手机号(required=false 保持既有构造器兼容) */
    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private com.feige.service.domain.user.service.UserService userService;

    @Operation(summary = "发布跑腿订单")
    @PostMapping("/publish")
    @RateLimit(key = "user", limit = 10, window = 60, name = "errand-publish")
    public CommonResult<ErrandOrder> publish(@Valid @RequestBody ErrandPublishDTO dto, HttpServletRequest request) {
        String userId = (String) request.getAttribute("userId");
        // 审计合规修复(实名制): 跑腿发布前要求已绑定手机号(网络实名"后台实名"底线)
        if (userService != null && !userService.hasBoundPhone(userId)) {
            throw new com.feige.common.exception.BusinessException(com.feige.common.result.ErrorCode.FORBIDDEN,
                    "发布跑腿前请先绑定手机号");
        }
        // S5修复: 使用DTO防止Mass Assignment，敏感字段服务端赋值
        ErrandOrder order = new ErrandOrder();
        order.setOrderTitle(dto.getOrderTitle());
        order.setOrderContent(dto.getOrderContent());
        order.setOrderKind(dto.getOrderKind());
        order.setOrderStartPlace(dto.getOrderStartPlace());
        order.setOrderEndPlace(dto.getOrderEndPlace());
        order.setOrderImg(dto.getOrderImg());
        order.setOrderRemark(dto.getOrderRemark());
        order.setOrderCost(dto.getOrderCost());
        order.setOrderContact(dto.getOrderContact());
        order.setIsPublic(dto.getIsPublic() != null ? dto.getIsPublic() : 1);
        // 服务端强制赋值，客户端不可控
        order.setPublisherId(userId);
        order.setOrderState(0); // 待接单
        // C1修复: schoolId 从JWT令牌获取并强制覆盖，防止跨校发布
        Object schoolIdObj = request.getAttribute("schoolId");
        if (schoolIdObj != null) {
            Integer currentSchoolId = RequestAttributes.schoolIdInt(schoolIdObj);
            if (currentSchoolId != null) order.setSchoolId(currentSchoolId);
        }
        return CommonResult.ok(errandOrderService.publishErrand(order), "发布成功");
    }

    @Operation(summary = "获取跑腿大厅列表", description = "P1-2: 支持 sort 排序白名单(latest/price_desc/price_asc，其他值回退最新)与 minCost/maxCost 金额区间过滤")
    @GetMapping("/list")
    public CommonResult<PageResult<ErrandOrder>> list(
            @RequestParam(defaultValue = "1") int page,
            @RequestParam(defaultValue = "10") int pageSize,
            @RequestParam int schoolId,
            @RequestParam(required = false) String orderKind,
            @RequestParam(required = false) String sort,
            @RequestParam(required = false) java.math.BigDecimal minCost,
            @RequestParam(required = false) java.math.BigDecimal maxCost,
            HttpServletRequest request
    ) {
        // Bug修复: schoolId从JWT校验，防止跨校数据访问
        Object jwtSchoolId = request.getAttribute("schoolId");
        Integer currentSchoolId = RequestAttributes.schoolIdInt(jwtSchoolId);
        if (currentSchoolId != null && schoolId != currentSchoolId) {
            throw new com.feige.common.exception.BusinessException(
                    com.feige.common.result.ErrorCode.FORBIDDEN, "无权访问其他学校的数据");
        }
        var p = errandOrderService.pageErrandList(page, pageSize, schoolId, orderKind, sort, minCost, maxCost);
        // F1(P1)修复: 大厅列表同样脱敏 — 非发布者查看时 orderContact 脱敏、orderPayNumber 置空，
        // 防止接单大厅被脚本批量爬取他人联系方式/支付凭证号（与详情接口同一策略）
        if (p.getRecords() != null) {
            String viewerId = (String) request.getAttribute("userId");
            p.getRecords().forEach(o -> maskSensitiveFields(o, viewerId));
        }
        return CommonResult.ok(PageResult.from(p));
    }

    /**
     * F1(P1)修复: 获取订单详情（归属语义说明）
     * - orderContact（联系方式）: 仅发布者与已接单骑手可见原文；其他用户返回脱敏形式（如 138****1234）
     * - orderPayNumber（支付凭证号）: 仅发布者与已接单骑手可见；其他用户恒为 null
     * 归属判定: 发布者=publisherId，接单骑手=applicantId；二者之外一律脱敏。
     */
    @Operation(summary = "获取订单详情",
            description = "联系方式(orderContact)仅发布者与已接单骑手可见原文，其他查看者收到脱敏形式(如 138****1234)；"
                    + "支付凭证号(orderPayNumber)与骑手资质凭证图(applicantQualification)仅发布者与已接单骑手可见，其他查看者恒为空")
    @GetMapping("/{id}")
    @RateLimit(key = "user", limit = RateLimit.RELAXED_LIMIT, window = RateLimit.RELAXED_WINDOW, name = "errand-detail")
    public CommonResult<ErrandOrder> detail(@PathVariable String id, HttpServletRequest request) {
        ErrandOrder order = errandOrderService.getErrandDetail(id);
        String viewerId = (String) request.getAttribute("userId");
        maskSensitiveFields(order, viewerId);
        return CommonResult.ok(order);
    }

    // ==================== F1(P1): 联系方式/支付凭证号脱敏 ====================

    /**
     * F1(P1)修复: 按查看者身份脱敏敏感字段 — 对齐二手交易 H-1 修复方案（交易双方之外不可见原文）。
     * - 发布者(publisherId)与接单骑手(applicantId)本人可见 orderContact 原文与 orderPayNumber
     * - 其他用户: orderContact 脱敏为 138****1234 形式（保留前3后4，中间****），orderPayNumber 置 null
     * V40: 凭证照片URL仅交易双方可见 — 非双方查看者置空（凭证属履约隐私，且避免外部拼凑 OSS 链接）。
     * V10-7(P2)修复: applicantQualification（骑手资质凭证图 URL）并入三方视角脱敏 —
     * 资质图属骑手个人凭证材料，陌生人/爬虫不应可取，非双方查看者置空。
     *
     * @param order    订单实体（原地脱敏）
     * @param viewerId 当前登录用户ID（未登录/null 按陌生人处理）
     */
    static void maskSensitiveFields(ErrandOrder order, String viewerId) {
        if (order == null) {
            return;
        }
        boolean isPublisher = viewerId != null && Objects.equals(order.getPublisherId(), viewerId);
        boolean isRider = viewerId != null && StringUtils.hasText(order.getApplicantId())
                && Objects.equals(order.getApplicantId(), viewerId);
        if (!isPublisher && !isRider) {
            order.setOrderContact(maskContact(order.getOrderContact()));
            order.setOrderPayNumber(null);
            order.setPickupPhotoUrl(null);
            order.setDeliverPhotoUrl(null);
            order.setApplicantQualification(null);
        }
    }

    /**
     * 联系方式脱敏 — 保留前3位与后4位，中间以****掩码（138****1234）；
     * 极短内容（≤3位）统一掩为 "**"（V10-8: 首尾式掩码对单/两/三字符串近明文，唯一字符全泄露）；
     * 过短内容（4~8位）仅保留首尾各1位；空值原样返回。
     */
    static String maskContact(String contact) {
        if (contact == null || contact.isEmpty()) {
            return contact;
        }
        int len = contact.length();
        if (len <= 3) {
            return "**";
        }
        if (len <= 8) {
            return contact.charAt(0) + "****" + contact.charAt(len - 1);
        }
        return contact.substring(0, 3) + "****" + contact.substring(len - 4);
    }

    @Operation(summary = "接单")
    @PostMapping("/{id}/accept")
    public CommonResult<Void> accept(@PathVariable String id, HttpServletRequest request) {
        String userId = (String) request.getAttribute("userId");
        errandOrderService.acceptErrand(id, userId);
        return CommonResult.ok();
    }

    @Operation(summary = "确认完成")
    @PostMapping("/{id}/finish")
    public CommonResult<Void> finish(@PathVariable String id, HttpServletRequest request) {
        String userId = (String) request.getAttribute("userId");
        errandOrderService.confirmFinish(id, userId);
        return CommonResult.ok();
    }

    @Operation(summary = "取消订单")
    @PostMapping("/{id}/cancel")
    public CommonResult<Void> cancel(@PathVariable String id, HttpServletRequest request) {
        String userId = (String) request.getAttribute("userId");
        errandOrderService.cancelErrand(id, userId);
        return CommonResult.ok();
    }

    @Operation(summary = "我的订单(0=发布 1=接单)")
    @GetMapping("/my")
    public CommonResult<PageResult<ErrandOrder>> myOrders(
            @RequestParam(defaultValue = "1") int page,
            @RequestParam(defaultValue = "10") int pageSize,
            @RequestParam(defaultValue = "0") int role,
            HttpServletRequest request
    ) {
        String userId = (String) request.getAttribute("userId");
        var p = errandOrderService.pageMyErrand(page, pageSize, userId, role);
        return CommonResult.ok(PageResult.from(p));
    }

    @Operation(summary = "申诉订单")
    @PostMapping("/{id}/appeal")
    public CommonResult<Void> appeal(
            @PathVariable String id,
            @RequestParam String reason,
            HttpServletRequest request
    ) {
        String userId = (String) request.getAttribute("userId");
        errandOrderService.appealErrand(id, userId, reason);
        return CommonResult.ok();
    }

    // ==================== P1-1: 双向评价暴露（复用既有 rateErrand 服务校验） ====================

    /**
     * P1-1: 评价跑腿订单 — 暴露 BUG-P2-24 已实现的 rateErrand（此前无 Controller 入口）。
     * 权限/状态前置均由 Service 层既有校验兜底：
     * - V40 双向: 评价人身份推断方向 — 发布者评骑手 / 骑手评发布者；非订单双方拒绝
     * - 订单必须已完成（FINISHED=5）才可评价
     * - 评分范围 1-5 + Redis SETNX + DB 查重幂等（uk_order_rater 保证每评价人每单一条，重复评价报"已评价过此订单"）
     */
    @Operation(summary = "评价跑腿订单(双向: 发布者评骑手/骑手评发布者，方向由身份推断)",
            description = "score 1-5星；tags/content 可选；仅订单双方可评价 FINISHED 订单；每人每单仅一条")
    @PostMapping("/{id}/rate")
    @RateLimit(key = "user", limit = 10, window = 60, name = "errand-rate")
    public CommonResult<com.feige.service.domain.errand.entity.ErrandRating> rate(
            @PathVariable String id,
            @Valid @RequestBody ErrandRateDTO dto,
            HttpServletRequest request
    ) {
        String userId = (String) request.getAttribute("userId");
        return CommonResult.ok(errandOrderService.rateErrand(
                id, userId, dto.getScore(), dto.getTags(), dto.getContent()));
    }

    /**
     * 获取订单评价列表（按评价时间倒序，含双向评价记录）
     */
    @Operation(summary = "获取订单评价列表")
    @GetMapping("/{id}/ratings")
    public CommonResult<java.util.List<com.feige.service.domain.errand.entity.ErrandRating>> ratings(
            @PathVariable String id
    ) {
        return CommonResult.ok(errandOrderService.getRatingsByOrderId(id));
    }

    // ==================== V40: 跑腿取送凭证照片 ====================

    /**
     * V40: 骑手上传跑腿取送凭证照片（服务端只存 OSS URL，文件本体走既有 /v1/upload/image 安全控制）。
     * 权限/状态前置由 Service 层校验：仅本单骑手(applicantId)；状态 ACCEPTED/FINISHED（送达凭证 confirmFinish 前后均可补传）；
     * URL 必须 https 且 ≤512 字符；允许重传覆盖。type=pickup 上传取件凭证，type=deliver 上传送达凭证。
     */
    @Operation(summary = "上传取送凭证照片(仅本单骑手)",
            description = "type=pickup 取件凭证 / type=deliver 送达凭证；photoUrl 为 /v1/upload/image 返回的 https URL；"
                    + "接单后(ACCEPTED)至完成后(FINISHED)均可上传/补传")
    @PostMapping("/{id}/evidence")
    @RateLimit(key = "user", limit = 20, window = 60, name = "errand-evidence")
    public CommonResult<Void> uploadEvidence(
            @PathVariable String id,
            @Valid @RequestBody com.feige.web.dto.ErrandEvidenceDTO dto,
            HttpServletRequest request
    ) {
        String userId = (String) request.getAttribute("userId");
        errandOrderService.uploadEvidence(id, userId, dto.getType(), dto.getPhotoUrl());
        return CommonResult.ok();
    }
}
