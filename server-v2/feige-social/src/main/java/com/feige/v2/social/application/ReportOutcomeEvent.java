package com.feige.v2.social.application;

import com.feige.v2.kernel.id.PublicId;

/**
 * 举报结果通知的业务事件键（{@code notification.event_id}）形状：<b>唯一出处</b>。
 *
 * <p>写侧（{@code ReportApplicationService}）用它做幂等扇出，读侧用它把通知反查回举报行
 * （PMX-P1-12：结论不落第二份，读时按这个键取回 status/decisionReason）。两处各自拼/拆同一个
 * 前缀，改一处就会让另一处静默读不到结论，所以收在这一处。
 *
 * <p>键里带的是<b>举报行 ID</b>，不是被举报对象 ID——后者的长度与类型随目标类目变（CONTENT/
 * COMMENT/USER），而一次裁决只对应一条举报行，用它才谈得上幂等。
 */
public final class ReportOutcomeEvent {

    private static final String PREFIX = "report:outcome:";

    private ReportOutcomeEvent() {
    }

    public static String eventId(PublicId reportId) {
        return PREFIX + reportId.value();
    }

    /** 不是举报结果通知（或异构历史行）时返回 null，由调用方按"没有结论"渲染。 */
    public static PublicId reportIdOf(String eventId) {
        if (eventId == null || !eventId.startsWith(PREFIX)) {
            return null;
        }
        String tail = eventId.substring(PREFIX.length());
        return PublicId.isValid(tail) ? PublicId.parse(tail) : null;
    }
}
