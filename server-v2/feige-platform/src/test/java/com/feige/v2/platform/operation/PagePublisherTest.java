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

    /**
     * 一份完整合法的 v3 页面（与 LowcodeSchemaPrecheck 预检口径一致）。
     * 声明了 schemaVersion 的内容在发布/回滚前必须整体通过红线预检——
     * 只写 {@code {"schemaVersion":"3.0"}} 的桩文档在这里是过不了闸门的。
     */
    private static final String VALID_V3_PAGE =
            "{\"schemaVersion\":\"3.0\",\"pageKey\":\"home\",\"target\":[\"h5\",\"mini-program\"],"
            + "\"pageMeta\":{\"title\":\"Home\",\"route\":{\"h5\":\"/home\","
            + "\"miniProgram\":\"/v2/pages/lowcode/index\"},\"templateKey\":\"campus-home-v1\"},"
            + "\"themeRef\":\"theme-campus-default-v1\",\"regions\":[{\"id\":\"r1\","
            + "\"layout\":{\"type\":\"stack\"},\"nodes\":[{\"id\":\"n1\",\"componentType\":\"text\","
            + "\"componentVersion\":\"1.0.0\",\"props\":{\"content\":\"hi\"},\"style\":{},"
            + "\"events\":[],\"visibleWhen\":null}]}],\"actions\":[],\"dataBindings\":[],"
            + "\"compatibility\":{\"minSupportedVersion\":\"1.0.0\",\"supportedTargets\":"
            + "[\"h5\",\"mini-program\"],\"maxNodes\":300,\"maxSchemaBytes\":262144},"
            + "\"fallback\":{\"mode\":\"page-safe-fallback\",\"message\":\"Unable to load\"},"
            + "\"releaseMeta\":{\"createdBy\":\"test\",\"createdAt\":\"2026-09-30T00:00:00Z\"}}";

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

    private PageModel.Revision submit(PublicId id, String schema) {
        return publisher.submitRevision(tenant, id, schema, pages.template(id).orElseThrow().version());
    }

    /** 发布即激活（v1 语义）：publish() 同步推进到 PUBLISHED 并移动指针。 */
    private PageModel.Release publishAndFinalize(String schema) {
        PageModel.Revision revision = submit(schema);
        return publisher.publish(tenant, templateId, revision.revision(),
                pages.template(templateId).orElseThrow().version());
    }

    @Test
    void requiresAReadableArticleForExplicitAgreementLinksAtPublishTime() {
        String schema = VALID_V3_PAGE.replace("\"actions\":[]", """
                "actions":[{"id":"rules","actionType":"navigate","config":{
                    "target":"internal-page","pageKey":"agreement",
                    "params":{"docKey":{"type":"literal","value":"TRADING_RULES"}}}}]
                """);
        PageModel.Revision revision = submit(schema);
        long version = pages.template(templateId).orElseThrow().version();
        assertThatThrownBy(() -> publisher.publish(tenant, templateId, revision.revision(), version))
                .isInstanceOf(V2Exception.class)
                .hasMessageContaining("TRADING_RULES");
        assertThat(pages.template(templateId).orElseThrow().publishedRevision()).isNull();
        var linkedPublisher = new PagePublisher(pages, events, clock,
                com.feige.v2.kernel.tx.UnitOfWork.passthrough(), "TRADING_RULES"::equals);
        assertThat(linkedPublisher.publish(tenant, templateId, revision.revision(), version).state())
                .isEqualTo(PageModel.Release.PUBLISHED);
    }

    @Test
    @DisplayName("运行时读取：按 pageKey 取回当前 PUBLISHED 版本")
    void runtimePageResolvesPublishedRelease() {
        PageModel.Release release = publishAndFinalize(VALID_V3_PAGE);

        PagePublisher.RuntimePage view = publisher.publishedRuntimePage(tenant, "freshman-guide");
        assertThat(view.pageKey()).isEqualTo("freshman-guide");
        assertThat(view.releaseId()).isEqualTo(release.id().value());
        assertThat(view.revision()).isEqualTo(1);
        assertThat(view.schema()).contains("3.0");
        assertThat(view.publishedAt()).isEqualTo(T0);
    }

    @Test
    @DisplayName("同逻辑页多方案：发布新方案后兄弟方案自动归档，运行时仍按 pageKey 取到唯一应用方案")
    void publishingVariantArchivesSiblingAndKeepsOneAppliedScheme() {
        PublicId variantId = V2PlatformTestFakes.id();
        pages.insertTemplate(PageModel.Template.create(variantId, V2PlatformTestFakes.SCHOOL_A,
                "freshman-guide-b", "freshman-guide", "新生攻略 · 方案B", T0));

        publishAndFinalize(VALID_V3_PAGE);
        PageModel.Revision variantRevision = submit(variantId, VALID_V3_PAGE);
        PageModel.Release variantRelease = publisher.publish(tenant, variantId, variantRevision.revision(),
                pages.template(variantId).orElseThrow().version());

        assertThat(pages.template(templateId).orElseThrow().state()).isEqualTo(PageModel.Template.ARCHIVED);
        assertThat(pages.template(templateId).orElseThrow().publishedRevision())
                .as("归档只改状态，历史发布事实保留").isNotNull();
        assertThat(pages.template(variantId).orElseThrow().state()).isEqualTo(PageModel.Template.PUBLISHED);

        PagePublisher.RuntimePage view = publisher.publishedRuntimePage(tenant, "freshman-guide");
        assertThat(view.pageKey()).isEqualTo("freshman-guide");
        assertThat(view.releaseId()).isEqualTo(variantRelease.id().value());

        // 归档不是静默改库：被收起的兄弟方案要投一条 offline 回收事件，渲染 worker 才能删旧产物。
        assertThat(events.countOf(EventKind.PAGE_RELEASE_REQUESTED)).isEqualTo(3);
        PagePublisher.PageReleaseRequested archivedEvent =
                (PagePublisher.PageReleaseRequested) events.ofKind(EventKind.PAGE_RELEASE_REQUESTED).get(2).payload();
        assertThat(archivedEvent.offline()).isTrue();
        assertThat(archivedEvent.templateId()).isEqualTo(templateId.value());
        assertThat(archivedEvent.revision()).isEqualTo(1);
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
        publishAndFinalize(VALID_V3_PAGE);
        ActiveTenant outsider = new ActiveTenant(V2PlatformTestFakes.id(),
                V2PlatformTestFakes.SCHOOL_B, V2PlatformTestFakes.SCHOOL_B, ActorRole.SCHOOL_ADMIN, 1L,
                java.util.Set.of());
        assertThatThrownBy(() -> publisher.publishedRuntimePage(outsider, "freshman-guide"))
                .isInstanceOf(V2Exception.class);
    }

    @Test
    @DisplayName("下线：线上 release 标 ROLLED_BACK、模板转 ARCHIVED，并投 offline 回收事件")
    void offlineArchivesPublishedPageAndEmitsOfflineEvent() {
        PageModel.Release published = publishAndFinalize(VALID_V3_PAGE);
        PageModel.Template before = pages.template(templateId).orElseThrow();

        PageModel.Release offline = publisher.offline(tenant, templateId, before.version());

        assertThat(offline.id()).isEqualTo(published.id());
        assertThat(offline.state()).isEqualTo(PageModel.Release.ROLLED_BACK);
        assertThat(pages.template(templateId).orElseThrow().state()).isEqualTo(PageModel.Template.ARCHIVED);
        assertThatThrownBy(() -> publisher.publishedRuntimePage(tenant, "freshman-guide"))
                .as("下线后运行时必须 404，不能继续读旧 release")
                .isInstanceOfSatisfying(V2Exception.class,
                        ex -> assertThat(ex.errorCode()).isEqualTo(ErrorCode.RESOURCE_NOT_FOUND));
        assertThat(events.countOf(EventKind.PAGE_RELEASE_REQUESTED)).isEqualTo(2);
        PagePublisher.PageReleaseRequested event =
                (PagePublisher.PageReleaseRequested) events.ofKind(EventKind.PAGE_RELEASE_REQUESTED).get(1).payload();
        assertThat(event.offline()).isTrue();
        assertThat(event.templateId()).isEqualTo(templateId.value());
        assertThat(event.revision()).isEqualTo(1);
    }

    @Test
    @DisplayName("下线：草稿或已归档页面没有线上版本，按 CONTENT_STATE_TRANSITION_DENIED 拒绝")
    void offlineRejectsTemplateWithoutPublishedVersion() {
        PageModel.Template draft = pages.template(templateId).orElseThrow();
        assertThatThrownBy(() -> publisher.offline(tenant, templateId, draft.version()))
                .isInstanceOfSatisfying(V2Exception.class,
                        ex -> assertThat(ex.errorCode()).isEqualTo(ErrorCode.CONTENT_STATE_TRANSITION_DENIED));

        publishAndFinalize(VALID_V3_PAGE);
        PageModel.Template published = pages.template(templateId).orElseThrow();
        publisher.offline(tenant, templateId, published.version());
        PageModel.Template archived = pages.template(templateId).orElseThrow();
        assertThatThrownBy(() -> publisher.offline(tenant, templateId, archived.version()))
                .as("ARCHIVED 不是可再次下线的线上态")
                .isInstanceOfSatisfying(V2Exception.class,
                        ex -> assertThat(ex.errorCode()).isEqualTo(ErrorCode.CONTENT_STATE_TRANSITION_DENIED));
    }

    @Test
    @DisplayName("下线：模板版本不是期望值按 OPTIMISTIC_LOCK_CONFLICT 拒绝")
    void offlineRejectsStaleTemplateVersion() {
        publishAndFinalize(VALID_V3_PAGE);
        PageModel.Template current = pages.template(templateId).orElseThrow();
        assertThatThrownBy(() -> publisher.offline(tenant, templateId, current.version() + 1))
                .isInstanceOfSatisfying(V2Exception.class,
                        ex -> assertThat(ex.errorCode()).isEqualTo(ErrorCode.OPTIMISTIC_LOCK_CONFLICT));
    }

    @Test
    @DisplayName("下线后可重新发布历史 revision：ARCHIVED 不是不可逆终态")
    void archivedTemplateCanBeRepublished() {
        publishAndFinalize(VALID_V3_PAGE);
        PageModel.Template published = pages.template(templateId).orElseThrow();
        publisher.offline(tenant, templateId, published.version());

        PageModel.Template archived = pages.template(templateId).orElseThrow();
        PageModel.Release republished = publisher.publish(tenant, templateId, 1, archived.version());

        assertThat(republished.state()).isEqualTo(PageModel.Release.PUBLISHED);
        assertThat(pages.template(templateId).orElseThrow().state()).isEqualTo(PageModel.Template.PUBLISHED);
        assertThat(publisher.publishedRuntimePage(tenant, "freshman-guide").revision()).isEqualTo(1);
        assertThat(events.countOf(EventKind.PAGE_RELEASE_REQUESTED)).isEqualTo(3);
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
        // 发布被篡改的修订必须被拒绝（上线闸门对发布与回滚同判据），而不是把坏内容推到线上
        assertThatThrownBy(() -> publisher.publish(tenant, templateId, 1,
                pages.template(templateId).orElseThrow().version()))
                .isInstanceOf(V2Exception.class)
                .hasMessageContaining("疑似被改写");
        // 回滚到被篡改的修订同样被拒绝：先发一条干净修订占住线上版本
        submit("{\"blocks\":[\"v2\"]}");
        publisher.publish(tenant, templateId, 2,
                pages.template(templateId).orElseThrow().version());
        assertThatThrownBy(() -> publisher.rollback(tenant, templateId, 1,
                pages.template(templateId).orElseThrow().version()))
                .isInstanceOf(V2Exception.class)
                .hasMessageContaining("疑似被改写");
    }

    @Test
    @DisplayName("发布即激活：指针同步推进、outbox 事件仍投递、release 终态 PUBLISHED")
    void publishActivatesImmediatelyAndStillEmitsOutbox() {
        submit("{\"blocks\":[\"a\"]}");
        int templateVersion = (int) pages.template(templateId).orElseThrow().version();
        PageModel.Release release = publisher.publish(tenant, templateId, 1, templateVersion);

        assertThat(release.state()).isEqualTo(PageModel.Release.PUBLISHED);
        assertThat(events.ofKind(EventKind.PAGE_RELEASE_REQUESTED)).hasSize(1);
        PagePublisher.PageReleaseRequested payload =
                (PagePublisher.PageReleaseRequested) events.ofKind(EventKind.PAGE_RELEASE_REQUESTED).get(0).payload();
        assertThat(payload.revision()).isEqualTo(1);
        assertThat(payload.rollback()).isFalse();
        assertThat(pages.template(templateId).orElseThrow().publishedRevision()).isEqualTo(1);
        assertThat(pages.release(release.id()).orElseThrow().state()).isEqualTo(PageModel.Release.PUBLISHED);
    }

    @Test
    @DisplayName("幂等守卫：同一页面存在进行中的发布单时重复发布被拒（§7.1）")
    void duplicateActivePublishIsRejected() {
        submit("{\"blocks\":[\"a\"]}");
        // 直接放入一条进行中的发布单，模拟并发重复发布到达
        pages.appendRelease(PageModel.Release.pending(PublicId.random(), tenant.tenantId(), templateId, 1,
                tenant.actorId()));
        long version = pages.template(templateId).orElseThrow().version();
        assertThatThrownBy(() -> publisher.publish(tenant, templateId, 1, version))
                .isInstanceOfSatisfying(V2Exception.class,
                        ex -> assertThat(ex.errorCode()).isEqualTo(ErrorCode.CONFLICT))
                .hasMessageContaining("进行中的发布单");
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
        publisher.publish(tenant, templateId, 1,
                pages.template(templateId).orElseThrow().version());
        PageModel.Release second = publisher.publish(tenant, templateId, 2,
                pages.template(templateId).orElseThrow().version());

        PageModel.Release live = pages.publishedRelease(templateId).orElseThrow();
        assertThat(live.revision()).isEqualTo(2);
        String historyBefore = pages.releaseHistory(templateId, 10).toString();

        PageModel.Release rollback = publisher.rollback(tenant, templateId, 1,
                pages.template(templateId).orElseThrow().version());

        assertThat(rollback.rollbackOf()).isEqualTo(second.id());
        assertThat(rollback.revision()).isEqualTo(1);
        // v1 发布即激活语义：回滚同样同步生效（指针立即指向旧修订）
        assertThat(rollback.state()).isEqualTo(PageModel.Release.PUBLISHED);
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
        publisher.publish(tenant, templateId, 1,
                pages.template(templateId).orElseThrow().version());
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
        // 发布即激活，所以这里直接构造一个非终态 release 来验证 markResult 的单向迁移
        PageModel.Release release = PageModel.Release.pending(PublicId.random(), tenant.tenantId(),
                templateId, 1, tenant.actorId());
        pages.appendRelease(release);
        publisher.markResult(release.id(), false, "渲染超时");
        assertThat(pages.release(release.id()).orElseThrow().state()).isEqualTo(PageModel.Release.FAILED);
        assertThat(pages.release(release.id()).orElseThrow().failureReason()).isEqualTo("渲染超时");
        assertThatThrownBy(() -> publisher.markResult(release.id(), true, null))
                .isInstanceOf(V2Exception.class)
                .extracting(error -> ((V2Exception) error).errorCode())
                .isEqualTo(ErrorCode.CONTENT_STATE_TRANSITION_DENIED);
    }

    @Test
    @DisplayName("上线闸门一：v3 修订预检不过不发版（闸门在服务层，不依赖控制器先检）")
    void publishRejectsSchemaFailingRedlinePrecheck() {
        // 合法 v3 的 title 被抽掉：预检必失败，但草稿提交不做逐字段 v3 校验（schema 上限之外只校验体积），
        // 所以这道闸门必须留在发布处
        String broken = VALID_V3_PAGE.replace("\"title\":\"Home\"", "\"titleX\":\"Home\"");
        PageModel.Revision revision = submit(broken);
        long version = pages.template(templateId).orElseThrow().version();
        assertThatThrownBy(() -> publisher.publish(tenant, templateId, revision.revision(), version))
                .isInstanceOfSatisfying(V2Exception.class,
                        ex -> assertThat(ex.errorCode()).isEqualTo(ErrorCode.VALIDATION_FAILED));
        // 被拒绝后页面仍无线上版本（不能半激活）
        assertThat(pages.publishedRelease(templateId)).isEmpty();
        assertThat(pages.template(templateId).orElseThrow().publishedRevision()).isNull();
    }

    @Test
    @DisplayName("上线闸门二：回滚到预检不过的旧修订同样被拒（新旧判据同口径）")
    void rollbackRejectsSchemaFailingRedlinePrecheck() {
        String broken = VALID_V3_PAGE.replace("\"title\":\"Home\"", "\"titleX\":\"Home\"");
        submit(broken);
        submit(VALID_V3_PAGE);
        publisher.publish(tenant, templateId, 2, pages.template(templateId).orElseThrow().version());
        long version = pages.template(templateId).orElseThrow().version();
        assertThatThrownBy(() -> publisher.rollback(tenant, templateId, 1, version))
                .isInstanceOfSatisfying(V2Exception.class,
                        ex -> assertThat(ex.errorCode()).isEqualTo(ErrorCode.VALIDATION_FAILED));
        // 线上版本没被换掉
        assertThat(pages.publishedRelease(templateId).orElseThrow().revision()).isEqualTo(2);
    }

    @Test
    @DisplayName("上线闸门三：存量 v2 block 修订不做 v3 预检（判定只按 schemaVersion）")
    void legacyBlockSchemaSkipsV3Precheck() {
        PageModel.Revision revision = submit("{\"blocks\":[\"a\"]}");
        PageModel.Release release = publisher.publish(tenant, templateId, revision.revision(),
                pages.template(templateId).orElseThrow().version());
        assertThat(release.state()).isEqualTo(PageModel.Release.PUBLISHED);
        assertThat(pages.publishedRelease(templateId).orElseThrow().revision()).isEqualTo(1);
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

        @Override
        public List<PageModel.PublishedSchema> publishedSchemas(long tenantId, String afterSlug, int limit) {
            throw new UnsupportedOperationException("Published schema scanning is covered by the MySQL adapter test");
        }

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
        public Optional<PageModel.Template> findAppliedByPageKey(long tenantId, String pageKey) {
            return templates.values().stream()
                    .filter(row -> row.tenantId() == tenantId && row.pageKey().equals(pageKey)
                            && PageModel.Template.PUBLISHED.equals(row.state())
                            && row.publishedRevision() != null)
                    .findFirst();
        }

        @Override
        public List<PageModel.ArchivedSibling> archivePublishedSiblings(long tenantId, String pageKey,
                                                                       PublicId exceptTemplateId,
                                                                       java.time.Instant at) {
            List<PageModel.ArchivedSibling> archived = new ArrayList<>();
            for (PageModel.Template row : List.copyOf(templates.values())) {
                if (row.tenantId() != tenantId || !row.pageKey().equals(pageKey)
                        || row.id().equals(exceptTemplateId)
                        || !PageModel.Template.PUBLISHED.equals(row.state())) {
                    continue;
                }
                for (PageModel.Release release : List.copyOf(releases.values())) {
                    if (release.templateId().equals(row.id())
                            && PageModel.Release.PUBLISHED.equals(release.state())) {
                        archived.add(new PageModel.ArchivedSibling(row.id(), release.id(), release.revision()));
                    }
                }
                templates.put(row.id(), new PageModel.Template(row.id(), row.tenantId(), row.slug(), row.pageKey(),
                        row.name(), PageModel.Template.ARCHIVED, row.headRevision(), row.publishedRevision(),
                        row.version() + 1, row.createdAt(), at));
                for (PageModel.Release release : List.copyOf(releases.values())) {
                    if (release.templateId().equals(row.id())
                            && PageModel.Release.PUBLISHED.equals(release.state())) {
                        releases.put(release.id(), release.rolledBack());
                    }
                }
            }
            return archived;
        }

        @Override
        public int purgeRevisions(int keepLatestPerTemplate, java.time.Instant olderThan) {
            // 替身只守发布/回滚的状态迁移；历史回收的 SQL 语义由仓储层 IT 覆盖，这里不做删除。
            return 0;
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
        public List<PageModel.RevisionSummary> revisionSummaries(PublicId templateId, int limit) {
            return revisions.values().stream().filter(row -> row.templateId().equals(templateId))
                    .map(row -> new PageModel.RevisionSummary(row.revision(), row.createdBy(), row.createdAt()))
                    .limit(limit).toList();
        }

        @Override
        public boolean appendRelease(PageModel.Release release) {
            // 与 V43 uk_page_release_active 同语义：同模板最多一个进行中的发布单
            boolean incomingActive = PageModel.Release.PENDING.equals(release.state())
                    || PageModel.Release.RENDERING.equals(release.state());
            if (incomingActive) {
                boolean hasActive = releases.values().stream().anyMatch(row ->
                        row.templateId().equals(release.templateId())
                                && (PageModel.Release.PENDING.equals(row.state())
                                        || PageModel.Release.RENDERING.equals(row.state())));
                if (hasActive) {
                    return false;
                }
            }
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
        public List<PageModel.Release> releaseHistoryForTenant(long tenantId, int limit) {
            return releases.values().stream().filter(row -> row.tenantId() == tenantId)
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
