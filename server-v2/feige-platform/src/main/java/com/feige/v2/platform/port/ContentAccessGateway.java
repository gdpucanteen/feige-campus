package com.feige.v2.platform.port;

import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import com.feige.v2.contracts.access.AccessDecision;
import com.feige.v2.contracts.access.ContentVisibilitySnapshot;
import com.feige.v2.contracts.access.SchoolAccessPolicyMode;
import com.feige.v2.contracts.access.ViewerAccess;
import com.feige.v2.kernel.id.PublicId;

/**
 * 内容可见性判定端口（Task 9 的 content/identity 上下文实现）。
 *
 * <p>平台侧（媒体、审核、搜索、AI、通知、运营、评价）唯一允许的策略入口：
 * 本模块内**不得**出现"是否已认证 / 是否同校 / 是否管理员"的 if 判断，
 * 只能读取本端口返回的结论（{@link AccessDecision}）与下推条件（{@link PolicyFilter}）。
 *
 * <p>批量方法用于列表/搜索/AI 摘要场景，实现方必须以与单条判定相同的规则计算，
 * 否则会出现"详情挡得住、搜索挡不住"的旁路 —— 那正是 V1 的缺陷根因。
 */
public interface ContentAccessGateway {

    /** 单条判定：详情、分享、通知正文、AI 引用 alike 必须走这里。 */
    AccessDecision decide(ViewerAccess viewer, ContentVisibilitySnapshot snapshot);

    /** 批量判定：实现方不得因批量而放宽规则；缺失的 contentId 不出现在结果里。 */
    Map<PublicId, AccessDecision> decideBatch(ViewerAccess viewer, Collection<PublicId> contentIds);

    /** 读取内容固化的可见性快照（{@code content.policy_version} 等列）。 */
    Optional<ContentVisibilitySnapshot> visibilitySnapshot(PublicId contentId);

    /**
     * 生成检索侧下推条件。返回值必须只包含"该读者可命中的范围"，
     * 且携带判定所用的 {@code policyVersion}，供降级路径与索引重建比对。
     */
    PolicyFilter policyFilterFor(ViewerAccess viewer);

    /** 学校策略开关（{@code school.access_policy_mode}），仅用于展示与降级判定，不得参与本地 if 判定。 */
    SchoolAccessPolicyMode policyMode(long tenantId);

    /** 学校当前策略版本（{@code school.policy_version}）：写路径固化到内容/公告上，缓存 key 必带。 */
    long currentPolicyVersion(long tenantId);

    /** 作者展示快照 ID 解析：匿名内容必须返回别名，绝不返回真实作者 ID。 */
    List<PublicId> exposedAuthorIds(Collection<ContentVisibilitySnapshot> snapshots);
}
