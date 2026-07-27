package com.feige.service.domain.operation.service.impl;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.feige.service.domain.operation.entity.Advertisement;
import com.feige.service.domain.user.entity.InfoCard;
import com.feige.service.domain.operation.entity.OperationRecord;
import com.feige.service.domain.operation.mapper.AdvertisementMapper;
import com.feige.service.domain.user.service.InfoCardService;
import com.feige.service.domain.operation.mapper.OperationRecordMapper;
import com.feige.service.domain.operation.service.OperationManagementService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.util.List;

/**
 * 运营管理服务实现
 * P1-5修复: 从 OperationController 抽取直注 Mapper 逻辑到 Service 层
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class OperationManagementServiceImpl implements OperationManagementService {

    private final AdvertisementMapper advertisementMapper;
    private final OperationRecordMapper operationRecordMapper;
    private final InfoCardService infoCardService;

    @Override
    public List<Advertisement> getAdvList(Integer schoolId, String showPosition) {
        LambdaQueryWrapper<Advertisement> wrapper = new LambdaQueryWrapper<Advertisement>()
                .eq(Advertisement::getSchoolId, schoolId)
                .eq(Advertisement::getAdvState, 1);
        if (StringUtils.hasText(showPosition)) {
            wrapper.eq(Advertisement::getShowPosition, showPosition);
        }
        wrapper.orderByDesc(Advertisement::getCreateTime);
        return advertisementMapper.selectList(wrapper);
    }

    @Override
    public Page<OperationRecord> getOperationRecords(Integer schoolId, int pageNum, int pageSize) {
        Page<OperationRecord> page = new Page<>(pageNum, pageSize);
        LambdaQueryWrapper<OperationRecord> wrapper = new LambdaQueryWrapper<OperationRecord>()
                .eq(OperationRecord::getSchoolId, schoolId)
                .orderByDesc(OperationRecord::getOperateTime);
        return operationRecordMapper.selectPage(page, wrapper);
    }

    @Override
    public List<InfoCard> getInfoCards(Integer schoolId, Integer kind) {
        // 通过 user 上下文服务调用，避免跨上下文访问 InfoCardMapper
        return infoCardService.listBySchool(schoolId, kind);
    }
}
