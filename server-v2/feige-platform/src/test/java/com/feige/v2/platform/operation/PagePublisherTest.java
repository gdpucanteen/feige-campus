package com.feige.v2.platform.operation;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import com.feige.v2.contracts.event.EventKind;
import com.feige.v2.contracts.tenant.ActiveTenant;
import com.feige.v2.contracts.tenant.ActorRole;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.error.V2Exception;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.time.TimeProvider;
import com.feige.v2.platform.port.PageTemplateRepository;
import com.feige.v2.platform.port.V2PlatformTestFakes;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * Task 11 验收：revision 不可变、发布走 outbox 端口、回滚不覆写历史。
 */
@DisplayName("页面发布：不可变修订 + Outbox 发布 + 可追溯回滚")
class PagePublisherTest {

    private static final Instant T0 = Instant.parse("2026-07-01T00:00:00Z");

    private final PublicId templateId = V2PlatformTestFakes.id();
    private final ActiveTenant tenant = new ActiveTenant(V2PlatformTestFakes.id(),
            V2PlatformTestFakes.SCHOOL_A, V2PlatformTestFakes.SCHOOL_A, ActorRole.SCHOOL_ADMIN, 1L,
            java.util.Set.of());

    private FakePages pages;
    private V2PlatformTestFakes.RecordingEvents events;
    private TimeProvider.MutableTimeProvider clock;
    private PagePublisher publisher;

    @BeforeEach
    void setUp() {
        pages = new FakePages();
        events = new V2PlatformTestFakes.RecordingEvents();
        clock = TimeProvider.mutable(T0);
        publisher = new PagePublisher(pages, events, clock);
        pages.insertTemplate(PageModel.Template.create(templateId, V2PlatformTestFakes.SCHOOL_A,
                "freshman-guide", "新生攻略", T0));
    }

    private PageModel.Revision submit(String schema) {
        return publisher.submitRevision(tenant, templateId, schema, pages.template(templateId).orElseThrow().version());
    }

    /** 推进发布并模拟渲染 worker 回填终态为 PUBLISHED。 */
    private PageModel.Release publishAndFinalize(String schema) {
        PageModel.Revision revision = submit(schema);
        PageModel.Release pending = publisher.publish(tenant, templateId, revision.revision(),
                pages.template(templateId).orElseThrow().version());
        pages.updateRelease(pending.published(T0.plusSeconds(60)), pending.state());
        return pending;
    }

    @Test
    @DisplayName("运行时读取：按 pageKey 取回当前 PUBLISHED 版本")
    void runtimePageResolvesPublishedRelease() {
        PageModel.Release release = publishAndFinalize("{\"schemaVersion\":\"3.0\",\"pageKey\":\"home\"}");

        PagePublisher.RuntimePage view = publisher.publishedRuntimePage(tenant, "freshman-guide");
        assertThat(view.pageKey()).isEqualTo("freshman-guide");
        assertThat(view.releaseId()).isEqualTo(release.id().value());
        assertThat(view.revision()).isEqualTo(1);
        assertThat(view.schema()).contains("3.0");
        assertThat(view.publishedAt()).isEqualTo(T0.plusSeconds(60));
    }

    @Test
    @DisplayName("运行时读取：没有 PUBLISHED 版本按 404，不用草稿冒充线上")
    void runtimePageWithoutPublishedReleaseIs404() {
        submit("{\"blocks\":[]}");
        assertThatThrownBy(() -> publisher.publishedRuntimePage(tenant, "freshman-guide"))
                .isInstanceOfSatisfying(V2Exception.class,
                        ex -> assertThat(ex.errorCode()).isEqualTo(ErrorCode.RESOURCE_NOT_FOUND));
    }

    @Test
    @DisplayName("运行时读取：跨租户 pageKey 被拒绝")
    void runtimePageCrossTenantDenied() {
        publishAndFinalize("{\"schemaVersion\":\"3.0\"}");
        ActiveTenant outsider = new ActiveTenant(V2PlatformTestFakes.id(),
                V2PlatformTestFakes.SCHOOL_B, V2PlatformTestFakes.SCHOOL_B, ActorRole.SCHOOL_ADMIN, 1L,
                java.util.Set.of());
        assertThatThrownBy(() -> publisher.publishedRuntimePage(outsider, "freshman-guide"))
                .isInstanceOf(V2Exception.class);
    }

