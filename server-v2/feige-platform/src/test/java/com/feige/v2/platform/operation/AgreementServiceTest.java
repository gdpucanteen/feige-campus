package com.feige.v2.platform.operation;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.error.V2Exception;
import com.feige.v2.kernel.time.TimeProvider;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * 协议/政策文档应用服务（V109）：状态机与可见性规则的单元测试。
 *
 * <p>覆盖：
 * <ul>
 *   <li>listAll / getByKey / getPublished 三读路径；</li>
 *   <li>update 编辑草稿/下线文档，PUBLISHED 行另存独立草稿；</li>
 *   <li>publish：草稿/下线文档 → PUBLISHED；无草稿的 PUBLISHED → PUBLISHED 409；</li>
 *   <li>offline：PUBLISHED → OFFLINE；DRAFT/OFFLINE 409；</li>
 *   <li>非已知 docKey 400；空字段 400；</li>
 *   <li>公开读：DRAFT/OFFLINE/不存在 → 404（不泄漏草稿存在）。</li>
 * </ul>
 */
@DisplayName("协议/政策文档服务（V109）")
class AgreementServiceTest {

    private static final Instant T0 = Instant.parse("2026-10-25T00:00:00Z");
    private static final Instant T1 = T0.plusSeconds(60);

    private InMemoryAgreementStore store;
    private AgreementService service;

    @BeforeEach
    void setUp() {
        store = new InMemoryAgreementStore();
        store.seed(new AgreementDocument(AgreementDocument.KEY_USER_AGREEMENT, "用户协议",
                "<p>占位</p>", "v0.1", AgreementDocument.Status.DRAFT, "system", T0, T0));
        store.seed(new AgreementDocument(AgreementDocument.KEY_PRIVACY_POLICY, "隐私政策",
                "<p>占位</p>", "v0.1", AgreementDocument.Status.PUBLISHED, "admin-1", T0, T0));
        store.seed(new AgreementDocument(AgreementDocument.KEY_RIDER_AGREEMENT, "骑手协议",
                "<p>占位</p>", "v0.1", AgreementDocument.Status.OFFLINE, "admin-2", T0, T0));
        service = new AgreementService(store, TimeProvider.fixed(T1));
    }

    @Test
    @DisplayName("listAll：返回所有已登记行（含 DRAFT/PUBLISHED/OFFLINE），按 docKey 字典序")
    void listAllReturnsAll() {
        List<AgreementDocument.Summary> items = service.listAll(null, 50).items();
        assertThat(items).extracting(AgreementDocument.Summary::docKey)
                .containsExactly(AgreementDocument.KEY_PRIVACY_POLICY,
                        AgreementDocument.KEY_RIDER_AGREEMENT,
                        AgreementDocument.KEY_USER_AGREEMENT);
    }

    @Test
    @DisplayName("平台管理员可新建任意编号的规则草稿；服务端生成稳定键并清洗正文")
    void createArticleDraftWithGeneratedKey() {
        AgreementDocument created = service.createArticle("教材交易规则", "<p onclick=\"x()\">请妥善验货</p>",
                "v1.0", "admin-9");

        assertThat(created.docKey()).matches("ARTICLE_[0-9A-F_]{36}");
        assertThat(created.title()).isEqualTo("教材交易规则");
        assertThat(created.content()).contains("请妥善验货").doesNotContain("onclick");
        assertThat(created.version()).isEqualTo("v1.0");
        assertThat(created.status()).isEqualTo(AgreementDocument.Status.DRAFT);
        assertThat(service.getByKey(created.docKey())).isEqualTo(created);
    }

    @Test
    @DisplayName("任意文章键限制为安全大写标识符，禁止路径分隔符和空格")
    void rejectsUnsafeArticleKey() {
        assertThatThrownBy(() -> service.getByKey("ARTICLE/PRIVATE"))
                .extracting(error -> ((V2Exception) error).errorCode())
                .isEqualTo(ErrorCode.VALIDATION_FAILED);
    }

