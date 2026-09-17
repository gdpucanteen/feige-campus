package com.feige.service.domain.operation.service;

import com.feige.common.result.PageResult;
import com.feige.service.domain.operation.entity.PageBuilderTemplate;

/**
 * 页面装修云端模板库 Service（pm-editor P1-6）
 *
 * 可见性口径（与 PageTemplateServiceImpl.addSchoolScope 对齐）：
 * 平台级管理员（schoolId null/0）可见全部；学校管理员可见 官方 + 全局(school_id≤0) + 本校 + 本人创建。
 */
public interface PageTemplateLibraryService {

    /**
     * 分页列出当前管理员可见的模板（官方 + 本校 + 我的），支持名称/描述关键字搜索。
     */
    PageResult<PageBuilderTemplate> listTemplates(Integer schoolId, String creatorId, String keyword, int page, int pageSize);

    /**
     * 模板详情。不存在或不可见时抛 NOT_FOUND（不泄露其他学校模板存在性）。
     */
    PageBuilderTemplate getTemplate(long id, Integer schoolId);

    /**
     * 保存为云端模板。schema 先经 {@link PageTemplateService#validateSchema(String)} 校验归一后入库。
     */
    PageBuilderTemplate saveTemplate(PageBuilderTemplateSaveCommand command);

    /**
     * 删除模板。仅创建者或平台级管理员（schoolId null/0）可删除，其余抛 FORBIDDEN。
     */
    void deleteTemplate(long id, Integer schoolId, String actorId);
}
