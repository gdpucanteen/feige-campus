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
}
