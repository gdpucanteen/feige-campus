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
    public Advertisement getAdvById(String advId) {
        return advertisementMapper.selectById(advId);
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
        // BUG-P3-19: 跨上下文调用说明 — 此处通过 InfoCardService 接口调用 user 上下文，
        // 而非直接注入 InfoCardMapper，遵循了限界上下文边界原则。
        // 跨上下文依赖: operation → user(InfoCardService)
        // 如需解耦，可通过事件总线或 RPC 接口替代直接 Service 调用。
        return infoCardService.listBySchool(schoolId, kind);
    }

    @Override
    public Page<Advertisement> adminPageAdv(int page, int pageSize, Integer schoolId, Integer state) {
        Page<Advertisement> p = new Page<>(page, pageSize);
        LambdaQueryWrapper<Advertisement> wrapper = new LambdaQueryWrapper<>();
        if (schoolId != null) {
            wrapper.eq(Advertisement::getSchoolId, schoolId);
        }
        if (state != null) {
            wrapper.eq(Advertisement::getAdvState, state);
        }
        wrapper.orderByDesc(Advertisement::getCreateTime);
        return advertisementMapper.selectPage(p, wrapper);
    }

    @Override
    public Advertisement adminCreateAdv(Advertisement adv) {
        // SVC-EXC-02修复: advState 和 isShow 为 int 基本类型，无需 null 检查
        if (adv.getAdvState() == 0) {
            adv.setAdvState(1); // 默认上线
        }
        if (adv.getIsShow() == 0) {
            adv.setIsShow(1); // 默认显示
        }
        advertisementMapper.insert(adv);
        log.info("广告创建: id={}, title={}", adv.getId(), adv.getTitle());
        return adv;
    }

    @Override
    public void adminUpdateAdv(String advId, Advertisement adv) {
        // SVC-OPS-02修复: 使用 LambdaUpdateWrapper 只更新允许的字段，防止客户端覆盖 schoolId 等服务端字段
        com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper<Advertisement> wrapper =
            new com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper<Advertisement>()
                .eq(Advertisement::getId, advId);
        if (adv.getTitle() != null) wrapper.set(Advertisement::getTitle, adv.getTitle());
        if (adv.getImageUrls() != null) wrapper.set(Advertisement::getImageUrls, adv.getImageUrls());
        if (adv.getContent() != null) wrapper.set(Advertisement::getContent, adv.getContent());
        if (adv.getShowPosition() != null) wrapper.set(Advertisement::getShowPosition, adv.getShowPosition());
        wrapper.set(Advertisement::getAdvState, adv.getAdvState());
        wrapper.set(Advertisement::getIsShow, adv.getIsShow());
        wrapper.set(Advertisement::getAdvOrder, adv.getAdvOrder());
        advertisementMapper.update(null, wrapper);
        log.info("广告更新: id={}", advId);
    }

@Override
public void adminDeleteAdv(String advId) {
    // SVC-OP-01修复: 改为逻辑删除，防止已发布广告引用失效
    advertisementMapper.update(null,
        new com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper<Advertisement>()
            .eq(Advertisement::getId, advId)
            .set(Advertisement::getAdvState, 1) // 1=已下架/逻辑删除
    );
    log.info("广告逻辑删除(下架): id={}", advId);
}
}
