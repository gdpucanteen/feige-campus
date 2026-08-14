package com.feige.service.domain.user.service;

import com.feige.service.domain.user.entity.InfoCard;

import java.util.List;

/**
 * 信息卡片服务（user 限界上下文）
 * 对外暴露信息卡片的查询能力，供其他限界上下文通过服务调用，
 * 避免跨上下文直接访问 InfoCardMapper。
 */
public interface InfoCardService {

    /**
     * 按学校与可选类型查询信息卡片列表（按创建时间倒序）
     *
     * @param schoolId 学校ID
     * @param kind     卡片类型，为 null 时不过滤
     */
    List<InfoCard> listBySchool(Integer schoolId, Integer kind);

    /**
     * B-8: 新增信息卡片
     */
    InfoCard create(InfoCard infoCard);

    /**
     * B-8: 更新信息卡片
     */
    void update(Integer id, InfoCard infoCard);

    /**
     * B-8: 删除信息卡片
     */
    void delete(Integer id);
}
