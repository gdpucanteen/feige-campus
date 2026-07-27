package com.feige.service.domain.content.service.impl;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.baomidou.mybatisplus.extension.service.impl.ServiceImpl;
import com.feige.common.exception.BusinessException;
import com.feige.common.result.ErrorCode;
import com.feige.service.domain.content.entity.Inform;
import com.feige.service.domain.content.mapper.InformMapper;
import com.feige.service.domain.content.service.InformService;
import org.springframework.transaction.annotation.Transactional;
import com.feige.common.utils.IdUtils;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.time.LocalDateTime;

/**
 * 举报服务实现
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class InformServiceImpl extends ServiceImpl<InformMapper, Inform> implements InformService {

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void submitInform(Inform inform) {
        inform.setInformId(IdUtils.generateId());
        inform.setState(0); // 待处理
        inform.setCreateTime(LocalDateTime.now());
        inform.setUpdateTime(LocalDateTime.now());
        save(inform);
        log.info("举报提交成功: informId={}, targetId={}", inform.getInformId(), inform.getTargetId());
    }

    @Override
    public Page<Inform> pageInforms(int page, int pageSize, Integer schoolId, Integer state) {
        LambdaQueryWrapper<Inform> wrapper = new LambdaQueryWrapper<>();
        if (schoolId != null && schoolId > 0) {
            wrapper.eq(Inform::getSchoolId, schoolId);
        }
        if (state != null) {
            wrapper.eq(Inform::getState, state);
        }
        wrapper.orderByDesc(Inform::getCreateTime);
        return page(new Page<>(page, pageSize), wrapper);
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void handleInform(String informId, int state, String handlerId) {
        // 修复: 验证state在合法范围内 (0=待处理, 1=已处理, 2=已驳回)
        if (state < 0 || state > 2) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "无效的处理状态");
        }
        Inform inform = getById(informId);
        if (inform == null) {
            throw new BusinessException(ErrorCode.NOT_FOUND, "举报记录不存在");
        }
        // 修复: 使用CAS原子UPDATE防止并发重复处理
        // Bug#92修复: IService.update(Wrapper)返回boolean而非int，改用baseMapper.update获取影响行数
        int affected = baseMapper.update(null, new com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper<Inform>()
                .eq(Inform::getInformId, informId)
                .ne(Inform::getState, state)
                .set(Inform::getState, state)
                .set(Inform::getUpdateTime, LocalDateTime.now()));
        if (affected == 0) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "举报记录状态未变更或已处理");
        }
        log.info("举报处理完成: informId={}, state={}, handler={}", informId, state, handlerId);
    }
}