    @Test
    @DisplayName("公开目录：只列已发布摘要，不泄漏草稿、下线或操作者")
    void listPublishedOnlyReturnsPublicSummaries() {
        List<AgreementDocument.Summary> items = service.listPublished(null, 50).items();
        assertThat(items).extracting(AgreementDocument.Summary::docKey)
                .containsExactly(AgreementDocument.KEY_PRIVACY_POLICY);
        assertThat(items.get(0).title()).isEqualTo("隐私政策");
        assertThat(items.get(0).version()).isEqualTo("v0.1");
    }

    @Test
    @DisplayName("任意数量的文章摘要使用 docKey keyset 游标且每页遵循请求上限")
    void summariesAreCursorPaged() {
        for (int i = 0; i < 105; i++) {
            String key = "ARTICLE_" + String.format("%03d", i);
            store.seed(new AgreementDocument(key, "規則 " + i, "<p>規則</p>", "v1",
                    AgreementDocument.Status.PUBLISHED, "admin", T0, T0));
        }
        AgreementDocumentPage first = service.listPublished(null, 40);
        AgreementDocumentPage second = service.listPublished(first.nextCursor(), 40);
        AgreementDocumentPage third = service.listPublished(second.nextCursor(), 40);
        assertThat(first.items()).hasSize(40);
        assertThat(first.hasMore()).isTrue();
        assertThat(second.items()).hasSize(40);
        assertThat(second.items().get(0).docKey()).isGreaterThan(first.items().get(39).docKey());
        assertThat(third.items()).hasSize(26);
        assertThat(third.hasMore()).isFalse();
        assertThatThrownBy(() -> service.listAll(null, 101))
                .extracting(error -> ((V2Exception) error).errorCode())
                .isEqualTo(ErrorCode.VALIDATION_FAILED);
    }

    @Test
    @DisplayName("getPublished：只回 PUBLISHED；DRAFT/OFFLINE/未知键一律 404")
    void getPublishedOnlyReturnsPublished() {
        AgreementDocument pub = service.getPublished(AgreementDocument.KEY_PRIVACY_POLICY);
        assertThat(pub.status()).isEqualTo(AgreementDocument.Status.PUBLISHED);

        assertThatThrownBy(() -> service.getPublished(AgreementDocument.KEY_USER_AGREEMENT))
                .extracting(error -> ((V2Exception) error).errorCode())
                .isEqualTo(ErrorCode.RESOURCE_NOT_FOUND);
        assertThatThrownBy(() -> service.getPublished(AgreementDocument.KEY_RIDER_AGREEMENT))
                .extracting(error -> ((V2Exception) error).errorCode())
                .isEqualTo(ErrorCode.RESOURCE_NOT_FOUND);
        assertThatThrownBy(() -> service.getPublished("NOT/A_KEY"))
                .extracting(error -> ((V2Exception) error).errorCode())
                .isEqualTo(ErrorCode.VALIDATION_FAILED);
    }

    @Test
    @DisplayName("update：DRAFT 行可改写；改写后 version/title/content 落库，updatedBy=admin")
    void updateDraft() {
        AgreementDocument updated = service.update(AgreementDocument.KEY_USER_AGREEMENT,
                "用户协议 v1", "<p>新正文</p>", "v1.0", 0L, "admin-9");
        assertThat(updated.title()).isEqualTo("用户协议 v1");
        assertThat(updated.content()).isEqualTo("<p>新正文</p>");
        assertThat(updated.version()).isEqualTo("v1.0");
        assertThat(updated.updatedBy()).isEqualTo("admin-9");
        assertThat(updated.updatedAt()).isEqualTo(T1);
        assertThat(updated.editRevision()).isEqualTo(1L);
    }

