package com.feige.service.domain.operation.service;

import com.baomidou.mybatisplus.extension.service.IService;
import com.feige.common.result.PageResult;
import com.feige.service.domain.operation.entity.PageTemplate;
import com.feige.service.domain.operation.entity.PageTemplateRevision;

import java.util.List;

public interface PageTemplateService extends IService<PageTemplate> {

    /**
     * 获取所有页面列表
     */
    List<PageTemplate> listAll(Integer schoolId);

    /**
     * 获取页面详情 (修复: 原方法名与IService.getById冲突导致无限递归)
     */
    PageTemplate getPageById(Long id, Integer schoolId);

    /**
     * 保存页面（新建或更新）
     */
    PageTemplate savePage(PageTemplate pageTemplate);

    /**
     * 删除页面
     */
    void deleteById(Long id, Integer schoolId);

    /**
     * 发布页面
     */
    void publish(Long id, Integer schoolId);

    /**
     * 根据pageKey获取已发布的页面
     */
    PageTemplate getPublishedByKey(String pageKey, Integer schoolId);

    PageTemplateDraftResult saveDraft(PageTemplateDraftCommand command);

    PageTemplateReleaseResult publish(PageTemplatePublishCommand command);

    PageResult<PageTemplateRevision> listVersions(long templateId, int page, int pageSize, Integer schoolId);

    PageTemplateRevision getVersion(long templateId, long revisionId, Integer schoolId);

    PageTemplateDraftResult rollback(PageTemplateRollbackCommand command);

    /**
     * schema 校验与归一（pm-editor P1-6）：云端模板库与页面保存共用同一入口。
     * 返回 canonical 后的 schema JSON；非法/超限（500KB、100 块、未知类型、不安全 URL 等）抛 VALIDATION_ERROR。
     * 该方法为前端 packages/page-renderer-schema parsePageSchema 的服务端等价实现。
     */
    String validateSchema(String schema);

    /**
     * 真机预览 schema（pm-editor P1-7）：返回当前草稿修订；
     * 无任何草稿修订时回退已发布修订，再回退页面 schema 列。页面不存在抛 NOT_FOUND。
     */
    PagePreviewSchema getPreviewSchema(long id, Integer schoolId);
}
