package com.feige.service.domain.operation.service;

/**
 * 保存云端模板命令（pm-editor P1-6）。
 *
 * @param name        模板名称（1~60 字）
 * @param description 模板描述（可空，≤255 字）
 * @param schema      页面 schema JSON 文本（入库前由 PageTemplateService.validateSchema 校验归一）
 * @param thumbUrl    缩略图 URL（可空，≤500 字符）
 * @param schoolId    所属学校（null 视为 0=平台全局）
 * @param creatorId   创建人标识（对齐 PageBuilderController.actorId 约定）
 */
public record PageBuilderTemplateSaveCommand(
        String name,
        String description,
        String schema,
        String thumbUrl,
        Integer schoolId,
        String creatorId) {
}
