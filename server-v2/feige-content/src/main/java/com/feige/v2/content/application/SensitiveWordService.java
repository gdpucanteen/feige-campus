package com.feige.v2.content.application;

import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

import com.feige.v2.content.port.SensitiveWordRepository;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;

/**
 * 本地敏感词库管理用例（V82 fail-safe 内容过滤）：列表、批量添加、启停、删除。
 *
 * <p>词表是发布链路本地判定的输入，管理动作的正确性直接影响线上过滤行为，因此这里收口三件事：
 * <ul>
 *   <li><b>词形状归一</b>：trim + 2~64 字（与契约 {@code AdminSensitiveWordAddRequest} 同源），
 *       1 字词的 contains 匹配会命中到无法解释的粒度（"的""了"全命中），服务端直接拒绝；</li>
 *   <li><b>批量幂等</b>：同请求内去重、与库内既有词去重——重复词如实回告（{@code duplicateWords}），
 *       不报错也不悄悄吞掉；单次批量上限 200（契约同源）；</li>
 *   <li><b>租户隔离</b>：所有读写都带调用方的 tenantId 谓词，行 ID 只在本租户内可见
 *       （跨租户 ID 一律按"不存在"处理）。</li>
 * </ul>
 *
 * <p>对外只暴露本类的 {@link WordView} 投影，不把仓储端口类型漏给交付层
 * （web 层禁止依赖 *Repository 形状的类，见架构门禁）；审计（operation_audit）
 * 由交付层控制器登记——本服务只负责词表事实本身。
 */
public final class SensitiveWordService {

    /** 与契约 {@code AdminSensitiveWordAddRequest.words[].minLength} 同源；改一边必须改另一边。 */
    public static final int WORD_MIN_LENGTH = 2;

    /** 与契约 {@code AdminSensitiveWordAddRequest.words[].maxLength} 同源；DB 列同宽 VARCHAR(64)。 */
    public static final int WORD_MAX_LENGTH = 64;

    /** 与契约 {@code AdminSensitiveWordAddRequest.words.maxItems} 同源；一次批量至多 200 个词。 */
    public static final int BATCH_MAX = 200;

    /** 列表上限（契约 {@code adminListSensitiveWords.limit} 上限同源）：词表是单页有界读。 */
    public static final int LIST_MAX = 200;

    /** 词表行对外投影（交付层唯一可见形状）。 */
    public record WordView(String id, String word, boolean enabled, long revision,
                           Instant createdAt, Instant updatedAt) {
    }

    /** 批量添加回执：added=新插入行；duplicateWords=撞唯一键被跳过的词（幂等，非错误）。 */
    public record AddResult(List<WordView> added, List<String> duplicateWords) {

        public AddResult {
            added = added == null ? List.of() : List.copyOf(added);
            duplicateWords = duplicateWords == null ? List.of() : List.copyOf(duplicateWords);
        }
    }

    private final SensitiveWordRepository words;

    public SensitiveWordService(SensitiveWordRepository words) {
        this.words = Objects.requireNonNull(words, "words");
    }

    /** 词表列表（单页有界）：enabled=null 全量，true/false 按 enabled 谓词过滤。 */
    public List<WordView> list(long tenantId, Boolean enabled, int limit) {
        return words.list(tenantId, enabled, Math.max(1, Math.min(limit, LIST_MAX))).stream()
                .map(SensitiveWordService::toView)
                .toList();
    }

    /** 按主键取行（租户谓词必带）；不存在或不属于本租户返回空。 */
    public Optional<WordView> find(long tenantId, PublicId id) {
        return words.find(tenantId, id).map(SensitiveWordService::toView);
    }

    /**
     * 批量添加：请求内去重（LinkedHashSet 保序）+ 库内既有词跳过。
     * 逐词校验形状，任一词非法整批拒绝（400）——批量语义要么全成要么不动，
     * 半批成功会让"回告里哪个词没进来"变成人工考古。
     */
    public AddResult addWords(long tenantId, List<String> rawWords) {
        if (rawWords == null || rawWords.isEmpty()) {
            throw ErrorCode.VALIDATION_FAILED.of("至少提交一个敏感词");
        }
        if (rawWords.size() > BATCH_MAX) {
            throw ErrorCode.VALIDATION_FAILED.of("单次最多添加 " + BATCH_MAX + " 个敏感词");
        }
        LinkedHashSet<String> distinct = new LinkedHashSet<>();
        for (String raw : rawWords) {
            String word = raw == null ? "" : raw.trim();
            int length = word.codePointCount(0, word.length());
            if (length < WORD_MIN_LENGTH || length > WORD_MAX_LENGTH) {
                throw ErrorCode.VALIDATION_FAILED.of(
                        "敏感词必须为 " + WORD_MIN_LENGTH + "~" + WORD_MAX_LENGTH + " 字: " + snippet(raw));
            }
            distinct.add(word);
        }
        List<WordView> added = new ArrayList<>();
        List<String> duplicates = new ArrayList<>();
        for (String word : distinct) {
            // 撞 uk_sensitive_word = 并发窗口内另一管理员已添加同一词：幂等跳过，如实回告。
            words.insert(tenantId, word).ifPresentOrElse(
                    row -> added.add(toView(row)), () -> duplicates.add(word));
        }
        return new AddResult(added, duplicates);
    }

    private static String snippet(String raw) {
        if (raw == null) {
            return "(null)";
        }
        String trimmed = raw.trim();
        return trimmed.length() <= 16 ? "'" + trimmed + "'" : "'" + trimmed.substring(0, 16) + "…'";
    }

    /**
     * 启用/停用（版本 CAS）：行不存在（或不在本租户）抛 RESOURCE_NOT_FOUND（404），
     * 版本不一致抛 OPTIMISTIC_LOCK_CONFLICT（409）——两种失败语义分开，
     * "刷新重试"与"这一行本来就没有"的管理员动作完全不同。
     */
    public WordView setEnabled(long tenantId, PublicId id, boolean enabled, long expectedRevision) {
        if (words.find(tenantId, id).isEmpty()) {
            throw ErrorCode.RESOURCE_NOT_FOUND.of("敏感词不存在: " + id.value());
        }
        if (words.setEnabled(tenantId, id, enabled, expectedRevision).isEmpty()) {
            throw ErrorCode.OPTIMISTIC_LOCK_CONFLICT.of("敏感词已变更，请刷新后重试");
        }
        return words.find(tenantId, id)
                .map(SensitiveWordService::toView)
                .orElseThrow(() -> ErrorCode.INTERNAL_ERROR.of("敏感词启停后读回失败: " + id.value()));
    }

    /** 删除：行不存在（或不在本租户）抛 RESOURCE_NOT_FOUND；幂等重放（已删）同样视为不存在。 */
    public void remove(long tenantId, PublicId id) {
        if (!words.delete(tenantId, id)) {
            throw ErrorCode.RESOURCE_NOT_FOUND.of("敏感词不存在: " + id.value());
        }
    }

    private static WordView toView(SensitiveWordRepository.WordRow row) {
        return new WordView(row.id().value(), row.word(), row.enabled(), row.revision(),
                row.createdAt(), row.updatedAt());
    }
}
