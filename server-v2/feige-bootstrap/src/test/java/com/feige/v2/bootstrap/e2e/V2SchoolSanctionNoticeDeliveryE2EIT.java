package com.feige.v2.bootstrap.e2e;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.util.Map;

import com.feige.v2.bootstrap.event.SchoolUserSanctionNoticeDispatcher;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import tools.jackson.databind.JsonNode;

/** Verify the sanction notice outbox reaches the real in-app notification fact store. */
@DisplayName("E2E 校级个人处分通知：持久 outbox 到站内通知事实与幂等调度")
class V2SchoolSanctionNoticeDeliveryE2EIT extends V2EndToEndFixture {

    @Autowired
    private SchoolUserSanctionNoticeDispatcher sanctionNoticeDispatcher;

    @DynamicPropertySource
    static void wireMiddleware(DynamicPropertyRegistry props) {
        registerMiddleware(props, Map.of("feige.school-sanction-notice.interval-ms", "3600000"));
    }

    @Test
    void createdSanctionNoticeIsPersistedAndRepeatedDispatchDoesNotDuplicateIt() {
        Session subject = registerAndLogin(SCHOOL_A);
        Session administrator = registerAndLoginAdmin(SCHOOL_A);
        TotpCodes otp = bindTotp(administrator);
        var create = body().put("sourceType", "ADMIN_USER_DIRECTORY")
                .put("sourceId", subject.accountId).put("sourceRole", "SUBJECT")
                .put("startsAt", Instant.now().minusSeconds(1).toString())
                .put("endsAt", Instant.now().plusSeconds(600).toString())
                .put("publicReason", "暂时限制普通发帖")
                .put("internalEvidence", "站内回执通知端到端夹具")
                .put("caseReference", "case-sanction-notice-delivery")
                .put("otpCode", otp.next());
        create.putArray("actions").add("forum.post.normal");

        Response created = administrator.postWith("/api/v2/admin/users/" + subject.accountId + "/sanctions",
                newKey("sanction-notice-create"), create);
        assertThat(created.status()).as("create sanction: %s", created.body()).isEqualTo(201);
        String sanctionId = created.body().required("sanctionId").asText();
        String noticeId = jdbc.queryForObject("SELECT BIN_TO_UUID(id) FROM school_user_sanction_notice_outbox "
                + "WHERE tenant_id=? AND recipient_id=UUID_TO_BIN(?) AND sanction_id=UUID_TO_BIN(?) "
                + "AND operation='CREATED'", String.class, SCHOOL_A, subject.accountId, sanctionId);
        assertThat(jdbc.queryForObject("SELECT delivered_at IS NULL FROM school_user_sanction_notice_outbox "
                + "WHERE id=UUID_TO_BIN(?)", Boolean.class, noticeId)).isTrue();

        sanctionNoticeDispatcher.dispatch();

        assertThat(jdbc.queryForObject("SELECT delivered_at IS NOT NULL FROM school_user_sanction_notice_outbox "
                + "WHERE id=UUID_TO_BIN(?)", Boolean.class, noticeId)).isTrue();
        var recipientNotices = jdbc.queryForList("SELECT kind,target_type,BIN_TO_UUID(target_id) AS target_id,route "
                + "FROM notification WHERE tenant_id=? AND recipient_id=UUID_TO_BIN(?)",
                SCHOOL_A, subject.accountId);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM notification WHERE tenant_id=? "
                + "AND recipient_id=UUID_TO_BIN(?) AND target_type='school_sanction' "
                + "AND target_id=UUID_TO_BIN(?) AND route='/v2/pages/sanctions/index'",
                Integer.class, SCHOOL_A, subject.accountId, sanctionId))
                .as("persisted notification facts for recipient: %s", recipientNotices).isEqualTo(1);

        sanctionNoticeDispatcher.dispatch();

        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM notification WHERE tenant_id=? "
                + "AND recipient_id=UUID_TO_BIN(?) AND target_type='school_sanction' "
                + "AND target_id=UUID_TO_BIN(?)", Integer.class, SCHOOL_A, subject.accountId, sanctionId))
                .as("a repeated dispatcher pass must not create another in-app notice")
                .isEqualTo(1);
    }

    @Test
    void expiredSanctionIsMaterializedOnceAndDeliveredAsAnInAppNotice() {
        Session subject = registerAndLogin(SCHOOL_A);
        Session administrator = registerAndLoginAdmin(SCHOOL_A);
        TotpCodes otp = bindTotp(administrator);
        Instant endedAt = Instant.now().minusSeconds(5);
        var create = body().put("sourceType", "ADMIN_USER_DIRECTORY")
                .put("sourceId", subject.accountId).put("sourceRole", "SUBJECT")
                .put("startsAt", endedAt.minusSeconds(300).toString())
                .put("endsAt", endedAt.toString())
                .put("publicReason", "短期限制已到期")
                .put("internalEvidence", "处分到期通知 E2E 夹具")
                .put("caseReference", "case-sanction-expiry-delivery")
                .put("otpCode", otp.next());
        create.putArray("actions").add("forum.post.normal");

        Response created = administrator.postWith("/api/v2/admin/users/" + subject.accountId + "/sanctions",
                newKey("sanction-expiry-create"), create);
        assertThat(created.status()).as("create already-expired sanction: %s", created.body()).isEqualTo(201);
        String sanctionId = created.body().required("sanctionId").asText();
        assertThat(jdbc.queryForObject("SELECT expiry_notice_at IS NULL FROM school_user_sanction "
                + "WHERE tenant_id=? AND id=UUID_TO_BIN(?)", Boolean.class, SCHOOL_A, sanctionId)).isTrue();

        sanctionNoticeDispatcher.dispatch();

        String expiryNoticeId = jdbc.queryForObject("SELECT BIN_TO_UUID(id) FROM school_user_sanction_notice_outbox "
                + "WHERE tenant_id=? AND recipient_id=UUID_TO_BIN(?) AND sanction_id=UUID_TO_BIN(?) "
                + "AND operation='EXPIRED'", String.class, SCHOOL_A, subject.accountId, sanctionId);
        assertThat(jdbc.queryForObject("SELECT expiry_notice_at IS NOT NULL FROM school_user_sanction "
                + "WHERE tenant_id=? AND id=UUID_TO_BIN(?)", Boolean.class, SCHOOL_A, sanctionId)).isTrue();
        assertThat(jdbc.queryForObject("SELECT delivered_at IS NOT NULL FROM school_user_sanction_notice_outbox "
                + "WHERE id=UUID_TO_BIN(?)", Boolean.class, expiryNoticeId)).isTrue();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM notification WHERE tenant_id=? "
                + "AND recipient_id=UUID_TO_BIN(?) AND event_id=? AND target_type='school_sanction' "
                + "AND target_id=UUID_TO_BIN(?) AND route='/v2/pages/sanctions/index'",
                Integer.class, SCHOOL_A, subject.accountId, expiryNoticeId, sanctionId)).isEqualTo(1);

        sanctionNoticeDispatcher.dispatch();

        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM school_user_sanction_notice_outbox "
                + "WHERE tenant_id=? AND sanction_id=UUID_TO_BIN(?) AND operation='EXPIRED'",
                Integer.class, SCHOOL_A, sanctionId)).as("expiry scan must materialize one notice only").isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM notification WHERE tenant_id=? "
                + "AND recipient_id=UUID_TO_BIN(?) AND event_id=?", Integer.class,
                SCHOOL_A, subject.accountId, expiryNoticeId)).as("repeated dispatch must not duplicate expiry notice")
                .isEqualTo(1);
    }

    @Test
    void upheldAppealIsPersistedAndDeliveredAsOneInAppNotice() {
        Session subject = registerAndLogin(SCHOOL_A);
        Session administrator = registerAndLoginAdmin(SCHOOL_A);
        TotpCodes otp = bindTotp(administrator);
        var create = body().put("sourceType", "ADMIN_USER_DIRECTORY")
                .put("sourceId", subject.accountId).put("sourceRole", "SUBJECT")
                .put("startsAt", Instant.now().minusSeconds(1).toString())
                .put("endsAt", Instant.now().plusSeconds(600).toString())
                .put("publicReason", "暂时限制普通发帖")
                .put("internalEvidence", "处分申诉采纳通知端到端夹具")
                .put("caseReference", "case-sanction-appeal-upheld-delivery")
                .put("otpCode", otp.next());
        create.putArray("actions").add("forum.post.normal");

        Response created = administrator.postWith("/api/v2/admin/users/" + subject.accountId + "/sanctions",
                newKey("appeal-notice-sanction-create"), create);
        assertThat(created.status()).as("create sanction: %s", created.body()).isEqualTo(201);
        String sanctionId = created.body().required("sanctionId").asText();
        Response submitted = subject.post("/api/v2/me/sanctions/" + sanctionId + "/appeals",
                body().put("reason", "处分事实有误，请复核"));
        assertThat(submitted.status()).as("submit appeal: %s", submitted.body()).isEqualTo(201);

        JsonNode appeal = null;
        Response queue = administrator.get("/api/v2/admin/sanction-appeals?limit=100");
        assertThat(queue.status()).as("appeal queue: %s", queue.body()).isEqualTo(200);
        for (JsonNode item : queue.body().required("items")) {
            if (item.required("sanctionId").asText().equals(sanctionId)) {
                appeal = item;
                break;
            }
        }
        assertThat(appeal).as("the submitted appeal must be available to its school admin").isNotNull();
        String decisionPath = "/api/v2/admin/sanction-appeals/" + appeal.required("appealId").asText()
                + "/decision";
        var decision = body().put("expectedAppealVersion", appeal.required("appealVersion").asLong())
                .put("expectedSanctionVersion", appeal.required("sanctionVersion").asLong())
                .put("uphold", true).put("reviewReason", "复核后采纳，解除处分")
                .put("otpCode", otp.next());
        Response decided = administrator.postWith(decisionPath, newKey("appeal-notice-decision"), decision);
        assertThat(decided.status()).as("uphold appeal: %s", decided.body()).isEqualTo(200);
        assertThat(decided.body().required("status").asText()).isEqualTo("UPHELD");
        assertThat(subject.get("/api/v2/me/sanctions").body().required("items").required(0)
                .required("active").asBoolean()).as("upholding the appeal releases the sanction")
                .isFalse();

        String noticeId = jdbc.queryForObject("SELECT BIN_TO_UUID(id) FROM school_user_sanction_notice_outbox "
                + "WHERE tenant_id=? AND recipient_id=UUID_TO_BIN(?) AND sanction_id=UUID_TO_BIN(?) "
                + "AND operation='APPEAL_UPHELD'", String.class, SCHOOL_A, subject.accountId, sanctionId);
        assertThat(jdbc.queryForObject("SELECT delivered_at IS NULL FROM school_user_sanction_notice_outbox "
                + "WHERE id=UUID_TO_BIN(?)", Boolean.class, noticeId)).isTrue();

        sanctionNoticeDispatcher.dispatch();

        assertThat(jdbc.queryForObject("SELECT delivered_at IS NOT NULL FROM school_user_sanction_notice_outbox "
                + "WHERE id=UUID_TO_BIN(?)", Boolean.class, noticeId)).isTrue();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM notification WHERE tenant_id=? "
                + "AND recipient_id=UUID_TO_BIN(?) AND event_id=? AND target_type='school_sanction' "
                + "AND target_id=UUID_TO_BIN(?) AND route='/v2/pages/sanctions/index'",
                Integer.class, SCHOOL_A, subject.accountId, noticeId, sanctionId))
                .as("appeal notice must link the recipient to the released sanction receipt")
                .isEqualTo(1);

        sanctionNoticeDispatcher.dispatch();

        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM school_user_sanction_notice_outbox "
                + "WHERE tenant_id=? AND sanction_id=UUID_TO_BIN(?) AND operation='APPEAL_UPHELD'",
                Integer.class, SCHOOL_A, sanctionId)).as("one upheld decision creates one outbox event")
                .isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM notification WHERE tenant_id=? "
                + "AND recipient_id=UUID_TO_BIN(?) AND event_id=?", Integer.class,
                SCHOOL_A, subject.accountId, noticeId)).as("repeated dispatch must not duplicate appeal notice")
                .isEqualTo(1);
    }

    @Test
    void rejectedAppealIsPersistedAndDeliveredWithoutReleasingSanction() {
        Session subject = registerAndLogin(SCHOOL_A);
        Session administrator = registerAndLoginAdmin(SCHOOL_A);
        TotpCodes otp = bindTotp(administrator);
        var create = body().put("sourceType", "ADMIN_USER_DIRECTORY")
                .put("sourceId", subject.accountId).put("sourceRole", "SUBJECT")
                .put("startsAt", Instant.now().minusSeconds(1).toString())
                .put("endsAt", Instant.now().plusSeconds(600).toString())
                .put("publicReason", "暂时限制普通发帖")
                .put("internalEvidence", "处分申诉驳回通知端到端夹具")
                .put("caseReference", "case-sanction-appeal-rejected-delivery")
                .put("otpCode", otp.next());
        create.putArray("actions").add("forum.post.normal");

        Response created = administrator.postWith("/api/v2/admin/users/" + subject.accountId + "/sanctions",
                newKey("appeal-rejected-sanction-create"), create);
        assertThat(created.status()).as("create sanction: %s", created.body()).isEqualTo(201);
        String sanctionId = created.body().required("sanctionId").asText();
        Response submitted = subject.post("/api/v2/me/sanctions/" + sanctionId + "/appeals",
                body().put("reason", "请求撤销该项处分"));
        assertThat(submitted.status()).as("submit appeal: %s", submitted.body()).isEqualTo(201);

        JsonNode appeal = null;
        Response queue = administrator.get("/api/v2/admin/sanction-appeals?limit=100");
        assertThat(queue.status()).as("appeal queue: %s", queue.body()).isEqualTo(200);
        for (JsonNode item : queue.body().required("items")) {
            if (item.required("sanctionId").asText().equals(sanctionId)) {
                appeal = item;
                break;
            }
        }
        assertThat(appeal).as("the submitted appeal must be available to its school admin").isNotNull();
        String decisionPath = "/api/v2/admin/sanction-appeals/" + appeal.required("appealId").asText()
                + "/decision";
        var decision = body().put("expectedAppealVersion", appeal.required("appealVersion").asLong())
                .put("expectedSanctionVersion", appeal.required("sanctionVersion").asLong())
                .put("uphold", false).put("reviewReason", "复核后维持原处分")
                .put("otpCode", otp.next());
        Response decided = administrator.postWith(decisionPath, newKey("appeal-rejected-decision"), decision);
        assertThat(decided.status()).as("reject appeal: %s", decided.body()).isEqualTo(200);
        assertThat(decided.body().required("status").asText()).isEqualTo("REJECTED");
        assertThat(subject.get("/api/v2/me/sanctions").body().required("items").required(0)
                .required("active").asBoolean()).as("rejecting the appeal keeps the sanction active")
                .isTrue();

        String noticeId = jdbc.queryForObject("SELECT BIN_TO_UUID(id) FROM school_user_sanction_notice_outbox "
                + "WHERE tenant_id=? AND recipient_id=UUID_TO_BIN(?) AND sanction_id=UUID_TO_BIN(?) "
                + "AND operation='APPEAL_REJECTED'", String.class, SCHOOL_A, subject.accountId, sanctionId);
        assertThat(jdbc.queryForObject("SELECT delivered_at IS NULL FROM school_user_sanction_notice_outbox "
                + "WHERE id=UUID_TO_BIN(?)", Boolean.class, noticeId)).isTrue();

        sanctionNoticeDispatcher.dispatch();

        assertThat(jdbc.queryForObject("SELECT delivered_at IS NOT NULL FROM school_user_sanction_notice_outbox "
                + "WHERE id=UUID_TO_BIN(?)", Boolean.class, noticeId)).isTrue();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM notification WHERE tenant_id=? "
                + "AND recipient_id=UUID_TO_BIN(?) AND event_id=? AND target_type='school_sanction' "
                + "AND target_id=UUID_TO_BIN(?) AND route='/v2/pages/sanctions/index'",
                Integer.class, SCHOOL_A, subject.accountId, noticeId, sanctionId))
                .as("rejection notice must link the recipient to the still-active sanction receipt")
                .isEqualTo(1);

        sanctionNoticeDispatcher.dispatch();

        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM school_user_sanction_notice_outbox "
                + "WHERE tenant_id=? AND sanction_id=UUID_TO_BIN(?) AND operation='APPEAL_REJECTED'",
                Integer.class, SCHOOL_A, sanctionId)).as("one rejected decision creates one outbox event")
                .isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM notification WHERE tenant_id=? "
                + "AND recipient_id=UUID_TO_BIN(?) AND event_id=?", Integer.class,
                SCHOOL_A, subject.accountId, noticeId)).as("repeated dispatch must not duplicate rejection notice")
                .isEqualTo(1);
    }
}
