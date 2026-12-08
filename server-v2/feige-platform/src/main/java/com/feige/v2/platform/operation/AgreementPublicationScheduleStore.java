package com.feige.v2.platform.operation;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

/** 排期持久化端口；锁与 CAS 均由实现负责。 */
public interface AgreementPublicationScheduleStore {
    Optional<AgreementPublicationSchedule> latest(String docKey);

    Optional<AgreementPublicationSchedule> find(String docKey, String scheduleId);

    /** 校验当前草稿修订号后插入排期；不匹配时返回 false。 */
    boolean insert(AgreementPublicationSchedule schedule);

    /** 只取消指定且仍在等待的排期。 */
    boolean cancel(String docKey, String scheduleId, String cancelledBy, Instant at);

    List<String> dueIds(Instant at, int limit);

    /** 锁住待生效排期；已由其他副本处理时返回 empty。 */
    Optional<AgreementPublicationSchedule> lockDue(String scheduleId, Instant at);

    boolean markApplied(String scheduleId, Instant at);

    boolean markFailed(String scheduleId, Instant at, String reason);
}