    @Test
    @DisplayName("update：服务端清洗富文本脚本、事件属性和危险链接，同时保留安全格式与素材替代文字")
    void updateSanitizesRichText() {
        AgreementDocument updated = service.update(AgreementDocument.KEY_USER_AGREEMENT,
                "交易规则", "<h2>交易规则</h2><p onclick=\"steal()\">请查看"
                        + "<a href=\"javascript:steal()\">不安全链接</a>"
                        + "<a href=\"/v2/pages/agreement/index?docKey=TRADING_RULES\">规则中心</a>"
                        + "<a href=\"//external.example.test/rule\">协议外跳转</a>"
                        + "<img src=\"/api/v2/agreements/images/018d359e-7825-7000-8000-000000000001/preview\" alt=\"商品正面\">"
                        + "<script>steal()</script></p>",
                "v1.0", 0L, "admin-9");

        assertThat(updated.content()).contains("<h2>交易规则</h2>", "商品正面",
                "href=\"/v2/pages/agreement/index?docKey=TRADING_RULES\"");
        assertThat(updated.content()).doesNotContain("onclick", "javascript:", "<script", "steal()");
        assertThat(updated.content()).doesNotContain("href=\"//external.example.test/rule\"");
        assertThat(updated.content()).doesNotContain("data:image/svg+xml");
    }

    @Test
    @DisplayName("公开阅读：旧存量正文也在返回前清洗危险 HTML")
    void publicReadSanitizesLegacyContent() {
        store.seed(new AgreementDocument(AgreementDocument.KEY_PRIVACY_POLICY, "隐私政策",
                "<p onmouseover=\"steal()\">安全正文<script>steal()</script></p>", "v1.0",
                AgreementDocument.Status.PUBLISHED, "system", T0, T0));

        AgreementDocument published = service.getPublished(AgreementDocument.KEY_PRIVACY_POLICY);

        assertThat(published.content()).contains("安全正文");
        assertThat(published.content()).doesNotContain("onmouseover", "<script", "steal()");
    }

    @Test
    @DisplayName("update：正文经白名单清理后为空时拒绝保存，不清空现有草稿")
    void updateRejectsContentRemovedBySanitizer() {
        assertThatThrownBy(() -> service.update(AgreementDocument.KEY_USER_AGREEMENT,
                "用户协议", "<script>steal()</script>", "v1.0", 0L, "admin-9"))
                .extracting(error -> ((V2Exception) error).errorCode())
                .isEqualTo(ErrorCode.VALIDATION_FAILED);

        assertThat(store.findByKey(AgreementDocument.KEY_USER_AGREEMENT).orElseThrow().content())
                .isEqualTo("<p>占位</p>");
    }

    @Test
    @DisplayName("线上草稿编辑使用修订号，旧版编辑不会覆盖新草稿")
    void updatePublishedRejectsStaleRevision() {
        service.update(AgreementDocument.KEY_PRIVACY_POLICY,
                "第一版草稿", "<p>第一版草稿</p>", "v0.2", 0L, "admin-8");
        assertThatThrownBy(() -> service.update(AgreementDocument.KEY_PRIVACY_POLICY,
                "新标题", "<p>新</p>", "v1.0", 0L, "admin-9"))
                .extracting(error -> ((V2Exception) error).errorCode())
                .isEqualTo(ErrorCode.CONFLICT);
    }

    @Test
    @DisplayName("已发布正文保持在线；下一版草稿独立编辑，发布后才切换公开版本")
    void publishedArticleCanPrepareNextRevisionWithoutTakingCurrentVersionOffline() {
        String key = AgreementDocument.KEY_PRIVACY_POLICY;
        AgreementDocument draft = service.update(key, "隐私政策新版", "<p>新版正文</p>",
                "v0.2", 0L, "admin-9");

        assertThat(draft.status()).isEqualTo(AgreementDocument.Status.DRAFT);
        assertThat(service.getPublished(key).content()).isEqualTo("<p>占位</p>");
        assertThat(service.getPublished(key).version()).isEqualTo("v0.1");
        assertThat(service.getByKey(key).content()).isEqualTo("<p>新版正文</p>");

        AgreementDocument published = service.publish(key, draft.editRevision(), "admin-9");
        assertThat(published.status()).isEqualTo(AgreementDocument.Status.PUBLISHED);
        assertThat(service.getPublished(key).content()).isEqualTo("<p>新版正文</p>");
        assertThat(service.getPublished(key).version()).isEqualTo("v0.2");
    }

