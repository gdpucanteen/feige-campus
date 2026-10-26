package com.feige.v2.content.domain;

import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;

/**
 * 列表/信息流查询条件。
 *
 * <p>只描述"取哪一批候选"，不含任何权限字段：权限由 {@code ContentAccessPolicy} 逐条判定，
 * 因此客户端可以自由提交的只有板块、话题、作者与游标。
 *
 * @param tenantId 服务端签发的安全租户，跨校候选必须走审核视角的独立入口
 * @param cursor   不透明游标（由 {@code CursorCodec} 签发），禁止 offset
 */
public record ContentListQuery(Scope scope, long tenantId, PublicId authorId, PublicId boardId,
                               PublicId topicId, PublicId threadRootId, String cursor, int limit,
                               boolean includePinned, ContentType kind) {

    public ContentListQuery(Scope scope, long tenantId, PublicId authorId, PublicId boardId,
                            PublicId topicId, String cursor, int limit, boolean includePinned) {
        this(scope, tenantId, authorId, boardId, topicId, null, cursor, limit, includePinned, null);
    }

    public ContentListQuery(Scope scope, long tenantId, PublicId authorId, PublicId boardId,
                            PublicId topicId, String cursor, int limit, boolean includePinned, ContentType kind) {
        this(scope, tenantId, authorId, boardId, topicId, null, cursor, limit, includePinned, kind);
    }

    public enum Scope {
        /** 学校信息流。 */
        FEED,
        FOLLOWING,
        /** 用户主页列表：必须按 canList 过滤后再返回。 */
        AUTHOR_HOME,
        BOARD,
        TOPIC,
        /** 串文追加帖列表（V60 串文 v1）：thread_root_id 收窄，id 升序（UUIDv7 时间正序）。 */
        THREAD,
        /** 审核队列：仅审核视角可用。 */
        REVIEW_QUEUE,
        /** 学校热门流：近 14 天已发布内容按实时互动热度分倒序（score = 浏览 + 3×生效表态 + 5×在楼回复）。 */
        HOT
    }

    public ContentListQuery {
        if (scope == null) {
            throw ErrorCode.VALIDATION_FAILED.of("缺少列表范围");
        }
        if (tenantId < 0) {
            throw ErrorCode.VALIDATION_FAILED.of("租户非法: " + tenantId);
        }
        if (limit < 1 || limit > 100) {
            throw ErrorCode.VALIDATION_FAILED.of("页大小必须在 1~100，实际 " + limit);
        }
        if (scope == Scope.AUTHOR_HOME && authorId == null) {
            throw ErrorCode.VALIDATION_FAILED.of("用户主页列表必须指定作者");
        }
        if (scope == Scope.FOLLOWING && authorId == null) {
            throw ErrorCode.VALIDATION_FAILED.of("following scope requires viewer");
        }
        if (scope == Scope.BOARD && boardId == null) {
            throw ErrorCode.VALIDATION_FAILED.of("板块列表必须指定板块");
        }
        if (scope == Scope.TOPIC && topicId == null) {
            throw ErrorCode.VALIDATION_FAILED.of("话题列表必须指定话题");
        }
        if (scope == Scope.THREAD && threadRootId == null) {
            throw ErrorCode.VALIDATION_FAILED.of("串文列表必须指定串根");
        }
        if (scope != Scope.THREAD && threadRootId != null) {
            throw ErrorCode.VALIDATION_FAILED.of("只有串文列表携带串根");
        }
    }

    /** 串文追加帖列表（id 升序 = 时间正序，游标为"大于"语义由仓储实现）。 */
    public static ContentListQuery thread(long tenantId, PublicId threadRootId, String cursor, int limit) {
        return new ContentListQuery(Scope.THREAD, tenantId, null, null, null, threadRootId,
                cursor, limit, false, null);
    }

    public static ContentListQuery authorHome(long tenantId, PublicId authorId, String cursor, int limit) {
        return new ContentListQuery(Scope.AUTHOR_HOME, tenantId, authorId, null, null, cursor, limit, true);
    }

    public static ContentListQuery authorHome(long tenantId, PublicId authorId, String cursor, int limit,
                                              ContentType kind) {
        return new ContentListQuery(Scope.AUTHOR_HOME, tenantId, authorId, null, null, cursor, limit, true, kind);
    }

    public static ContentListQuery feed(long tenantId, String cursor, int limit) {
        return new ContentListQuery(Scope.FEED, tenantId, null, null, null, cursor, limit, true);
    }

    public static ContentListQuery feed(long tenantId, String cursor, int limit, ContentType kind) {
        return new ContentListQuery(Scope.FEED, tenantId, null, null, null, cursor, limit, true, kind);
    }

    /** 话题内容流：候选 = content_topic 关联的本校已发布内容，策略与 feed 同口径。 */
    public static ContentListQuery topic(long tenantId, PublicId topicId, String cursor, int limit) {
        return new ContentListQuery(Scope.TOPIC, tenantId, null, null,
                java.util.Objects.requireNonNull(topicId, "topicId"), cursor, limit, true);
    }

    public static ContentListQuery following(long tenantId, PublicId viewerId, String cursor, int limit) {
        return new ContentListQuery(Scope.FOLLOWING, tenantId,
                java.util.Objects.requireNonNull(viewerId, "viewerId"), null, null, cursor, limit, true);
    }

    /**
     * 学校热门流：候选 = 本租户近 14 天已发布内容，仓储层按实时热度分（浏览 + 3×生效表态 +
     * 5×在楼回复）倒序、id 决胜；策略逐条判定与时间序列表同口径（includePinned 无关——热门流
     * 不置顶，置顶帖留在时间线首位，不在这里二次霸榜）。
     */
    public static ContentListQuery hot(long tenantId, String cursor, int limit) {
        return new ContentListQuery(Scope.HOT, tenantId, null, null, null, cursor, limit, false);
    }

    public static ContentListQuery reviewQueue(long tenantId, String cursor, int limit) {
        return new ContentListQuery(Scope.REVIEW_QUEUE, tenantId, null, null, null, cursor, limit, false);
    }
}
