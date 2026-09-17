package com.feige.service.domain.trade.service;

import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.baomidou.mybatisplus.extension.service.IService;
import com.feige.service.domain.trade.entity.ExchangeItem;
import com.feige.service.domain.trade.entity.ExchangeRecord;

/**
 * 积分兑换服务接口
 * 重构: 将 ExchangeController 中的业务逻辑下沉到 Service 层
 */
public interface ExchangeService extends IService<ExchangeItem> {

    /**
     * 分页查询上架商品
     * @param schoolId 学校ID（SVC-030: 用于学校隔离，null或<=0不过滤）
     */
    Page<ExchangeItem> pageActiveItems(int page, int pageSize, Integer schoolId);

    /**
     * 兑换商品 (CAS扣库存 + 扣积分 + 写记录)
     * @param userId 用户ID
     * @param itemId 商品ID
     * @return 兑换记录
     */
    ExchangeRecord redeem(String userId, Long itemId);

    /**
     * 分页查询用户兑换记录
     */
    Page<ExchangeRecord> pageUserRecords(int page, int pageSize, String userId);

    // ============ Admin ============

    /** 管理端商品列表(含下架) */
    Page<ExchangeItem> adminPageItems(int page, int pageSize);

    /** 创建商品 */
    ExchangeItem adminCreateItem(ExchangeItem item);

    /** 更新商品 */
    void adminUpdateItem(Long id, ExchangeItem item);

    /** 上架/下架商品 (CAS原子切换) */
    String adminToggleItem(Long id);

    /** 删除商品 */
    void adminDeleteItem(Long id);

    /** 管理端兑换记录列表 */
    Page<ExchangeRecord> adminPageRecords(int page, int pageSize);
}