    @Test
    @DisplayName("下线有待发布草稿的文档只撤下线上版，草稿可继续保留并随后发布")
    void offlinePublishedDocumentKeepsItsDraftPrivate() {
        String key = AgreementDocument.KEY_PRIVACY_POLICY;
        AgreementDocument draft = service.update(key, "下一版", "<p>下一版正文</p>",
                "v0.2", 0L, "admin-9");

        AgreementDocument offline = service.offline(key, 0L, "admin-9");
        assertThat(offline.status()).isEqualTo(AgreementDocument.Status.OFFLINE);
        assertThatThrownBy(() -> service.getPublished(key))
                .extracting(error -> ((V2Exception) error).errorCode())
                .isEqualTo(ErrorCode.RESOURCE_NOT_FOUND);
        assertThat(service.getByKey(key).content()).isEqualTo(draft.content());
        AgreementDocument edited = service.update(key, "下一版补充", "<p>下一版补充正文</p>",
                "v0.2", draft.editRevision(), "admin-9");
        assertThat(service.publish(key, edited.editRevision(), "admin-9").content())
                .isEqualTo("<p>下一版补充正文</p>");
    }

    @Test
    @DisplayName("并发发布抢在草稿更新前提交时，更新返回 409 且线上正文不变")
    void updateCannotOverwriteConcurrentPublish() {
        store.beforeUpdate = () -> store.seed(new AgreementDocument(
                AgreementDocument.KEY_USER_AGREEMENT, "已发布标题", "<p>已发布正文</p>", "v1.0",
                AgreementDocument.Status.PUBLISHED, "other-admin", T1, T0, 1L));

        assertThatThrownBy(() -> service.update(AgreementDocument.KEY_USER_AGREEMENT,
                "过期草稿标题", "<p>过期草稿正文</p>", "v2.0", 0L, "admin-9"))
                .extracting(error -> ((V2Exception) error).errorCode())
                .isEqualTo(ErrorCode.CONFLICT);
        AgreementDocument published = store.findByKey(AgreementDocument.KEY_USER_AGREEMENT).orElseThrow();
        assertThat(published.content()).isEqualTo("<p>已发布正文</p>");
        assertThat(published.updatedBy()).isEqualTo("other-admin");
    }

    @Test
    @DisplayName("两个管理员同开草稿时，后保存的旧内容不能覆盖先保存的正文")
    void updateCannotOverwriteConcurrentDraftEdit() {
        store.beforeUpdate = () -> store.seed(new AgreementDocument(
                AgreementDocument.KEY_USER_AGREEMENT, "甲的标题", "<p>甲的正文</p>", "v1.0",
                AgreementDocument.Status.DRAFT, "admin-a", T1.plusSeconds(1), T0, 1L));

        assertThatThrownBy(() -> service.update(AgreementDocument.KEY_USER_AGREEMENT,
                "乙的过期标题", "<p>乙的过期正文</p>", "v2.0", 0L, "admin-b"))
                .extracting(error -> ((V2Exception) error).errorCode())
                .isEqualTo(ErrorCode.CONFLICT);
        AgreementDocument latest = store.findByKey(AgreementDocument.KEY_USER_AGREEMENT).orElseThrow();
        assertThat(latest.content()).isEqualTo("<p>甲的正文</p>");
        assertThat(latest.updatedBy()).isEqualTo("admin-a");
    }

    @Test
    @DisplayName("update：OFFLINE 行可改写（回炉后再 publish）")
    void updateOfflineAllowed() {
        AgreementDocument updated = service.update(AgreementDocument.KEY_RIDER_AGREEMENT,
                "骑手协议 v2", "<p>v2</p>", "v2.0", 0L, "admin-9");
        assertThat(updated.version()).isEqualTo("v2.0");
    }

