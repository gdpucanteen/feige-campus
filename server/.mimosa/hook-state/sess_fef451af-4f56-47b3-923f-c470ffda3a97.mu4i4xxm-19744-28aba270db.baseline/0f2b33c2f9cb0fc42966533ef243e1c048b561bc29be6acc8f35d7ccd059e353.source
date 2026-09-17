package com.feige.service.domain.operation.service;

/**
 * 真机预览 schema（pm-editor P1-7）。
 *
 * 返回当前草稿的 schema；页面尚无任何草稿修订时回退已发布版，再回退 schema 列。
 * 小程序动态页通过 debug 参数消费：pages/dynamic/index?key=<pageKey>&preview=1
 * （mini 侧消费另行实施，本记录仅作为 ADMIN 端点返回契约）。
 *
 * @param pageId     页面 ID
 * @param pageName   页面名称
 * @param pageKey    页面 key
 * @param source     schema 来源：draft（当前草稿修订）/ published（已发布修订）/ legacy（页面列）
 * @param revisionId schema 对应的修订 ID（legacy 回退时为 null）
 * @param schema     页面 schema JSON 文本
 */
public record PagePreviewSchema(
        long pageId,
        String pageName,
        String pageKey,
        String source,
        Long revisionId,
        String schema) {

    public static final String SOURCE_DRAFT = "draft";
    public static final String SOURCE_PUBLISHED = "published";
    public static final String SOURCE_LEGACY = "legacy";
}
