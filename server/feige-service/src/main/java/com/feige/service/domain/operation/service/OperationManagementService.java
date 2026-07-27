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

    // 操作记录
    Page<OperationRecord> getOperationRecords(Integer schoolId, int pageNum, int pageSize);

    // 信息卡
    List<InfoCard> getInfoCards(Integer schoolId, Integer kind);
}
