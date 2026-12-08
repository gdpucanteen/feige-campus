package com.feige.v2.infrastructure.db.social;

import static org.assertj.core.api.Assertions.assertThat;
import static org.jooq.impl.DSL.field;
import static org.jooq.impl.DSL.name;

import com.feige.v2.kernel.id.PublicId;
import org.jooq.SQLDialect;
import org.junit.jupiter.api.Test;

class JooqDirectMessageReportAccessTest {
    @Test
    void reportabilityIsBoundToTenantParticipantsIncomingAndUndestroyedMessage() {
        var db = new RecordingDatabase(SQLDialect.MYSQL);
        var access = new JooqDirectMessageReportAccess(db.dsl());
        db.enqueueRows(RecordingDatabase.fields(field(name("id"), byte[].class)));

        assertThat(access.reportableBy(7, PublicId.random(), PublicId.random())).isFalse();
        String sql = db.last().normalised();
        assertThat(sql).contains("select `direct_message`.`id`")
                .doesNotContain("select exists")
                .contains("join `conversation`")
                .contains("`direct_message`.`tenant_id` = ?")
                .contains("`conversation`.`tenant_id` = ?")
                .contains("`conversation`.`participant_a` = ?")
                .contains("`conversation`.`participant_b` = ?")
                .contains("`direct_message`.`sender_id` <> ?")
                .contains("`direct_message`.`recalled_at` is null")
                .contains("`direct_message`.`destroyed_at` is null")
                .contains("for update");
    }
}
