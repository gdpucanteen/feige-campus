package com.feige.service.domain.content.service;

import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.baomidou.mybatisplus.extension.service.IService;
import com.feige.service.domain.content.entity.Plate;

import java.util.List;

public interface PlateService extends IService<Plate> {

    /**
     * 创建板块
     */
    Plate createPlate(Plate plate);

    /**
     * 获取学校的板块列表
     */
    List<Plate> getPlateList(int schoolId, int cateId);

    /**
     * 获取板块详情
     */
    Plate getPlateInfo(String plateId);

    /**
     * 关注/取消关注板块
     */
    boolean toggleJoin(String plateId, String userId);

    /**
     * 判断用户是否关注了板块
     */
    boolean isJoin(String plateId, String userId);

    /**
     * 分页查询板块（管理后台）
     */
    Page<Plate> pagePlates(int pageNum, int pageSize, Integer schoolId, String keyword);
}
