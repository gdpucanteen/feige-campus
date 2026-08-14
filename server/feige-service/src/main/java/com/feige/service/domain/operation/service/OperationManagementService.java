package com.feige.service.domain.operation.service;

import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.feige.service.domain.operation.entity.Advertisement;
import com.feige.service.domain.user.entity.InfoCard;
import com.feige.service.domain.operation.entity.OperationRecord;

import java.util.List;

/**
 * 运营管理服务接口
 * 抽取自 OperationController 中直注的 Mapper 逻辑 (P1-5修复)
 */
public interface OperationManagementService {

    // 广告
    List<Advertisement> getAdvList(Integer schoolId, String showPosition);

    /**
     * 获取广告详情
     * @param advId 广告ID
     * @return 广告实体
     */
    Advertisement getAdvById(String advId);

    /**
     * 管理端广告分页列表（含草稿/下架）
     */
    Page<Advertisement> adminPageAdv(int page, int pageSize, Integer schoolId, Integer state);

    /**
     * 管理端创建广告
     */
    Advertisement adminCreateAdv(Advertisement adv);

    /**
     * 管理端更新广告
     */
    void adminUpdateAdv(String advId, Advertisement adv);

    /**
     * 管理端删除广告
     */
    void adminDeleteAdv(String advId);

    // 操作记录
    Page<OperationRecord> getOperationRecords(Integer schoolId, int pageNum, int pageSize);

    // 信息卡
    List<InfoCard> getInfoCards(Integer schoolId, Integer kind);
}
