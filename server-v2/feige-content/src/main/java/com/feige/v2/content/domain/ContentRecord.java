package com.feige.v2.content.domain;

import java.time.Instant;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;

import com.feige.v2.contracts.access.ContentVisibilitySnapshot;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;

/**
 * 内容的持久化形态（聚合与存储之间的唯一搬运结构）。
 *
 * <p>不变式在此集中校验：可见性快照必须指向同一条内容、同一所学校，
 * 否则历史数据错位会让策略用错学校的闸门。跨租户装配错误必须在构造期炸掉。
 */
public record ContentRecord(
        PublicId id,
        long tenantId,
        PublicId authorId,
        ContentType type,
        PublicId boardId,
        String title,
        Set<PublicId> topicIds,
        List<MediaRef> media,
        String body,
        PublicId repostOf,
        String repostNote,
        LostAndFoundInfo lostAndFound,
        ContentVisibilitySnapshot visibility,
        ContentStatus status,
        ReviewRecord review,
        long revision,
        boolean pinned,
        boolean collapsed,
        Instant createdAt,
        Instant updatedAt,
        Instant publishedAt,
        Instant submittedAt,
        Instant deletedAt,
        PublicId deletedBy,
        long lockVersion,
        Instant scheduledAt,
        Instant publishAt,
        List<String> pollOptions,
        PublicId threadRootId,
        Instant reviewDueAt,
        MachineDecision machineDecision,
        Instant machineScannedAt,
        String machineReason,
        Instant featuredAt) {

    /**
     * 投票帖的选项数下限（Threads 口径：2 项起才有选择意义）。
     */
    public static final int MIN_POLL_OPTIONS = 2;
    /** 投票帖的选项数上限：移动端一屏可读的极限。 */
    public static final int MAX_POLL_OPTIONS = 4;
    /** 单个选项文案上限：与 {@code content_poll_option.label} 列宽一致。 */
    public static final int MAX_POLL_OPTION_CODE_POINTS = 64;

    /**
     * 标题的契约上限（码点）：{@code Content.title} / {@code ContentCreateRequest.title} /
     * {@code ContentUpdateRequest.title} 都是 maxLength 120，写路径一律按它拒。
     */
    public static final int MAX_TITLE_CODE_POINTS = 120;

    /**
     * 标题的**存储**上限（码点）：{@code content.title} 列宽 200。
     *
     * <p>记录形态按列宽把，而不是按契约的 120 把：V1 的 {@code bbs_content.title} 同样是
     * VARCHAR(200)，Task 14 的 ETL 会把 121~200 字的存量标题喂进来。若在读取路径上按 120 拒，
     * 那一行内容会**每次读都抛 VALIDATION_FAILED**——把一条数据映射问题升级成整帖不可读，
     * 而它本该只是导入侧的一个裁决（超长是截断、拒绝还是加迁移列，归 Task 14 定口径）。
     */
    public static final int MAX_TITLE_STORAGE_CHARS = 200;

    /** 全空白标题归一为 null；聚合编辑与记录构造共用这一条口径。 */
    public static String normalizeTitle(String title) {
        return title == null || title.isBlank() ? null : title;
    }

    public ContentRecord {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(type, "type");
        Objects.requireNonNull(authorId, "authorId");
        Objects.requireNonNull(visibility, "visibility");
        Objects.requireNonNull(status, "status");
        Objects.requireNonNull(createdAt, "createdAt");
        Objects.requireNonNull(updatedAt, "updatedAt");
        topicIds = topicIds == null ? Set.of() : Set.copyOf(new LinkedHashSet<>(topicIds));
        media = media == null ? List.of() : List.copyOf(media);
        pollOptions = pollOptions == null ? List.of() : List.copyOf(pollOptions);
        // 选项的数量/互异/归属校验在写路径（NewContent 构造期调 normalizePollOptions）。
        // 这里刻意不校验：本记录同时承担存储恢复（feed/主页/话题全部列表路径都会过它），
        // 一条选项缺失的历史行（迁移/E2E 残留）曾让整个列表 500——读侧容忍、渲染层
        // （pollStateOf rows 为空 → 无投票卡）已优雅降级。
        // threadRootId 同口径只做归一（指向自身的视为根）：写路径归属闸在应用服务。
        if (id.equals(threadRootId)) {
            threadRootId = null;
        }
        // 机审标签只是给人看的解释文本，空白串与"没有事实"同义。
        machineReason = machineReason == null || machineReason.isBlank() ? null : machineReason.trim();
        // 全空白标题等同于没有标题：契约把 title 定为可选，客户端清空输入框不该留下一个空格串。
        title = title == null || title.isBlank() ? null : title;
        if (title != null && title.codePointCount(0, title.length()) > MAX_TITLE_STORAGE_CHARS) {
            throw ErrorCode.VALIDATION_FAILED.of("标题超过 content.title 列宽 " + MAX_TITLE_STORAGE_CHARS + " 字");
        }
        if (!id.equals(visibility.contentId())) {
            throw ErrorCode.VALIDATION_FAILED.of("可见性快照与内容 ID 不一致: " + id);
        }
        if (visibility.contentSchoolId() != tenantId) {
            throw ErrorCode.TENANT_MISMATCH.of("可见性快照学校 " + visibility.contentSchoolId()
                    + " 与内容学校 " + tenantId + " 不一致");
        }
        if (revision < 1 || lockVersion < 1) {
            throw ErrorCode.VALIDATION_FAILED.of("版本号必须 >= 1");
        }
        if (status.deleted() && deletedAt == null) {
            throw ErrorCode.VALIDATION_FAILED.of("删除状态必须记录删除时间");
        }
        if (status.published() && publishedAt == null) {
            throw ErrorCode.VALIDATION_FAILED.of("已发布状态必须记录发布时间");
        }
        if (type.requiresSourceContent() != (repostOf != null)) {
            throw ErrorCode.VALIDATION_FAILED.of("转发引用与内容类型不匹配");
        }
        if (body == null) {
            throw ErrorCode.VALIDATION_FAILED.of("正文列不得为空（草稿写空串）");
        }
    }

    /**
     * 投票选项的单一口径：只有 POLL 允许携带，且必须 2~4 项、互异（去空白后比对）、单项 ≤64 码点。
     * 选项随内容固化，发布后不可变——改选项等于换一个投票，客户端应发新帖。
     */
    public static List<String> normalizePollOptions(ContentType type, List<String> raw) {
        List<String> options = raw == null ? List.of()
                : raw.stream().map(String::trim).filter(s -> !s.isEmpty()).toList();
        if (type == ContentType.POLL) {
            if (options.size() < MIN_POLL_OPTIONS || options.size() > MAX_POLL_OPTIONS) {
                throw ErrorCode.VALIDATION_FAILED.of("投票帖必须携带 " + MIN_POLL_OPTIONS + "~"
                        + MAX_POLL_OPTIONS + " 个选项，实际 " + options.size());
            }
            for (String option : options) {
                if (option.codePointCount(0, option.length()) > MAX_POLL_OPTION_CODE_POINTS) {
                    throw ErrorCode.VALIDATION_FAILED.of("投票选项超过 " + MAX_POLL_OPTION_CODE_POINTS + " 字");
                }
            }
            if (new LinkedHashSet<>(options).size() != options.size()) {
                throw ErrorCode.VALIDATION_FAILED.of("投票选项不能重复");
            }
            return List.copyOf(options);
        }
        if (!options.isEmpty()) {
            throw ErrorCode.VALIDATION_FAILED.of("只有投票帖可以携带选项: " + type);
        }
        return List.of();
    }
}
