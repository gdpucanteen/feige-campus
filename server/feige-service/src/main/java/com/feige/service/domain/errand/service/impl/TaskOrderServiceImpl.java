package com.feige.service.domain.errand.service.impl;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.baomidou.mybatisplus.extension.service.impl.ServiceImpl;
import com.feige.common.enums.TaskOrderState;
import com.feige.common.exception.BusinessException;
import com.feige.common.result.ErrorCode;
import com.feige.common.utils.IdUtils;
import com.feige.service.domain.errand.entity.TaskOrder;
import com.feige.service.domain.errand.entity.TaskOrderApplicant;
import com.feige.service.domain.errand.mapper.TaskOrderApplicantMapper;
import com.feige.service.domain.errand.mapper.TaskOrderMapper;
import com.feige.service.domain.errand.service.TaskOrderService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

import java.time.LocalDateTime;

/**
 * 任务订单Service实现
 * Bug修复: 竞态、状态机、schoolId注入
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class TaskOrderServiceImpl extends ServiceImpl<TaskOrderMapper, TaskOrder> implements TaskOrderService {

    private final TaskOrderApplicantMapper taskOrderApplicantMapper;

    @Override
    @Transactional(rollbackFor = Exception.class)
    public TaskOrder createOrder(TaskOrder order, String userId, Long schoolId) {
        if (!StringUtils.hasText(order.getOrderContent())) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "订单内容不能为空");
        }
        order.setOrderId(IdUtils.generateOrderedId());
        order.setPublisherId(userId);
        if (schoolId != null) {
            order.setSchoolId(schoolId.intValue());
        }
        order.setOrderState(TaskOrderState.PENDING.getCode());
        order.setCreateTime(LocalDateTime.now());
        order.setUpdateTime(LocalDateTime.now());
        save(order);
        log.info("任务订单创建: orderId={}, publisherId={}", order.getOrderId(), userId);
        return order;
    }

    @Override
    public Page<TaskOrder> getOrderList(int page, int pageSize, Integer schoolId,
                                         Integer orderKind, Integer orderState, String publisherId) {
        LambdaQueryWrapper<TaskOrder> wrapper = new LambdaQueryWrapper<>();
        if (schoolId != null && schoolId > 0) wrapper.eq(TaskOrder::getSchoolId, schoolId);
        if (orderKind != null && orderKind >= 0) wrapper.eq(TaskOrder::getOrderKind, orderKind);
        if (orderState != null && orderState >= 0) wrapper.eq(TaskOrder::getOrderState, orderState);
        if (StringUtils.hasText(publisherId)) wrapper.eq(TaskOrder::getPublisherId, publisherId);
        wrapper.orderByDesc(TaskOrder::getCreateTime);
        return page(new Page<>(page, pageSize), wrapper);
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void applyOrder(String orderId, String userId) {
        // 修复Bug#61: 禁止发布者接取自己的任务订单
        TaskOrder order = getById(orderId);
        if (order == null) throw new BusinessException(ErrorCode.NOT_FOUND, "订单不存在");
        if (java.util.Objects.equals(order.getPublisherId(), userId)) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "不能接取自己发布的任务");
        }
        // 原子更新，防止竞态
        int updated = baseMapper.update(null,
                new LambdaUpdateWrapper<TaskOrder>()
                        .eq(TaskOrder::getOrderId, orderId)
                        .eq(TaskOrder::getOrderState, TaskOrderState.PENDING.getCode())
                        .set(TaskOrder::getOrderState, TaskOrderState.APPLIED.getCode())
                        .set(TaskOrder::getStartTime, LocalDateTime.now())
                        .set(TaskOrder::getUpdateTime, LocalDateTime.now()));
        if (updated == 0) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "订单不存在或已被接取");
        }

        TaskOrderApplicant applicant = new TaskOrderApplicant();
        applicant.setId(IdUtils.generateOrderedId());
        applicant.setOrderId(orderId);
        applicant.setApplicantId(userId);
        applicant.setApplicantState(0);
        applicant.setCreateTime(LocalDateTime.now());
        taskOrderApplicantMapper.insert(applicant);

        log.info("任务接取: orderId={}, applicantId={}", orderId, userId);
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void finishOrder(String orderId, String userId) {
        TaskOrder order = getById(orderId);
        if (order == null) throw new BusinessException(ErrorCode.NOT_FOUND, "订单不存在");
        if (!java.util.Objects.equals(order.getPublisherId(), userId)) {
            throw new BusinessException(ErrorCode.FORBIDDEN, "无权操作他人订单");
        }
        if (!TaskOrderState.fromCode(order.getOrderState()).canFinish()) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "当前订单状态不允许完成");
        }
        // 修复: 使用CAS原子UPDATE防止并发双重完成
        int affected = baseMapper.update(null, new LambdaUpdateWrapper<TaskOrder>()
                .eq(TaskOrder::getOrderId, orderId)
                .eq(TaskOrder::getOrderState, order.getOrderState())
                .set(TaskOrder::getOrderState, TaskOrderState.FINISHED.getCode())
                .set(TaskOrder::getFinishTime, LocalDateTime.now())
                .set(TaskOrder::getUpdateTime, LocalDateTime.now()));
        if (affected == 0) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "订单状态已变更，请刷新后重试");
        }
        log.info("任务完成: orderId={}, userId={}", orderId, userId);
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void cancelOrder(String orderId, String userId) {
        TaskOrder order = getById(orderId);
        if (order == null) throw new BusinessException(ErrorCode.NOT_FOUND, "订单不存在");
        if (!java.util.Objects.equals(order.getPublisherId(), userId)) {
            throw new BusinessException(ErrorCode.FORBIDDEN, "无权取消他人订单");
        }
        if (!TaskOrderState.fromCode(order.getOrderState()).canCancel()) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "当前订单状态不允许取消");
        }
        // 修复: 使用CAS原子UPDATE防止并发双重取消
        int affected = baseMapper.update(null, new LambdaUpdateWrapper<TaskOrder>()
                .eq(TaskOrder::getOrderId, orderId)
                .eq(TaskOrder::getOrderState, order.getOrderState())
                .set(TaskOrder::getOrderState, TaskOrderState.CANCELLED.getCode())
                .set(TaskOrder::getUpdateTime, LocalDateTime.now()));
        if (affected == 0) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "订单状态已变更，请刷新后重试");
        }
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void adminUpdateState(String orderId, int targetState, String operatorId) {
        // 管理端仅允许终态操作: 完成/取消，与用户端状态机保持一致
        if (targetState != TaskOrderState.FINISHED.getCode()
                && targetState != TaskOrderState.CANCELLED.getCode()) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR,
                    "管理端仅允许置为已完成(" + TaskOrderState.FINISHED.getCode()
                            + ")或已取消(" + TaskOrderState.CANCELLED.getCode() + ")");
        }
        TaskOrder order = getById(orderId);
        if (order == null) throw new BusinessException(ErrorCode.NOT_FOUND, "订单不存在");

        // 幂等: 已处于目标状态时直接返回成功
        if (order.getOrderState() == targetState) {
            log.info("管理端订单状态修改-幂等返回: orderId={}, state={}, operator={}", orderId, targetState, operatorId);
            return;
        }

        // 状态机合法性校验（与用户端一致: 完成需 APPLIED，取消需 PENDING/APPLIED）
        TaskOrderState current = TaskOrderState.fromCode(order.getOrderState());
        boolean allowed = targetState == TaskOrderState.FINISHED.getCode()
                ? current.canFinish()
                : current.canCancel();
        if (!allowed) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR,
                    "当前订单状态(" + current.getDesc() + ")不允许该操作");
        }

        // CAS原子更新，防止并发状态覆盖
        LambdaUpdateWrapper<TaskOrder> wrapper = new LambdaUpdateWrapper<TaskOrder>()
                .eq(TaskOrder::getOrderId, orderId)
                .eq(TaskOrder::getOrderState, order.getOrderState())
                .set(TaskOrder::getOrderState, targetState)
                .set(TaskOrder::getUpdateTime, LocalDateTime.now());
        if (targetState == TaskOrderState.FINISHED.getCode()) {
            wrapper.set(TaskOrder::getFinishTime, LocalDateTime.now());
        }
        int affected = baseMapper.update(null, wrapper);
        if (affected == 0) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "订单状态已变更，请刷新后重试");
        }
        log.info("管理端订单状态修改: orderId={}, {} -> {}, operator={}",
                orderId, current.getDesc(), TaskOrderState.fromCode(targetState).getDesc(), operatorId);
    }
}
