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
        // R07-BUG-12修复: 补充 is_show=1 过滤，使管理端"是否显示"开关对 C 端生效
        LambdaQueryWrapper<Advertisement> wrapper = new LambdaQueryWrapper<Advertisement>()
                .eq(Advertisement::getSchoolId, schoolId)
                .eq(Advertisement::getAdvState, 1)
                .eq(Advertisement::getIsShow, 1);
        if (StringUtils.hasText(showPosition)) {
            wrapper.eq(Advertisement::getShowPosition, showPosition);
        }
        wrapper.orderByDesc(Advertisement::getCreateTime);
        return advertisementMapper.selectList(wrapper);
    }

    @Override
    public Advertisement getAdvById(String advId) {
        Advertisement adv = advertisementMapper.selectById(advId);
        // R07-BUG-12修复: 已下架(adv_state=0)或已隐藏(is_show=0)的广告对 C 端详情不可见
        if (adv != null && (!Integer.valueOf(1).equals(adv.getAdvState()) || !Integer.valueOf(1).equals(adv.getIsShow()))) {
            log.debug("广告不可见(已下架或已隐藏): id={}, advState={}, isShow={}", advId, adv.getAdvState(), adv.getIsShow());
            return null;
        }
        return adv;
    }

    @Override
    public Page<OperationRecord> getOperationRecords(Integer schoolId, int pageNum, int pageSize) {
        return getOperationRecords(schoolId, pageNum, pageSize, null, null);
    }

    @Override
    public Page<OperationRecord> getOperationRecords(Integer schoolId, int pageNum, int pageSize,
                                                      String operator, String action) {
        // R07-BUG-8修复: 分页参数夹紧（Service 层兜底，不依赖 Controller）
        pageNum = Math.max(pageNum, 1);
        pageSize = clampPageSize(pageSize);
        Page<OperationRecord> page = new Page<>(pageNum, pageSize);
        LambdaQueryWrapper<OperationRecord> wrapper = new LambdaQueryWrapper<OperationRecord>()
                .eq(OperationRecord::getSchoolId, schoolId)
                .orderByDesc(OperationRecord::getOperateTime);
        if (StringUtils.hasText(operator)) {
            wrapper.eq(OperationRecord::getOperator, operator.trim());
        }
        if (StringUtils.hasText(action)) {
            String keyword = action.trim();
            wrapper.and(w -> w.like(OperationRecord::getChangeInfo, keyword)
                    .or().like(OperationRecord::getNote, keyword));
        }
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
        return adminPageAdv(page, pageSize, schoolId, state, null);
    }

    @Override
    public Page<Advertisement> adminPageAdv(int page, int pageSize, Integer schoolId, Integer state,
                                            String showPosition) {
        // R07-BUG-8修复: 管理端分页同样夹紧，防超大 pageSize
        page = Math.max(page, 1);
        pageSize = clampPageSize(pageSize);
        Page<Advertisement> p = new Page<>(page, pageSize);
        LambdaQueryWrapper<Advertisement> wrapper = new LambdaQueryWrapper<>();
        if (schoolId != null) {
            wrapper.eq(Advertisement::getSchoolId, schoolId);
        }
        if (state != null) {
            wrapper.eq(Advertisement::getAdvState, state);
        }
        if (StringUtils.hasText(showPosition)) {
            wrapper.like(Advertisement::getShowPosition, showPosition.trim());
        }
        wrapper.orderByDesc(Advertisement::getCreateTime);
        return advertisementMapper.selectPage(p, wrapper);
    }

    @Override
    public Advertisement adminCreateAdv(Advertisement adv) {
        // R07-BUG-4修复: 字段改为 Integer 后需 null 安全；null 与显式 0 均默认上线/显示，
        // 保持与既有行为一致（1=上线，0=下架；C 端仅展示 adv_state=1）
        if (adv.getAdvState() == null || adv.getAdvState() == 0) {
            adv.setAdvState(1); // 默认上线
        }
        if (adv.getIsShow() == null || adv.getIsShow() == 0) {
            adv.setIsShow(1); // 默认显示
        }
        if (adv.getAdvOrder() == null) {
            adv.setAdvOrder(0);
        }
        advertisementMapper.insert(adv);
        log.info("广告创建: id={}, title={}", adv.getId(), adv.getTitle());
        return adv;
    }

    @Override
    public void adminUpdateAdv(String advId, Advertisement adv) {
        // SVC-OPS-02修复: 使用 LambdaUpdateWrapper 只更新允许的字段，防止客户端覆盖 schoolId 等服务端字段
        // R07-BUG-4修复: advState/isShow/advOrder 改为"仅显式传入(非null)才覆盖"——
        // 旧实现无条件覆盖，前端编辑保存不携带状态字段时会把广告强制下架(adv_state=0)、开关失效。
        // 注: feige-web AdminAdvertisementController 仍对 DTO null 值做 ?: 0/1 兜底，需同步去除才完全生效（待主控处理）。
        com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper<Advertisement> wrapper =
            new com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper<Advertisement>()
                .eq(Advertisement::getId, advId);
        if (adv.getTitle() != null) wrapper.set(Advertisement::getTitle, adv.getTitle());
        if (adv.getImageUrls() != null) wrapper.set(Advertisement::getImageUrls, adv.getImageUrls());
        if (adv.getContent() != null) wrapper.set(Advertisement::getContent, adv.getContent());
        if (adv.getShowPosition() != null) wrapper.set(Advertisement::getShowPosition, adv.getShowPosition());
        if (adv.getAdvState() != null) wrapper.set(Advertisement::getAdvState, adv.getAdvState());
        if (adv.getIsShow() != null) wrapper.set(Advertisement::getIsShow, adv.getIsShow());
        if (adv.getAdvOrder() != null) wrapper.set(Advertisement::getAdvOrder, adv.getAdvOrder());
        advertisementMapper.update(null, wrapper);
        log.info("广告更新: id={}", advId);
    }

    @Override
    public void adminDeleteAdv(String advId) {
        // SVC-OP-01修复: 改为逻辑删除，防止已发布广告引用失效
        // R07-BUG-3修复: adv_state 语义为 1=正常/上线、0=下架（C 端 getAdvList 以 adv_state=1 过滤可见），
        // 旧实现"删除"误置 1，等于把广告重新上线。删除应置 0（下架态），保持 getAdvList 的 adv_state=1 过滤不变。
        advertisementMapper.update(null,
            new com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper<Advertisement>()
                .eq(Advertisement::getId, advId)
                .set(Advertisement::getAdvState, 0) // 0=下架/逻辑删除（C 端不可见）
    );
        log.info("广告逻辑删除(下架): id={}", advId);
    }

    /** R07-BUG-8修复: pageSize 统一上限 */
    private static int clampPageSize(int pageSize) {
        if (pageSize > 100) return 100;
        return Math.max(pageSize, 1);
    }
}
