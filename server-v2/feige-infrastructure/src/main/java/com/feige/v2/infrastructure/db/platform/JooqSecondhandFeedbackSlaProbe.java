package com.feige.v2.infrastructure.db.platform;

import static org.jooq.impl.DSL.count;
import static org.jooq.impl.DSL.name;
import static org.jooq.impl.DSL.table;

import java.util.Objects;

import com.feige.v2.kernel.time.TimeProvider;
import com.feige.v2.platform.port.SecondhandFeedbackSlaProbe;
import org.jooq.DSLContext;

public final class JooqSecondhandFeedbackSlaProbe implements SecondhandFeedbackSlaProbe {
    private final DSLContext dsl;
    private final TimeProvider time;

    public JooqSecondhandFeedbackSlaProbe(DSLContext dsl, TimeProvider time) {
        this.dsl = Objects.requireNonNull(dsl, "dsl");
        this.time = Objects.requireNonNull(time, "time");
    }

    @Override
    public OverdueCounts countOverdue() {
        var now = time.now();
        var response = FeedbackSlaSql.responseOverdue(now);
        var resolution = FeedbackSlaSql.resolutionOverdue(now);
        return dsl.select(count().filterWhere(response).cast(Long.class),
                        count().filterWhere(resolution).cast(Long.class))
                .from(table(name("feedback_ticket")))
                .where(response.or(resolution))
                .fetchSingle(row -> new OverdueCounts(row.value1(), row.value2()));
    }
}
