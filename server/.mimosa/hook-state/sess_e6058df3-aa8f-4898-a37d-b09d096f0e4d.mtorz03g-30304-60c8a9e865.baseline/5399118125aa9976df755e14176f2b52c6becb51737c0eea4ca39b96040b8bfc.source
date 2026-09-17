package com.feige.service.domain.content.service;

import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.baomidou.mybatisplus.extension.service.IService;
import com.feige.service.domain.content.entity.Inform;

/**
 * 举报服务接口
 */
public interface InformService extends IService<Inform> {

    /** 提交举报 */
    void submitInform(Inform inform);

    /** 分页查询举报列表 */
    Page<Inform> pageInforms(int page, int pageSize, Integer schoolId, Integer state);

    /** 处理举报 */
    void handleInform(String informId, int state, String handlerId);
}