    @Test
    @DisplayName("update：标题/正文/版本空白 400")
    void updateValidation() {
        assertThatThrownBy(() -> service.update(AgreementDocument.KEY_USER_AGREEMENT,
                " ", "<p>x</p>", "v1", 0L, "admin"))
                .extracting(error -> ((V2Exception) error).errorCode())
                .isEqualTo(ErrorCode.VALIDATION_FAILED);
        assertThatThrownBy(() -> service.update(AgreementDocument.KEY_USER_AGREEMENT,
                "t", " ", "v1", 0L, "admin"))
                .extracting(error -> ((V2Exception) error).errorCode())
                .isEqualTo(ErrorCode.VALIDATION_FAILED);
        assertThatThrownBy(() -> service.update(AgreementDocument.KEY_USER_AGREEMENT,
                "t", "<p>x</p>", " ", 0L, "admin"))
                .extracting(error -> ((V2Exception) error).errorCode())
                .isEqualTo(ErrorCode.VALIDATION_FAILED);
    }

    @Test
    @DisplayName("publish：DRAFT → PUBLISHED；OFFLINE → PUBLISHED（重新上线）")
    void publishTransitions() {
        AgreementDocument fromDraft = service.publish(AgreementDocument.KEY_USER_AGREEMENT, 0L, "admin-9");
        assertThat(fromDraft.status()).isEqualTo(AgreementDocument.Status.PUBLISHED);

        AgreementDocument fromOffline = service.publish(AgreementDocument.KEY_RIDER_AGREEMENT, 0L, "admin-9");
        assertThat(fromOffline.status()).isEqualTo(AgreementDocument.Status.PUBLISHED);
    }

    @Test
    @DisplayName("publish：已是 PUBLISHED 409")
    void publishAlreadyPublished() {
        assertThatThrownBy(() -> service.publish(AgreementDocument.KEY_PRIVACY_POLICY, 0L, "admin-9"))
                .extracting(error -> ((V2Exception) error).errorCode())
                .isEqualTo(ErrorCode.CONFLICT);
    }

    @Test
    @DisplayName("发布前草稿被另一管理员改写时，不能发布未经确认的新正文")
    void publishCannotCommitConcurrentDraftEdit() {
        store.beforeTransition = () -> store.seed(new AgreementDocument(
                AgreementDocument.KEY_USER_AGREEMENT, "另一管理员的标题", "<p>另一管理员的正文</p>", "v2.0",
                AgreementDocument.Status.DRAFT, "other-admin", T1, T0, 1L));

        assertThatThrownBy(() -> service.publish(AgreementDocument.KEY_USER_AGREEMENT, 0L, "stale-admin"))
                .extracting(error -> ((V2Exception) error).errorCode())
                .isEqualTo(ErrorCode.CONFLICT);
        AgreementDocument latest = store.findByKey(AgreementDocument.KEY_USER_AGREEMENT).orElseThrow();
        assertThat(latest.status()).isEqualTo(AgreementDocument.Status.DRAFT);
        assertThat(latest.content()).isEqualTo("<p>另一管理员的正文</p>");
    }

    @Test
    @DisplayName("管理列表修订号过期时不能发布新草稿")
    void publishRejectsStaleListRevision() {
        store.seed(new AgreementDocument(AgreementDocument.KEY_USER_AGREEMENT, "新草稿", "<p>新正文</p>",
                "v2", AgreementDocument.Status.DRAFT, "other-admin", T1, T0, 1L));

        assertThatThrownBy(() -> service.publish(AgreementDocument.KEY_USER_AGREEMENT, 0L, "stale-admin"))
                .extracting(error -> ((V2Exception) error).errorCode())
                .isEqualTo(ErrorCode.CONFLICT);
        assertThat(store.findByKey(AgreementDocument.KEY_USER_AGREEMENT).orElseThrow().status())
                .isEqualTo(AgreementDocument.Status.DRAFT);
    }