    @Test
    @DisplayName("revisionSchema：发布前预检可取回指定修订文本；缺失按 404")
    void revisionSchemaServesPrecheck() {
        PageModel.Revision revision = submit("{\"schemaVersion\":\"3.0\",\"pageKey\":\"home\"}");
        assertThat(publisher.revisionSchema(tenant, templateId, revision.revision())).contains("3.0");
        assertThatThrownBy(() -> publisher.revisionSchema(tenant, templateId, 99))
                .isInstanceOfSatisfying(V2Exception.class,
                        ex -> assertThat(ex.errorCode()).isEqualTo(ErrorCode.RESOURCE_NOT_FOUND));
    }

    @Test
    @DisplayName("修订线性追加；同一修订号不可覆写")
    void revisionsAppendLinearly() {
        PageModel.Revision first = submit("{\"blocks\":[\"a\"]}");
        assertThat(first.revision()).isEqualTo(1);
        PageModel.Revision second = submit("{\"blocks\":[\"b\"]}");
        assertThat(second.revision()).isEqualTo(2);
        assertThat(pages.revisions).hasSize(2);

        // 端口没有 updateRevision：不可变性由形状保证
        assertThat(first.schema()).isEqualTo("{\"blocks\":[\"a\"]}");
        assertThat(publisher.revisionIntact(templateId, 1)).isTrue();
    }

    @Test
    @DisplayName("就地改写历史 revision 会被校验和抓到")
    void tamperingWithRevisionIsDetected() {
        PageModel.Revision first = submit("{\"blocks\":[\"a\"]}");
        assertThat(publisher.revisionIntact(templateId, 1)).isTrue();

        pages.revision(templateId, 1).ifPresent(row ->
                pages.revisions.put(key(templateId, 1), new PageModel.Revision(row.id(), row.tenantId(),
                        row.templateId(), row.revision(), "{\"blocks\":[\"evil\"]}", row.schemaChecksum(),
                        row.createdBy(), row.createdAt())));

        assertThat(publisher.revisionIntact(templateId, 1))
                .as("schema 被改写后校验和不一致").isFalse();
        // 回滚到被篡改的修订必须被拒绝，而不是把坏内容重新上线
        PageModel.Release live = publisher.publish(tenant, templateId, 1,
                pages.template(templateId).orElseThrow().version());
        publisher.markResult(live.id(), true, null);
        submit("{\"blocks\":[\"v2\"]}");
        assertThatThrownBy(() -> publisher.rollback(tenant, templateId, 1,
                pages.template(templateId).orElseThrow().version()))
                .isInstanceOf(V2Exception.class)
                .hasMessageContaining("疑似被改写");
    }

    @Test
    @DisplayName("发布只投递事件，不直接改线上指针")
    void publishGoesThroughOutbox() {
        submit("{\"blocks\":[\"a\"]}");
        int templateVersion = (int) pages.template(templateId).orElseThrow().version();
        PageModel.Release release = publisher.publish(tenant, templateId, 1, templateVersion);

        assertThat(release.state()).isEqualTo(PageModel.Release.PENDING);
        assertThat(events.ofKind(EventKind.PAGE_RELEASE_REQUESTED)).hasSize(1);
        PagePublisher.PageReleaseRequested payload =
                (PagePublisher.PageReleaseRequested) events.ofKind(EventKind.PAGE_RELEASE_REQUESTED).get(0).payload();
        assertThat(payload.revision()).isEqualTo(1);
        assertThat(payload.rollback()).isFalse();
        assertThat(pages.template(templateId).orElseThrow().publishedRevision())
                .as("事件未消费前线上版本不变").isNull();

        publisher.markResult(release.id(), true, null);
        assertThat(pages.template(templateId).orElseThrow().publishedRevision()).isEqualTo(1);
        assertThat(pages.release(release.id()).orElseThrow().state()).isEqualTo(PageModel.Release.PUBLISHED);
    }

    @Test
    @DisplayName("发布不存在的修订被拒绝")
    void publishUnknownRevisionFails() {
        submit("{\"blocks\":[\"a\"]}");
        long version = pages.template(templateId).orElseThrow().version();
        assertThatThrownBy(() -> publisher.publish(tenant, templateId, 9, version))
                .isInstanceOf(V2Exception.class)
                .extracting(error -> ((V2Exception) error).errorCode())
                .isEqualTo(ErrorCode.RESOURCE_NOT_FOUND);
    }

