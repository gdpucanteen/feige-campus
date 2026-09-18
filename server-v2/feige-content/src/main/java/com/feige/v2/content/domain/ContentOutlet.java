package com.feige.v2.content.domain;

/**
 * 正文类出口清单（主执行文档 §5.2 的八条 + 转发附言）。
 *
 * <p>把出口枚举化而不是让各模块自由传字符串，是为了让"新增一个出口"必须在代码里显式登记：
 * 每个出口都要求一个 {@code OutletProjection}，漏判策略会在编译期暴露。
 */
public enum ContentOutlet {

    /** 内容详情。 */
    DETAIL,
    /** 列表 / 信息流 / 用户主页摘要。 */
    LIST,
    /** 搜索摘要（含 ES 与 SQL 降级两条链路）。 */
    SEARCH_SUMMARY,
    /** 分享视图。 */
    SHARE,
    /** 评论与楼中楼回复。 */
    COMMENT_THREAD,
    /** 通知正文。 */
    NOTIFICATION_BODY,
    /** WebSocket / SSE 推送正文。 */
    REALTIME_BODY,
    /** AI 摘要 / RAG 输入。 */
    AI_SUMMARY,
    /** 转发附言。 */
    REPOST_NOTE;

    public boolean bodyBearing() {
        return this != LIST;
    }
}
