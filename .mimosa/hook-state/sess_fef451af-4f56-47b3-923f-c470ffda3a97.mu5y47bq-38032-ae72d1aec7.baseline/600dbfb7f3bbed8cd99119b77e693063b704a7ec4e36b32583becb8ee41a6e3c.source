package com.feige.service.domain.user.service.impl;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.feige.service.domain.user.entity.InfoCard;
import com.feige.service.domain.user.mapper.InfoCardMapper;
import com.feige.service.domain.user.service.InfoCardService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.util.List;

/**
 * 信息卡片服务实现（user 限界上下文）
 */
@Slf4j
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

    @Override
    public InfoCard create(InfoCard infoCard) {
        if (infoCard.getIsShow() == null) {
            infoCard.setIsShow(1);
        }
        if (infoCard.getSortOrder() == null) {
            infoCard.setSortOrder(0);
        }
        infoCardMapper.insert(infoCard);
        log.info("信息卡片创建: id={}, title={}", infoCard.getId(), infoCard.getTitle());
        return infoCard;
    }

    @Override
    public void update(Integer id, InfoCard infoCard) {
        infoCard.setId(id);
        infoCardMapper.updateById(infoCard);
        log.info("信息卡片更新: id={}", id);
    }

    @Override
    public void delete(Integer id) {
        infoCardMapper.deleteById(id);
        log.info("信息卡片删除: id={}", id);
    }
}
