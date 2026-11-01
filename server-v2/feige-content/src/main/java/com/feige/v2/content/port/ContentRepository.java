package com.feige.v2.content.port;

import java.util.List;
import java.util.Optional;

import com.feige.v2.content.domain.Content;
import com.feige.v2.content.domain.ContentListQuery;
import com.feige.v2.content.domain.ContentRecord;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.pagination.CursorPage;

/**
 * 内容仓储端口。实现方（infrastructure）必须按 {@code lockVersion} 做 CAS 更新。
 *
 * <p>列表查询返回的是"存储候选"，尚未过访问策略：过滤发生在应用层，
 * 因此实现方必须按游标稳定排序（创建时间 + ID 倒序）并回填 {@code nextCursor}，
 * 保证被策略丢弃的条目不会导致翻页漏读。
 */
public interface ContentRepository {

    void insert(ContentRecord record);

    /**
     * @param expectedLockVersion CAS 条件；不匹配时抛 {@code OPTIMISTIC_LOCK_CONFLICT}
     */
    void update(Content content, long expectedLockVersion);

    Optional<Content> findById(PublicId id);

    Optional<ContentRecord> findRecordById(PublicId id);

    List<Content> findByIds(List<PublicId> ids);

    CursorPage<Content> list(ContentListQuery query);

    /**
     * 作者中心读模型：与 {@link #list} 同一套候选/游标规则，但返回仍带标题、正文与审核结论的
     * {@link ContentRecord}——内容聚合刻意不暴露正文，作者自己的「我的帖子」需要这些事实。
     *
     * <p>默认实现抛错而不是退化成 {@link #list}：后者没有正文，静默降级会得到一个
     * 「只有状态的空列表」。真实实现必须显式覆写；测试替身按需覆写。
     */
    default CursorPage<ContentRecord> listRecords(ContentListQuery query) {
        throw new UnsupportedOperationException("listRecords is not implemented by " + getClass().getSimpleName());
    }

    /**
     * 热门流候选（{@link ContentListQuery.Scope#HOT}）：与 {@link #list} 同口径收窄
     * （本租户 + 已发布），额外限近 14 天发布窗口，按实时互动热度分倒序、id 决胜分页。
     * 热度分表达式与 {@code JooqContentEngagementQuery} 同公式（浏览 + 3×生效表态 + 5×在楼回复），
     * 只是在这里对候选集整算——镜像 score 是索引时点快照，热门流必须用实时分否则恒等时间序。
     */
    CursorPage<ScoredContent> hotList(ContentListQuery query);

    /** 热门流候选行：内容聚合 + 该页排序所用的实时热度分（出口投影后随 item 下发）。 */
    record ScoredContent(Content content, long hotScore) {
    }

    /** 策略版本变更后按学校批量重算/重索引时使用；实现方必须游标化，禁止一次性全表加载。 */
    CursorPage<Content> listStalePolicyVersion(long tenantId, long beforePolicyVersion, String cursor, int limit);

    /**
     * 定时发布到期扫描（跨租户）：过审持有中（UNDER_REVIEW + review_outcome=APPROVED）且
     * publish_at ≤ {@code now} 的行，按 publish_at 升序限量返回；多副本由调用方 CAS 裁决。
     */
    List<ContentRecord> dueScheduledPublish(java.time.Instant now, int limit);

    /**
     * 投票帖的固化选项行（含存储生成的选项 ID，按 option_index 升序）；非投票帖为空列表。
     * 聚合记录只携带标签文案——选项 ID 是存储层事实，投票与读出口经本方法取用。
     */
    List<PollOptionRow> pollOptionsOf(PublicId contentId);

    /** 投票选项的存储投影：{@code optionIndex} 是展示顺序（0 起）。 */
    record PollOptionRow(PublicId optionId, int optionIndex, String label) {
    }
}