    @Test
    @DisplayName("offline：PUBLISHED → OFFLINE；DRAFT/OFFLINE 409")
    void offlineTransitions() {
        AgreementDocument off = service.offline(AgreementDocument.KEY_PRIVACY_POLICY, 0L, "admin-9");
        assertThat(off.status()).isEqualTo(AgreementDocument.Status.OFFLINE);

        assertThatThrownBy(() -> service.offline(AgreementDocument.KEY_USER_AGREEMENT, 0L, "admin-9"))
                .extracting(error -> ((V2Exception) error).errorCode())
                .isEqualTo(ErrorCode.CONFLICT);
        assertThatThrownBy(() -> service.offline(AgreementDocument.KEY_RIDER_AGREEMENT, 0L, "admin-9"))
                .extracting(error -> ((V2Exception) error).errorCode())
                .isEqualTo(ErrorCode.CONFLICT);
    }

    @Test
    @DisplayName("并发抢跑：仓储 CAS 返回 0 行（行不存在或状态已被并发方改走）时回 409 而不是谎报")
    void concurrentRaceReturnsConflict() {
        // 把 UserAgreement 行的状态直接改成与"期望迁移起点"不一致，模拟并发方抢跑：
        // 服务层调 publish(DRAFT → PUBLISHED)，但仓储层已经把行改成 PUBLISHED，
        // WHERE status=DRAFT 谓词命中 0 行 → 服务层回读最新态抛 CONFLICT。
        store.seed(new AgreementDocument(AgreementDocument.KEY_USER_AGREEMENT, "用户协议",
                "<p>已被并发发布</p>", "v0.1", AgreementDocument.Status.PUBLISHED, "other-admin", T1, T0));
        assertThatThrownBy(() -> service.publish(AgreementDocument.KEY_USER_AGREEMENT, 0L, "admin-9"))
                .extracting(error -> ((V2Exception) error).errorCode())
                .isEqualTo(ErrorCode.CONFLICT);
    }

    /** 测试用内存仓储：直接在 Map 上做行级 update，状态迁移用 CAS 谓词模拟并发。 */
    private static final class InMemoryAgreementStore implements AgreementStore {
        private final List<AgreementDocument> rows = new ArrayList<>();
        private final List<AgreementDocument> onlineDrafts = new ArrayList<>();
        private Runnable beforeUpdate;
        private Runnable beforeTransition;

        void seed(AgreementDocument doc) {
            rows.removeIf(r -> r.docKey().equals(doc.docKey()));
            rows.add(doc);
        }

        @Override
        public AgreementDocumentPage listSummaries(String before, boolean publishedOnly, int limit, String category) {
            List<AgreementDocument.Summary> rows = this.rows.stream()
                    .filter(row -> before == null || row.docKey().compareTo(before) > 0)
                    .filter(row -> !publishedOnly || row.status() == AgreementDocument.Status.PUBLISHED)
                    .sorted((a, b) -> a.docKey().compareTo(b.docKey()))
                    .map(AgreementDocument::toSummary).toList();
            boolean hasMore = rows.size() > limit;
            List<AgreementDocument.Summary> items = hasMore ? rows.subList(0, limit) : rows;
            return new AgreementDocumentPage(items, hasMore ? items.get(items.size() - 1).docKey() : null, hasMore);
        }

        @Override
        public Optional<AgreementDocument.Summary> findSummaryByKey(String docKey) {
            return rows.stream().filter(row -> row.docKey().equals(docKey))
                    .map(AgreementDocument::toSummary).findFirst();
        }

        @Override
        public Optional<AgreementDocument> findByKey(String docKey) {
            return rows.stream().filter(r -> r.docKey().equals(docKey)).findFirst();
        }

        @Override
        public Optional<AgreementDocument> findOnlineDraft(String docKey) {
            return onlineDrafts.stream().filter(r -> r.docKey().equals(docKey)).findFirst();
        }

