package com.feige.service.domain.user.service.impl;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.feige.service.domain.user.entity.InfoCard;
import com.feige.service.domain.user.mapper.InfoCardMapper;
import com.feige.service.domain.user.service.InfoCardService;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.util.List;

/**
 * 信息卡片服务实现（user 限界上下文）
 */
@Service
@RequiredArgsConstructor
public class InfoCardServiceImpl implements InfoCardService {

    private final InfoCardMapper infoCardMapper;

    @Override
    public List<InfoCard> listBySchool(Integer schoolId, Integer kind) {
        LambdaQueryWrapper<InfoCard> wrapper = new LambdaQueryWrapper<InfoCard>()
                .eq(InfoCard::getSchoolId, schoolId);
        if (kind != null) {
            wrapper.eq(InfoCard::getKind, kind);
        }
        wrapper.orderByDesc(InfoCard::getCreateTime);
        return infoCardMapper.selectList(wrapper);
    }
}