    @Test
    @DisplayName("回滚新增 release 并指向旧 revision，历史 release 只改状态")
    void rollbackPointsAtOldRevisionWithoutOverwritingHistory() {
        submit("{\"blocks\":[\"v1\"]}");
        submit("{\"blocks\":[\"v2\"]}");
        publisher.markResult(publisher.publish(tenant, templateId, 1,
                pages.template(templateId).orElseThrow().version()).id(), true, null);
        PageModel.Release second = publisher.publish(tenant, templateId, 2,
                pages.template(templateId).orElseThrow().version());
        publisher.markResult(second.id(), true, null);

        PageModel.Release v1Original = pages.publishedRelease(templateId).orElseThrow();
        assertThat(v1Original.revision()).isEqualTo(2);
        String historyBefore = pages.releaseHistory(templateId, 10).toString();

        PageModel.Release rollback = publisher.rollback(tenant, templateId, 1,
                pages.template(templateId).orElseThrow().version());

        assertThat(rollback.rollbackOf()).isEqualTo(second.id());
        assertThat(rollback.revision()).isEqualTo(1);
        assertThat(pages.template(templateId).orElseThrow().publishedRevision())
                .as("回滚也要等渲染 worker 回调才移动指针").isEqualTo(2);
        publisher.markResult(rollback.id(), true, null);
        assertThat(pages.template(templateId).orElseThrow().publishedRevision()).isEqualTo(1);
        // 被回退的那次发布进入 ROLLED_BACK，但它指向的 revision 与时间戳没被改写
        PageModel.Release superseded = pages.release(second.id()).orElseThrow();
        assertThat(superseded.state()).isEqualTo(PageModel.Release.ROLLED_BACK);
        assertThat(superseded.revision()).isEqualTo(2);
        assertThat(superseded.publishedAt()).isNotNull();
        assertThat(pages.releaseHistory(templateId, 10))
                .as("历史行数只增不减").hasSizeGreaterThanOrEqualTo(3);
        assertThat(historyBefore).isNotEmpty();
        assertThat(pages.revisions.keySet()).as("修订表没有被回滚动过").hasSize(2);
        assertThat(events.countOf(EventKind.PAGE_RELEASE_REQUESTED)).isEqualTo(3);
        PagePublisher.PageReleaseRequested lastPayload =
                (PagePublisher.PageReleaseRequested) events.ofKind(EventKind.PAGE_RELEASE_REQUESTED).get(2).payload();
        assertThat(lastPayload.rollback()).isTrue();
    }

    @Test
    @DisplayName("回滚到当前线上版本属于非法状态迁移")
    void rollbackToCurrentIsRejected() {
        submit("{\"blocks\":[\"v1\"]}");
        publisher.markResult(publisher.publish(tenant, templateId, 1,
                pages.template(templateId).orElseThrow().version()).id(), true, null);
        assertThatThrownBy(() -> publisher.rollback(tenant, templateId, 1,
                pages.template(templateId).orElseThrow().version()))
                .isInstanceOf(V2Exception.class)
                .extracting(error -> ((V2Exception) error).errorCode())
                .isEqualTo(ErrorCode.CONTENT_STATE_TRANSITION_DENIED);
    }

    @Test
    @DisplayName("无历史版本时不能回滚")
    void rollbackWithoutPublishedFails() {
        submit("{\"blocks\":[\"v1\"]}");
        assertThatThrownBy(() -> publisher.rollback(tenant, templateId, 1,
                pages.template(templateId).orElseThrow().version()))
                .isInstanceOf(V2Exception.class)
                .hasMessageContaining("尚无线上版本");
    }

    @Test
    @DisplayName("release 终态不可再迁移；CAS 失败暴露并发")
    void releaseStateMachineIsOneWay() {
        submit("{\"blocks\":[\"v1\"]}");
        PageModel.Release release = publisher.publish(tenant, templateId, 1,
                pages.template(templateId).orElseThrow().version());
        publisher.markResult(release.id(), false, "渲染超时");
        assertThat(pages.release(release.id()).orElseThrow().state()).isEqualTo(PageModel.Release.FAILED);
        assertThat(pages.release(release.id()).orElseThrow().failureReason()).isEqualTo("渲染超时");
        assertThatThrownBy(() -> publisher.markResult(release.id(), true, null))
                .isInstanceOf(V2Exception.class)
                .extracting(error -> ((V2Exception) error).errorCode())
                .isEqualTo(ErrorCode.CONTENT_STATE_TRANSITION_DENIED);
    }

    @Test
    @DisplayName("模板头并发变更被 CAS 挡下")
    void optimisticLockOnTemplateHead() {
        submit("{\"blocks\":[\"v1\"]}");
        long stale = pages.template(templateId).orElseThrow().version() - 1;
        assertThatThrownBy(() -> publisher.submitRevision(tenant, templateId, "{\"blocks\":[\"x\"]}", stale))
                .isInstanceOf(V2Exception.class)
                .extracting(error -> ((V2Exception) error).errorCode())
                .isEqualTo(ErrorCode.OPTIMISTIC_LOCK_CONFLICT);
    }

