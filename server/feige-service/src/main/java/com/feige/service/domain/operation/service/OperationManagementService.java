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

    /** 管理端按展示位置服务端过滤，保证分页 total 与列表一致。 */
    default Page<Advertisement> adminPageAdv(int page, int pageSize, Integer schoolId, Integer state,
                                              String showPosition) {
        return adminPageAdv(page, pageSize, schoolId, state);
    }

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

    /** 服务端分页过滤操作人和操作描述，避免管理端仅过滤当前页。 */
    default Page<OperationRecord> getOperationRecords(Integer schoolId, int pageNum, int pageSize,
                                                       String operator, String action) {
        return getOperationRecords(schoolId, pageNum, pageSize);
    }

    // 信息卡
    List<InfoCard> getInfoCards(Integer schoolId, Integer kind);
}
