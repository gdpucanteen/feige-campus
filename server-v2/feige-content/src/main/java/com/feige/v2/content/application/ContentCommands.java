package com.feige.v2.content.application;

import java.util.List;
import java.util.Objects;

import com.feige.v2.content.domain.ContentRecord;
import com.feige.v2.content.domain.ContentType;
import com.feige.v2.content.domain.LostAndFoundInfo;
import com.feige.v2.content.domain.MediaRef;
import com.feige.v2.contracts.access.ContentVisibilitySnapshot.Visibility;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;

/**
 * 内容写命令。
 *
 * <p>命令里没有 contentId、status、authorId、schoolId、policyVersion：
 * 这些一律由服务端上下文与状态机推导，客户端可提交的只有"内容本身"和可见性意图。
 */
public final class ContentCommands {

    private ContentCommands() {
    }

    /** 发布/存草稿共用一个命令：草稿态由 {@link ContentType#DRAFT} 表达，而不是一个布尔开关。 */
    public record Publish(ContentType type, PublicId boardId, String title, List<PublicId> topicIds, String body,
                          List<MediaRef> media, Visibility visibility, boolean anonymous,
                          LostAndFoundInfo lostAndFound, java.time.Instant scheduledAt, List<String> pollOptions,
                          PublicId threadRootId, com.feige.v2.content.domain.PartyFacts partyFacts) {

        /** 兼容既有调用（不携带投票选项与串根，也不携带组局事实）。 */
        public Publish(ContentType type, PublicId boardId, String title, List<PublicId> topicIds, String body,
                       List<MediaRef> media, Visibility visibility, boolean anonymous,
                       LostAndFoundInfo lostAndFound, java.time.Instant scheduledAt) {
            this(type, boardId, title, topicIds, body, media, visibility, anonymous, lostAndFound,
                    scheduledAt, List.of(), null, null);
        }

        /** 兼容既有调用（不携带投票选项与串根）。 */
        public Publish(ContentType type, PublicId boardId, String title, List<PublicId> topicIds, String body,
                       List<MediaRef> media, Visibility visibility, boolean anonymous,
                       LostAndFoundInfo lostAndFound, java.time.Instant scheduledAt, List<String> pollOptions) {
            this(type, boardId, title, topicIds, body, media, visibility, anonymous, lostAndFound,
                    scheduledAt, pollOptions, null, null);
        }

        /** 兼容既有调用（不携带组局事实）。 */
        public Publish(ContentType type, PublicId boardId, String title, List<PublicId> topicIds, String body,
                       List<MediaRef> media, Visibility visibility, boolean anonymous,
                       LostAndFoundInfo lostAndFound, java.time.Instant scheduledAt, List<String> pollOptions,
                       PublicId threadRootId) {
            this(type, boardId, title, topicIds, body, media, visibility, anonymous, lostAndFound,
                    scheduledAt, pollOptions, threadRootId, null);
        }

        public Publish {
            Objects.requireNonNull(type, "type");
            Objects.requireNonNull(visibility, "visibility");
            topicIds = topicIds == null ? List.of() : List.copyOf(topicIds);
            media = media == null ? List.of() : List.copyOf(media);
            pollOptions = pollOptions == null ? List.of()
                    : List.copyOf(pollOptions.stream().map(String::trim).filter(s -> !s.isEmpty()).toList());
            body = body == null ? "" : body;
            if (!type.supportsMedia() && !media.isEmpty()) {
                throw ErrorCode.MEDIA_REJECTED.of("内容类型 " + type + " 不允许携带媒体");
            }
            if (type.isDraftWorkspace() && body.isBlank()) {
                // 允许空草稿：用户可能只建了个标题就退出。
            } else if (!type.isDraftWorkspace() && body.isBlank()) {
                throw ErrorCode.VALIDATION_FAILED.of("正文不能为空");
            }
            if (body.codePointCount(0, body.length()) > 20_000) {
                throw ErrorCode.VALIDATION_FAILED.of("正文超过 20000 字");
            }
            if (topicIds.size() > 10) {
                throw ErrorCode.VALIDATION_FAILED.of("话题数量上限 10");
            }
            // scheduledAt 的"未来 / ≤30 天 / 仅 requireReview 类型"校验在 Content.create（单一规则源）
            // 投票选项的 2~4/互异/长度校验同样在 ContentRecord（单一规则源），这里不复制第二份
            // 组局事实与类型的配对闸（PartyFacts 自身的地点/容量/截止校验在 PartyFacts 构造期）：
            // PARTY 缺事实 = 字段语义不完整（失物招领缺 LostAndFoundInfo 同一口径）；
            // 非 PARTY 带事实 = 客户端把组局字段混进别的类型，收下即静默丢弃。
            if (type == ContentType.PARTY && partyFacts == null) {
                throw ErrorCode.VALIDATION_FAILED.of("组局必须携带组局事实（时间/地点/人数上限）");
            }
            if (type != ContentType.PARTY && partyFacts != null) {
                throw ErrorCode.VALIDATION_FAILED.of("只有组局可以携带组局事实: " + type);
            }
            // P1-2 匿名互斥：组局是线下见面场景，组织者匿名 = 信任/安全缺口（报名者无从预判
            // 组织者）；投票公示口径与匿名并存亦无产品依据。命令构造期如实 400，前端同步禁用
            // 组合入口（publish 页匿名开关对 PARTY/POLL 关闭）。治理侧实名可追溯不受影响。
            if (anonymous && (type == ContentType.PARTY || type == ContentType.POLL)) {
                throw ErrorCode.VALIDATION_FAILED.of("匿名发布不适用于组局/投票");
            }
        }
    }

