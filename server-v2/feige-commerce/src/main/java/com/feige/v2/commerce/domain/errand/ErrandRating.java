package com.feige.v2.commerce.domain.errand;

import java.time.Instant;
import java.util.List;
import java.util.Objects;

import com.feige.v2.commerce.domain.support.Invariant;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;

/**
 * 跑腿订单双向评价事实（P0-1，append-only）。
 *
 * <p>不变量：
 * <ul>
 *   <li>星级 1–5；标签必须落在服务端封闭词表（按评价人视角分组），最多 5 个；</li>
 *   <li>不能自评（rater ≠ ratee）；一行事实一经落库不可修改；</li>
 *   <li>互不可见策略在服务层裁决（对方提交前或 7 天窗口未关闭前不下发），本域不存可见性状态。</li>
 * </ul>
 */
public record ErrandRating(
        PublicId ratingId,
        long tenantId,
        PublicId orderId,
        PublicId raterAccountId,
        PublicId rateeAccountId,
        RaterRole raterRole,
        int stars,
        List<String> tags,
        String comment,
        Instant createdAt) {

    public static final int STARS_MIN = 1;
    public static final int STARS_MAX = 5;
    /** 好评阈值：stars >= 此值记好评（4、5 星满意，1~3 星差评）。与 V115 回填口径一致。 */
    public static final int POSITIVE_STARS_THRESHOLD = 4;
    public static final int TAGS_MAX = 5;
    public static final int TAG_MAX_LENGTH = 32;
    public static final int COMMENT_MAX_LENGTH = 200;

    /** 发单人评价骑手的封闭标签词表（顺序即展示顺序）。 */
    public static final List<String> POSTER_TAGS =
            List.of("送得快", "包装完好", "态度好", "准时送达", "沟通顺畅");
    /** 骑手评价发单人的封闭标签词表。 */
    public static final List<String> RIDER_TAGS =
            List.of("取件方便", "描述准确", "态度好", "放码及时", "沟通顺畅");

    public enum RaterRole {
        POSTER, RIDER;

        public List<String> tagVocabulary() {
            return this == POSTER ? POSTER_TAGS : RIDER_TAGS;
        }
    }

    public ErrandRating {
        Objects.requireNonNull(ratingId, "ratingId");
        Objects.requireNonNull(orderId, "orderId");
        Objects.requireNonNull(raterAccountId, "raterAccountId");
        Objects.requireNonNull(rateeAccountId, "rateeAccountId");
        Objects.requireNonNull(raterRole, "raterRole");
        Objects.requireNonNull(createdAt, "createdAt");
        Invariant.check(tenantId > 0, ErrorCode.TENANT_CONTEXT_MISSING, "评价缺少学校租户");
        Invariant.check(!raterAccountId.equals(rateeAccountId), ErrorCode.VALIDATION_FAILED, "不能评价自己");
        Invariant.check(stars >= STARS_MIN && stars <= STARS_MAX,
                ErrorCode.VALIDATION_FAILED, "星级必须落在 1~5: " + stars);
        tags = tags == null ? List.of() : List.copyOf(tags);
        Invariant.check(tags.size() <= TAGS_MAX, ErrorCode.VALIDATION_FAILED,
                "标签最多 " + TAGS_MAX + " 个: " + tags.size());
        for (String tag : tags) {
            Objects.requireNonNull(tag, "tag");
            String trimmed = tag.strip();
            Invariant.check(!trimmed.isEmpty() && trimmed.length() <= TAG_MAX_LENGTH,
                    ErrorCode.VALIDATION_FAILED, "标签长度必须落在 1~" + TAG_MAX_LENGTH + ": " + trimmed);
            Invariant.check(raterRole.tagVocabulary().contains(trimmed),
                    ErrorCode.VALIDATION_FAILED, "标签不在服务端词表内: " + trimmed);
        }
        tags = tags.stream().map(String::strip).toList();
        if (comment != null) {
            comment = comment.strip();
            if (comment.isEmpty()) {
                comment = null;
            }
            Invariant.check(comment == null || comment.length() <= COMMENT_MAX_LENGTH,
                    ErrorCode.VALIDATION_FAILED, "评价内容最多 " + COMMENT_MAX_LENGTH + " 个字符");
        }
    }

    /** 逗号 join 的标签存储形态（与 VARCHAR(255) 列一一对应）。 */
    public String tagsJoined() {
        return tags.isEmpty() ? null : String.join(",", tags);
    }

    /** 好评/差评派生口径：星级落在好评阈值及以上即好评（写库 is_positive 列与好评率聚合共用此口径）。 */
    public boolean isPositive() {
        return stars >= POSITIVE_STARS_THRESHOLD;
    }
}
