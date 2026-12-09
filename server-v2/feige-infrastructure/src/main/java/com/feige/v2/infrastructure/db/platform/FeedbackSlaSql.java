package com.feige.v2.infrastructure.db.platform;

import static org.jooq.impl.DSL.field;
import static org.jooq.impl.DSL.name;

import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;

import org.jooq.Condition;
import org.jooq.Field;

final class FeedbackSlaSql {
    static final Field<LocalDateTime> RESPONSE_DEADLINE = field(name("response_deadline"), LocalDateTime.class);
    static final Field<LocalDateTime> RESOLUTION_DEADLINE = field(name("resolution_deadline"), LocalDateTime.class);
    static final Field<LocalDateTime> REPLIED_AT = field(name("replied_at"), LocalDateTime.class);
    private static final Field<String> STATE = field(name("state"), String.class);

    private FeedbackSlaSql() { }

    static Condition responseOverdue(Instant now) {
        return STATE.in("OPEN", "HANDLING").and(REPLIED_AT.isNull())
                .and(RESPONSE_DEADLINE.le(LocalDateTime.ofInstant(now, ZoneOffset.UTC)));
    }

    static Condition resolutionOverdue(Instant now) {
        return STATE.in("OPEN", "HANDLING")
                .and(RESOLUTION_DEADLINE.le(LocalDateTime.ofInstant(now, ZoneOffset.UTC)));
    }
}