        @Override
        public int saveOnlineDraft(String docKey, long expectedEditRevision, String title,
                                   String content, String version, String updatedBy, Instant at,
                                   AgreementDirectory directory) {
            AgreementDocument main = findByKey(docKey).orElse(null);
            AgreementDocument draft = findOnlineDraft(docKey).orElse(null);
            if (main == null || (draft == null && main.status() != AgreementDocument.Status.PUBLISHED)) return 0;
            long actualRevision = draft == null ? main.editRevision() : draft.editRevision();
            if (actualRevision != expectedEditRevision) return 0;
            onlineDrafts.removeIf(r -> r.docKey().equals(docKey));
            onlineDrafts.add(new AgreementDocument(docKey, title, content, version,
                    AgreementDocument.Status.DRAFT, updatedBy, at,
                    draft == null ? at : draft.createdAt(), actualRevision + 1, directory));
            return 1;
        }

        @Override
        public int publishOnlineDraft(String docKey, long expectedDraftRevision, String updatedBy, Instant at) {
            AgreementDocument main = findByKey(docKey).orElse(null);
            AgreementDocument draft = findOnlineDraft(docKey).orElse(null);
            if (main == null || draft == null || draft.editRevision() != expectedDraftRevision) return 0;
            seed(new AgreementDocument(docKey, draft.title(), draft.content(), draft.version(),
                    AgreementDocument.Status.PUBLISHED, updatedBy, at, main.createdAt(),
                    draft.editRevision() + 1, draft.directory()));
            onlineDrafts.removeIf(r -> r.docKey().equals(docKey));
            return 1;
        }

        @Override
        public int insertDraft(AgreementDocument document) {
            if (rows.stream().anyMatch(row -> row.docKey().equals(document.docKey()))) return 0;
            rows.add(document);
            return 1;
        }

        @Override
        public AgreementRevisionPage listPublishedRevisions(String docKey, String before) {
            return new AgreementRevisionPage(List.of(), null, false);
        }

        @Override
        public Optional<AgreementPublishedRevision> findPublishedRevision(String docKey, String revisionId) {
            return Optional.empty();
        }

        @Override
        public int updateContent(String docKey, AgreementDocument.Status expectedFrom,
                                 long expectedEditRevision,
                                 String title, String content, String version,
                                 String updatedBy, Instant at, AgreementDirectory directory) {
            if (beforeUpdate != null) {
                Runnable callback = beforeUpdate;
                beforeUpdate = null;
                callback.run();
            }
            for (int i = 0; i < rows.size(); i++) {
                AgreementDocument r = rows.get(i);
                if (r.docKey().equals(docKey) && r.status() == expectedFrom
                        && r.editRevision() == expectedEditRevision) {
                    rows.set(i, new AgreementDocument(docKey, title, content, version, r.status(),
                            updatedBy, at, r.createdAt(), r.editRevision() + 1, directory));
                    return 1;
                }
            }
            return 0;
        }

        @Override
        public int transitionStatus(String docKey, AgreementDocument.Status expectedFrom,
                                    long expectedEditRevision,
                                    AgreementDocument.Status target, String updatedBy, Instant at) {
            if (beforeTransition != null) {
                Runnable callback = beforeTransition;
                beforeTransition = null;
                callback.run();
            }
            for (int i = 0; i < rows.size(); i++) {
                AgreementDocument r = rows.get(i);
                if (r.docKey().equals(docKey) && r.status() == expectedFrom
                        && r.editRevision() == expectedEditRevision) {
                    rows.set(i, new AgreementDocument(docKey, r.title(), r.content(), r.version(),
                            target, updatedBy, at, r.createdAt(), r.editRevision() + 1, r.directory()));
                    return 1;
                }
            }
            return 0;
        }

        @Override
        public int publishAndArchive(String docKey, AgreementDocument.Status expectedFrom,
                                     long expectedEditRevision, String updatedBy, Instant at) {
            return transitionStatus(docKey, expectedFrom, expectedEditRevision,
                    AgreementDocument.Status.PUBLISHED, updatedBy, at);
        }
    }
}