    @Test
    @DisplayName("跨校模板不可操作")
    void crossTenantTemplateIsRejected() {
        submit("{\"blocks\":[\"v1\"]}");
        ActiveTenant other = new ActiveTenant(V2PlatformTestFakes.id(), V2PlatformTestFakes.SCHOOL_B,
                V2PlatformTestFakes.SCHOOL_B, ActorRole.SCHOOL_ADMIN, 1L, java.util.Set.of());
        assertThatThrownBy(() -> publisher.submitRevision(other, templateId, "{\"blocks\":[\"x\"]}",
                pages.template(templateId).orElseThrow().version()))
                .isInstanceOf(V2Exception.class)
                .extracting(error -> ((V2Exception) error).errorCode())
                .isEqualTo(ErrorCode.TENANT_MISMATCH);
    }

    private static String key(PublicId templateId, int revision) {
        return templateId + "#" + revision;
    }

    /** 页面仓储替身：revision 只追加，release 状态迁移用 CAS-on-state。 */
    private static final class FakePages implements PageTemplateRepository {

        final Map<PublicId, PageModel.Template> templates = new LinkedHashMap<>();
        final Map<String, PageModel.Revision> revisions = new LinkedHashMap<>();
        final Map<PublicId, PageModel.Release> releases = new LinkedHashMap<>();

        @Override
        public Optional<PageModel.Template> template(PublicId templateId) {
            return Optional.ofNullable(templates.get(templateId));
        }

        @Override
        public Optional<PageModel.Template> findBySlug(long tenantId, String slug) {
            return templates.values().stream()
                    .filter(row -> row.tenantId() == tenantId && row.slug().equals(slug)).findFirst();
        }

        @Override
        public boolean insertTemplate(PageModel.Template template) {
            templates.put(template.id(), template);
            return true;
        }

        @Override
        public boolean updateTemplate(PageModel.Template template, long expectedVersion) {
            PageModel.Template current = templates.get(template.id());
            if (current == null || current.version() != expectedVersion) {
                return false;
            }
            templates.put(template.id(), template);
            return true;
        }

        @Override
        public boolean appendRevision(PageModel.Revision revision) {
            String key = key(revision.templateId(), revision.revision());
            return revisions.putIfAbsent(key, revision) == null;
        }

        @Override
        public Optional<PageModel.Revision> revision(PublicId templateId, int revision) {
            return Optional.ofNullable(revisions.get(key(templateId, revision)));
        }

        @Override
        public List<PageModel.Revision> revisions(PublicId templateId, int limit) {
            return revisions.values().stream().filter(row -> row.templateId().equals(templateId))
                    .limit(limit).toList();
        }

        @Override
        public boolean appendRelease(PageModel.Release release) {
            releases.put(release.id(), release);
            return true;
        }

        @Override
        public Optional<PageModel.Release> release(PublicId releaseId) {
            return Optional.ofNullable(releases.get(releaseId));
        }

        @Override
        public boolean updateRelease(PageModel.Release release, String expectedState) {
            PageModel.Release current = releases.get(release.id());
            if (current == null || !current.state().equals(expectedState)) {
                return false;
            }
            if (current.revision() != release.revision()) {
                throw new IllegalStateException("release 指向的 revision 不可改写");
            }
            releases.put(release.id(), release);
            return true;
        }

        @Override
        public Optional<PageModel.Release> publishedRelease(PublicId templateId) {
            List<PageModel.Release> published = new ArrayList<>(releases.values().stream()
                    .filter(row -> row.templateId().equals(templateId)
                            && PageModel.Release.PUBLISHED.equals(row.state()))
                    .toList());
            return published.isEmpty() ? Optional.empty() : Optional.of(published.get(published.size() - 1));
        }

        @Override
        public List<PageModel.Release> releaseHistory(PublicId templateId, int limit) {
            return releases.values().stream().filter(row -> row.templateId().equals(templateId))
                    .limit(limit).toList();
        }

        @Override
        public boolean repointPublished(PageModel.Release newRelease, PublicId supersededReleaseId,
                                        long expectedTemplateVersion) {
            PageModel.Template template = templates.get(newRelease.templateId());
            if (template == null || template.version() != expectedTemplateVersion) {
                return false;
            }
            releases.put(newRelease.id(), newRelease);
            templates.put(template.id(), template.withPublishedRevision(newRelease.revision(),
                    newRelease.publishedAt()));
            return true;
        }
    }
}
