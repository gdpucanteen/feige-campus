package com.feige.service.domain.errand.service.impl;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.baomidou.mybatisplus.extension.service.impl.ServiceImpl;
import com.feige.common.enums.ErrandOrderState;
import com.feige.common.exception.BusinessException;
import com.feige.common.result.ErrorCode;
import com.feige.common.utils.IdUtils;
import com.feige.service.domain.errand.entity.ErrandOrder;
import com.feige.service.domain.errand.mapper.ErrandOrderMapper;
import com.feige.service.domain.errand.service.ErrandOrderService;
import com.feige.service.domain.payment.service.WalletService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

import java.time.LocalDateTime;

/**
 * 跑腿订单服务实现
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class ErrandOrderServiceImpl extends ServiceImpl<ErrandOrderMapper, ErrandOrder> implements ErrandOrderService {

    private final WalletService walletService;

    @Override
    @Transactional(rollbackFor = Exception.class)
    public ErrandOrder publishErrand(ErrandOrder order) {
        if (!StringUtils.hasText(order.getOrderTitle())) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "订单标题不能为空");
        }
        if (order.getOrderCost() == null || order.getOrderCost().compareTo(java.math.BigDecimal.ZERO) <= 0) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "订单费用必须大于0");
        }

        order.setId(IdUtils.generateId());
        order.setOrderState(ErrandOrderState.PENDING.getCode()); // 待接单
        // Bug#24修复: 移除无条件setIsPublic(1)，保留Controller从DTO设置的值
        // 如果isPublic为null则设默认值1(公开)
        if (order.getIsPublic() == null) {
            order.setIsPublic(1);
        }
        order.setRealReadNum(0);
        order.setReadNum(0);
        order.setImpression(0);
        order.setCreateTime(LocalDateTime.now());
        order.setUpdateTime(LocalDateTime.now());

        save(order);
        log.info("跑腿订单发布成功: id={}, publisherId={}", order.getId(), order.getPublisherId());
        return order;
    }

    @Override
    public Page<ErrandOrder> pageErrandList(int page, int pageSize, int schoolId, String orderKind) {
        LambdaQueryWrapper<ErrandOrder> wrapper = new LambdaQueryWrapper<>();
        wrapper.eq(ErrandOrder::getSchoolId, schoolId)
               .eq(ErrandOrder::getOrderState, ErrandOrderState.PENDING.getCode()) // 待接单
               .eq(ErrandOrder::getIsPublic, 1);
        if (StringUtils.hasText(orderKind)) {
            wrapper.eq(ErrandOrder::getOrderKind, orderKind);
        }
        wrapper.orderByDesc(ErrandOrder::getCreateTime);
        return page(new Page<>(page, pageSize), wrapper);
    }

    @Override
    public ErrandOrder getErrandDetail(String id) {
        ErrandOrder order = getById(id);
        if (order == null) {
            throw new BusinessException(ErrorCode.ERRAND_NOT_FOUND);
        }
        return order;
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void acceptErrand(String id, String userId) {
        // 修复: 禁止发布者接自己的单
        ErrandOrder existing = getById(id);
        if (existing == null) {
            throw new BusinessException(ErrorCode.ERRAND_NOT_FOUND);
        }
        if (existing.getPublisherId().equals(userId)) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "不能接自己发布的订单");
        }
        // S6修复: 使用原子UPDATE防竞态（WHERE order_state=0 确保只有一个接单成功）
        int affected = baseMapper.update(null, new LambdaUpdateWrapper<ErrandOrder>()
                .eq(ErrandOrder::getId, id)
                .eq(ErrandOrder::getOrderState, ErrandOrderState.PENDING.getCode())
                .set(ErrandOrder::getApplicantId, userId)
                .set(ErrandOrder::getOrderState, ErrandOrderState.ACCEPTED.getCode())
                .set(ErrandOrder::getStartTime, LocalDateTime.now())
                .set(ErrandOrder::getUpdateTime, LocalDateTime.now()));
        if (affected == 0) {
            // 影响行数=0 说明已被接单或不存在
            ErrandOrder order = getById(id);
            if (order == null) {
                throw new BusinessException(ErrorCode.ERRAND_NOT_FOUND);
            }
            throw new BusinessException(ErrorCode.ERRAND_ALREADY_ACCEPTED);
        }
        log.info("跑腿订单接单成功: id={}, applicantId={}", id, userId);
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void confirmFinish(String id, String userId) {
        ErrandOrder order = getById(id);
        if (order == null) {
            throw new BusinessException(ErrorCode.ERRAND_NOT_FOUND);
        }
        // 修复 Sec-M5: 仅允许发布者确认完成，骑手不能单方面完成订单
        if (!java.util.Objects.equals(order.getPublisherId(), userId)) {
            throw new BusinessException(ErrorCode.ERRAND_NO_PERMISSION, "仅发布者可确认订单完成");
        }
        if (order.getOrderState() == null || order.getOrderState() != ErrandOrderState.ACCEPTED.getCode()) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "订单当前状态不允许确认完成");
        }
        // BUG修复: 使用CAS原子更新防止并发双重确认(两个请求同时通过状态检查导致重复打款)
        int affected = baseMapper.update(null, new LambdaUpdateWrapper<ErrandOrder>()
                .eq(ErrandOrder::getId, id)
                .eq(ErrandOrder::getOrderState, ErrandOrderState.ACCEPTED.getCode())
                .set(ErrandOrder::getOrderState, ErrandOrderState.FINISHED.getCode())
                .set(ErrandOrder::getFinishTime, LocalDateTime.now())
                .set(ErrandOrder::getUpdateTime, LocalDateTime.now()));
        if (affected == 0) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "订单状态已变更，请刷新后重试");
        }

        // 修复 Bug-C1: 订单完成后给骑手打款（资金收入）
        if (StringUtils.hasText(order.getApplicantId()) && order.getOrderCost() != null) {
            try {
                walletService.addIncome(order.getApplicantId(), order.getId(), 
                        order.getOrderCost(), "跑腿订单收入: " + order.getOrderTitle());
                log.info("跑腿订单收入已入账: riderId={}, amount={}", order.getApplicantId(), order.getOrderCost());
            } catch (Exception e) {
                // 修复Bug#11: 打款失败时记录ERROR级别日志+订单ID，便于运维通过日志排查并手动补发
                // 不回滚事务(订单状态已CAS更新)，避免微信回调重复触发
                log.error("跑腿订单收入入账失败(需人工补发): orderId={}, riderId={}, amount={}, err={}", 
                        order.getId(), order.getApplicantId(), order.getOrderCost(), e.getMessage(), e);
            }
        }
        log.info("跑腿订单完成: id={}, userId={}", id, userId);
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void cancelErrand(String id, String userId) {
        ErrandOrder order = getById(id);
        if (order == null) {
            throw new BusinessException(ErrorCode.ERRAND_NOT_FOUND);
        }
        if (!java.util.Objects.equals(order.getPublisherId(), userId)) {
            throw new BusinessException(ErrorCode.ERRAND_NO_PERMISSION);
        }
        // 修复: 状态机校验 — 使用枚举方法
        if (!ErrandOrderState.fromCode(order.getOrderState()).canCancel()) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "当前状态不允许取消");
        }
        // 修复: 使用CAS原子UPDATE防止并发双重取消
        int affected = baseMapper.update(null, new LambdaUpdateWrapper<ErrandOrder>()
                .eq(ErrandOrder::getId, id)
                .eq(ErrandOrder::getOrderState, order.getOrderState())
                .set(ErrandOrder::getOrderState, ErrandOrderState.CANCELLED.getCode())
                .set(ErrandOrder::getUpdateTime, LocalDateTime.now()));
        if (affected == 0) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "订单状态已变更，请刷新后重试");
        }
    }

    @Override
    public Page<ErrandOrder> pageMyErrand(int page, int pageSize, String userId, int role) {
        LambdaQueryWrapper<ErrandOrder> wrapper = new LambdaQueryWrapper<>();
        if (role == 0) {
            // 我发布的
            wrapper.eq(ErrandOrder::getPublisherId, userId);
        } else {
            // 我接的
            wrapper.eq(ErrandOrder::getApplicantId, userId);
        }
        wrapper.orderByDesc(ErrandOrder::getCreateTime);
        return page(new Page<>(page, pageSize), wrapper);
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void appealErrand(String id, String userId, String reason) {
        ErrandOrder order = getById(id);
        if (order == null) {
            throw new BusinessException(ErrorCode.ERRAND_NOT_FOUND);
        }
        // Bug修复: 验证调用者是否为订单发布者或接单者（防止越权申诉他人订单）
        if (!java.util.Objects.equals(order.getPublisherId(), userId) && !userId.equals(order.getApplicantId())) {
            throw new BusinessException(ErrorCode.ERRAND_NO_PERMISSION, "无权申诉此订单");
        }
        // 修复: 状态机校验 — 使用枚举方法
        if (!ErrandOrderState.fromCode(order.getOrderState()).canAppeal()) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "当前状态不允许申诉");
        }
        // 修复: 使用CAS原子UPDATE防止并发双重申诉
        int affected = baseMapper.update(null, new LambdaUpdateWrapper<ErrandOrder>()
                .eq(ErrandOrder::getId, id)
                .eq(ErrandOrder::getOrderState, order.getOrderState())
                .set(ErrandOrder::getOrderState, ErrandOrderState.APPEALING.getCode())
                .set(ErrandOrder::getAppealReason, reason)
                .set(ErrandOrder::getAppealTime, LocalDateTime.now())
                .set(ErrandOrder::getUpdateTime, LocalDateTime.now()));
        if (affected == 0) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "订单状态已变更，请刷新后重试");
        }
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public boolean updateErrandStatus(String orderId, Integer status) {
        ErrandOrder order = getById(orderId);
        if (order == null) {
            log.warn("内部API: 订单不存在 orderId={}", orderId);
            return false;
        }
        int affected = baseMapper.update(null, new LambdaUpdateWrapper<ErrandOrder>()
                .eq(ErrandOrder::getId, orderId)
                .eq(ErrandOrder::getOrderState, order.getOrderState())
                .set(ErrandOrder::getOrderState, status)
                .set(ErrandOrder::getUpdateTime, LocalDateTime.now()));
        if (affected == 0) {
            log.warn("内部API: 订单状态更新失败(并发冲突) orderId={}, currentStatus={}, targetStatus={}",
                    orderId, order.getOrderState(), status);
            return false;
        }
        log.info("内部API: 订单状态更新成功 orderId={}, status={}", orderId, status);
        return true;
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public boolean assignRider(String orderId, String riderId) {
        ErrandOrder order = getById(orderId);
        if (order == null) {
            log.warn("内部API: 订单不存在 orderId={}", orderId);
            return false;
        }
        int affected = baseMapper.update(null, new LambdaUpdateWrapper<ErrandOrder>()
                .eq(ErrandOrder::getId, orderId)
                .eq(ErrandOrder::getOrderState, ErrandOrderState.PENDING.getCode())
                .set(ErrandOrder::getApplicantId, riderId)
                .set(ErrandOrder::getOrderState, ErrandOrderState.ACCEPTED.getCode())
                .set(ErrandOrder::getStartTime, LocalDateTime.now())
                .set(ErrandOrder::getUpdateTime, LocalDateTime.now()));
        if (affected == 0) {
            log.warn("内部API: 分配骑手失败(订单已被接或状态已变更) orderId={}, riderId={}", orderId, riderId);
            return false;
        }
        log.info("内部API: 骑手分配成功 orderId={}, riderId={}", orderId, riderId);
        return true;
    }
}
