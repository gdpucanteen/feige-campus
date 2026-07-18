package com.feige.service.service;

import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.baomidou.mybatisplus.extension.service.IService;
import com.feige.service.entity.ErrandOrder;

/**
 * 跑腿订单服务接口
 */
public interface ErrandOrderService extends IService<ErrandOrder> {

    /** 发布跑腿订单 */
    ErrandOrder publishErrand(ErrandOrder order);

    /** 获取跑腿大厅列表 */
    Page<ErrandOrder> pageErrandList(int page, int pageSize, int schoolId, String orderKind);

    /** 获取订单详情 */
    ErrandOrder getErrandDetail(String id);

    /** 接单 */
    void acceptErrand(String id, String userId);

    /** 确认完成 */
    void confirmFinish(String id, String userId);

    /** 取消订单 */
    void cancelErrand(String id, String userId);

    /** 获取我的订单(发布/接单) */
    Page<ErrandOrder> pageMyErrand(int page, int pageSize, String userId, int role);

    /** 申诉 */
    void appealErrand(String id, String userId, String reason);
}
