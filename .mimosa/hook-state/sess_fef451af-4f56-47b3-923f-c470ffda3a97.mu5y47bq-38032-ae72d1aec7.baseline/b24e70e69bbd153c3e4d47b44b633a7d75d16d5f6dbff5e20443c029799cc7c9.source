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
     * 获取指定用户已加入且仍启用的板块（供个人主页使用）。
     */
    List<Plate> getMyPlates(String userId);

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
     * 收尾修复(r02 BUG-33配套): 批量查询用户已关注的板块ID集合（供列表回填 joined 字段）。
     * 查询 bbs_userplate；异常时降级返回空集合，不阻断列表渲染。
     */
    java.util.Set<String> getJoinedPlateIds(String userId, java.util.Collection<String> plateIds);

    /**
     * 分页查询板块（管理后台）
     */
    Page<Plate> pagePlates(int pageNum, int pageSize, Integer schoolId, String keyword);

    /**
     * DIMC-07修复(dim-consistency A-7): 按事实源（bbs_content / bbs_userplate 聚合）
     * 对账回填 bbs_plate 的 contentNum/upNum/downNum/userNum（历史"死计数"修复）。
     * 单条原子 UPDATE，幂等可重入；返回实际发生变化的板块行数。
     * 周期调度见 PlateServiceImpl#reconcilePlateCountersScheduled（ShedLock 互斥）。
     */
    int reconcileCountersFromFactSource();
}
