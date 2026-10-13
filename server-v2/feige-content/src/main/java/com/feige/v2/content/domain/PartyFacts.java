package com.feige.v2.content.domain;

import java.time.Instant;
import java.util.Objects;

import com.feige.v2.kernel.error.ErrorCode;

/**
 * 组局专属事实（组局 v1，2026-10-14）：时间/地点/人数上限，随内容发布固化。
 *
 * <p>与 {@link LostAndFoundInfo} 同一建模理由：这些是结构化状态事实而不是正文文本，
 * 报名容量与截止判断需要独立于正文编辑历史演进。落在 content_party 侧表而不进
 * {@link ContentRecord}：组局是内容的一个可选侧面，只有 PARTY 类型有这一行。
 *
 * @param partyAt          组局时间（创建时必须晚于当前时刻，服务端时钟裁决）
 * @param signupDeadlineAt 报名截止；{@code null} = 组局时间即截止（{@link #effectiveDeadline()}）
 * @param location         组局地点（1~128 字符，与 content_party.location 列宽一致）
 * @param capacity         人数上限（2~500：1 人不成局，500 是校园场景的现实上限）
 */
public record PartyFacts(Instant partyAt, Instant signupDeadlineAt, String location, int capacity) {

    /** 人数上限下限（Threads/群接龙口径：1 人不成局）。 */
    public static final int MIN_CAPACITY = 2;
    /** 人数上限上限：校园组局（包场/包车级别）的现实极值。 */
    public static final int MAX_CAPACITY = 500;
    /** 地点文案上限：与 {@code content_party.location} 列宽一致。 */
    public static final int MAX_LOCATION_CODE_POINTS = 128;

    public PartyFacts {
        Objects.requireNonNull(partyAt, "partyAt");
        location = location == null ? "" : location.trim();
        if (location.isEmpty() || location.codePointCount(0, location.length()) > MAX_LOCATION_CODE_POINTS) {
            throw ErrorCode.VALIDATION_FAILED.of("组局地点必须为 1~" + MAX_LOCATION_CODE_POINTS + " 个字符");
        }
        if (capacity < MIN_CAPACITY || capacity > MAX_CAPACITY) {
            throw ErrorCode.VALIDATION_FAILED.of("组局人数上限必须在 " + MIN_CAPACITY + "~" + MAX_CAPACITY + " 之间");
        }
        if (signupDeadlineAt != null && signupDeadlineAt.isAfter(partyAt)) {
            throw ErrorCode.VALIDATION_FAILED.of("报名截止不能晚于组局时间");
        }
    }

    /** 报名截止的生效口径：未显式设置时即组局时间——过了组局时间自然不能再报名。 */
    public Instant effectiveDeadline() {
        return signupDeadlineAt != null ? signupDeadlineAt : partyAt;
    }
}
