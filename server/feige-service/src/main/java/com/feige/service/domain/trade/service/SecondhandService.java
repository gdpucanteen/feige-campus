package com.feige.service.domain.trade.service;

import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.baomidou.mybatisplus.extension.service.IService;
import com.feige.service.domain.trade.entity.Secondhand;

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
     * 增加浏览量
     */
    void incrementViewCount(String id);

    /**
     * 分页查询用户发布的二手订单
     */
    Page<Secondhand> pageUserSecondhand(int page, int size, String userId, int status);

    record PublishCommand(
            String publisherId, Integer schoolId, String orderTitle, String orderContent,
            String orderStartPlace, String orderEndPlace, String orderCode,
            String orderContact, String orderImg, String orderRemark,
            java.math.BigDecimal orderCost, String orderKind,
            java.time.LocalDateTime orderDeadline
    ) {}
}
