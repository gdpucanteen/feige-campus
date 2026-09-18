package com.feige.v2.content.application;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import com.feige.v2.contracts.access.AccessDecision;
import com.feige.v2.content.domain.Content;
import com.feige.v2.kernel.id.PublicId;

/**
 * 列表判定结果。
 *
 * <p>被拒条目<b>整条丢弃</b>而不是返回占位条目：占位条目会把"这个作者有多少条你看不到"
 * 变成可枚举信息。丢弃后的空洞由游标继续翻页补齐，因此游标必须来自存储层而不是过滤后的列表。
 *
 * @param decisions 全量候选的判定结果，供出口对"允许但需脱敏"的条目做正文/作者处理
 */
public record ContentListAccess(List<Content> allowed, Map<PublicId, AccessDecision> decisions) {

    public ContentListAccess {
        allowed = allowed == null ? List.of() : List.copyOf(allowed);
        decisions = decisions == null ? Map.of() : Map.copyOf(new LinkedHashMap<>(decisions));
    }

    public static ContentListAccess of(List<Content> candidates, Map<PublicId, AccessDecision> decided) {
        List<Content> kept = candidates.stream()
                .filter(content -> decided.get(content.id()) != null && decided.get(content.id()).allowed())
                .toList();
        return new ContentListAccess(kept, decided);
    }

    public int droppedCount() {
        return decisions.size() - allowed.size();
    }

    public AccessDecision decisionOf(PublicId contentId) {
        return decisions.get(contentId);
    }
}
