package com.feige.v2.content;

import java.util.List;
import org.junit.jupiter.api.Test;
import com.feige.v2.content.application.ContentCommands;
import com.feige.v2.content.domain.ContentStatus;
import com.feige.v2.content.domain.ReviewRecord;
import com.feige.v2.contracts.access.VerificationStatus;
import com.feige.v2.contracts.tenant.ActorRole;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.error.V2Exception;
import com.feige.v2.kernel.id.PublicId;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ContentAuthorResubmissionTest {
    private static final PublicId AUTHOR = PublicId.parse(ContentFixtures.AUTHOR_ID);
    private static ContentFixtures.CommandFixture actor(PublicId id, long school, String key) {
        return new ContentFixtures.CommandFixture(id, ActorRole.STUDENT, school,
                VerificationStatus.VERIFIED, school, key);
    }
    private PublicId rejected(ContentFixtures.World w) {
        PublicId id = w.publishScheduled(AUTHOR, w.time.now().plusSeconds(7200), "完整正文".repeat(300));
        var content = w.contents.findById(id).orElseThrow();
        long lock = content.lockVersion();
        content.editContent(null, List.of(new com.feige.v2.content.domain.MediaRef(
                new com.feige.v2.content.domain.MediaRef.PublicMediaId(PublicId.random().value()),
                com.feige.v2.content.domain.MediaRef.Kind.IMAGE, 100, null)), List.of(PublicId.random()), null, w.time);
        content.reject(ReviewRecord.rejected(PublicId.parse(ContentFixtures.ADMIN_ID), w.time.now(),
                "请修改公开内容", ReviewRecord.EvidenceType.MANUAL, content.revision()), w.time);
        w.contents.update(content, lock);
        return id;
    }
    @Test void ownReadKeepsFullBodyAndRejectsOtherSchoolOtherAuthorAndDeleted() {
        var w = new ContentFixtures.World();
        PublicId id = rejected(w);
        var mine = w.service.myContent(ContentFixtures.SCHOOL_A, AUTHOR, id);
        assertThat(mine.body()).isEqualTo("完整正文".repeat(300));
        assertThat(mine.review().reason()).isEqualTo("请修改公开内容");
        for (var viewer : List.of(actor(PublicId.random(), ContentFixtures.SCHOOL_A, "read-other"),
                actor(AUTHOR, ContentFixtures.SCHOOL_B, "read-cross"))) {
            assertThatThrownBy(() -> w.service.myContent(viewer.tenantId(), viewer.actorId(), id))
                    .isInstanceOfSatisfying(V2Exception.class, e -> assertThat(e.errorCode()).isEqualTo(ErrorCode.RESOURCE_NOT_FOUND));
        }
        w.service.delete(actor(AUTHOR, ContentFixtures.SCHOOL_A, "delete-author").context(), id);
        assertThatThrownBy(() -> w.service.myContent(ContentFixtures.SCHOOL_A, AUTHOR, id))
                .isInstanceOfSatisfying(V2Exception.class, e -> assertThat(e.errorCode()).isEqualTo(ErrorCode.RESOURCE_NOT_FOUND));
    }
    @Test void rejectedDraftEditsFullBodyAndSubmitsOriginalIdWithStableReplay() {
        var w = new ContentFixtures.World();
        PublicId id = rejected(w);
        var original = w.contents.findRecordById(id).orElseThrow();
        String body = "作者已修改的全文".repeat(250);
        var edit = actor(AUTHOR, ContentFixtures.SCHOOL_A, "author-edit").context();
        w.service.edit(edit, id, new ContentCommands.Edit(body, null, null, "新标题"), original.revision());
        var saved = w.contents.findRecordById(id).orElseThrow();
        assertThat(saved.body()).isEqualTo(body);
        assertThat(saved.status()).isEqualTo(ContentStatus.DRAFT);
        assertThat(saved.media()).hasSize(1).isEqualTo(original.media());
        assertThat(saved.topicIds()).isEqualTo(original.topicIds());
        assertThat(saved.scheduledAt()).isEqualTo(original.scheduledAt());
        var savedReplay = w.service.edit(edit, id, new ContentCommands.Edit(body, null, null, "新标题"), original.revision());
        assertThat(savedReplay.replay()).isTrue();
        assertThat(w.contents.findRecordById(id).orElseThrow().revision()).isEqualTo(saved.revision());
        var submit = actor(AUTHOR, ContentFixtures.SCHOOL_A, "author-submit").context();
        var first = w.service.submitForReview(submit, id);
        assertThat(first.contentId()).isEqualTo(id);
        assertThat(first.status()).isEqualTo(ContentStatus.UNDER_REVIEW);
        assertThat(w.contents.findRecordById(id).orElseThrow().reviewDueAt()).isNotNull();
        int eventCount = w.events.published.size();
        var replay = w.service.submitForReview(submit, id);
        assertThat(replay.replay()).isTrue();
        assertThat(replay.contentId()).isEqualTo(id);
        assertThat(w.events.published).hasSize(eventCount);
        // 弱网重放发生在人工驳回之后：返回当前草稿，不得把已处理的请求再次送审。
        var reviewed = w.contents.findById(id).orElseThrow();
        long lock = reviewed.lockVersion();
        reviewed.reject(ReviewRecord.rejected(PublicId.parse(ContentFixtures.ADMIN_ID), w.time.now(),
                "仍需修改", ReviewRecord.EvidenceType.MANUAL, 1L), w.time);
        w.contents.update(reviewed, lock);
        assertThat(w.service.submitForReview(submit, id).status()).isEqualTo(ContentStatus.DRAFT);
        assertThat(w.events.published).hasSize(eventCount);
    }
    @Test void scheduledApprovedContentRemainsInvisibleToOrdinaryStudentsBeforeDue() {
        var w = new ContentFixtures.World();
        PublicId id = w.publishScheduled(AUTHOR, w.time.now().plusSeconds(7200), "尚未到公开时间");
        w.approve(id);
        var record = w.service.myContent(ContentFixtures.SCHOOL_A, AUTHOR, id);
        assertThat(record.review().approved()).isTrue();
        assertThat(record.publishAt()).isEqualTo(record.scheduledAt());
        var viewer = actor(PublicId.random(), ContentFixtures.SCHOOL_A, "public-view").context().viewerAccess(1);
        assertThat(w.outlets.detailForReceipt(viewer, id).body().allowed()).isFalse();
    }
}