    /**
     * 部分编辑：每一项 {@code null} 都是"不改写"，与各 REST PATCH 的缺省语义一致。
     * 想清空标题要显式传空串（会被归一为 null），清空正文只对草稿类型开放且同样要显式传空串。
     */
    public record Edit(String body, List<MediaRef> media, List<PublicId> topicIds, String title) {

        public Edit {
            media = media == null ? null : List.copyOf(media);
            topicIds = topicIds == null ? null : List.copyOf(topicIds);
            if (body != null && body.codePointCount(0, body.length()) > 20_000) {
                throw ErrorCode.VALIDATION_FAILED.of("正文超过 20000 字");
            }
            if (title != null && title.codePointCount(0, title.length()) > ContentRecord.MAX_TITLE_CODE_POINTS) {
                throw ErrorCode.VALIDATION_FAILED.of("标题超过 " + ContentRecord.MAX_TITLE_CODE_POINTS + " 字");
            }
        }
    }

    /** 转发：附言是新的正文字节，必须与源内容分别过一次策略。 */
    public record Repost(PublicId sourceContentId, String note, PublicId boardId, List<PublicId> topicIds,
                         List<MediaRef> media, Visibility visibility, boolean anonymous) {

        public Repost {
            Objects.requireNonNull(sourceContentId, "sourceContentId");
            visibility = Objects.requireNonNull(visibility, "visibility");
            note = note == null ? "" : note;
            topicIds = topicIds == null ? List.of() : List.copyOf(topicIds);
            media = media == null ? List.of() : List.copyOf(media);
            if (note.isBlank()) {
                throw ErrorCode.VALIDATION_FAILED.of("转发必须填写附言");
            }
            if (note.codePointCount(0, note.length()) > 2_000) {
                throw ErrorCode.VALIDATION_FAILED.of("转发附言超过 2000 字");
            }
        }
    }

    /** 审核结论命令：审核人、原因、证据类型缺一不可。 */
    public record Review(PublicId reviewerId, String reason, boolean approved,
                         com.feige.v2.content.domain.ReviewRecord.EvidenceType evidenceType,
                         boolean notifyAuthor) {

        public Review(PublicId reviewerId, String reason, boolean approved,
                      com.feige.v2.content.domain.ReviewRecord.EvidenceType evidenceType) {
            this(reviewerId, reason, approved, evidenceType, true);
        }

        public Review {
            Objects.requireNonNull(reviewerId, "reviewerId");
            Objects.requireNonNull(evidenceType, "evidenceType");
            if (reason == null || reason.isBlank()) {
                throw ErrorCode.VALIDATION_FAILED.of("审核结论必须记录原因");
            }
        }
    }
}
