package com.feige.service.domain.errand.service;

import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.baomidou.mybatisplus.extension.service.IService;
import com.feige.service.domain.errand.entity.TaskOrder;

/**
 * 任务订单Service接口
 */
public interface TaskOrderService extends IService<TaskOrder> {

    /**
     * 创建任务订单
     */
    TaskOrder createOrder(TaskOrder order, String userId, Long schoolId);

    /**
     * 获取订单列表
     */
    Page<TaskOrder> getOrderList(int page, int pageSize, Integer schoolId,
                                  Integer orderKind, Integer orderState, String publisherId);

    /**
     * 接取任务（原子操作，防止竞态）
     */
    void applyOrder(String orderId, String userId);

    /**
     * 完成任务（带状态机校验）
     */
    void finishOrder(String orderId, String userId);

    /**
     * 取消任务（带状态机校验）
     */
    void cancelOrder(String orderId, String userId);

    /**
     * 管理端修改任务订单状态（绕过发布者限制，但保留状态机合法性校验）
     * 仅允许 FINISHED(3)/CANCELLED(10) 两个终态：
     *   - 置为完成: 当前状态必须可完成(APPLIED)
     *   - 置为取消: 当前状态必须可取消(PENDING/APPLIED)
     * 幂等: 订单已处于目标状态时直接返回成功。
     *
     * @param orderId    订单ID
     * @param targetState 目标状态 (3=已完成, 10=已取消)
     * @param operatorId 操作管理员ID（审计日志用）
     */
    void adminUpdateState(String orderId, int targetState, String operatorId);
}
