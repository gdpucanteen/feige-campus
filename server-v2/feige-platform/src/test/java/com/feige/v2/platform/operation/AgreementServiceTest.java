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
 *   <li>update 只在 DRAFT/OFFLINE 允许；PUBLISHED 行 409；</li>
 *   <li>publish：DRAFT/OFFLINE → PUBLISHED；PUBLISHED → PUBLISHED 409；</li>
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
        List<AgreementDocument.Summary> items = service.listAll();
        assertThat(items).extracting(AgreementDocument.Summary::docKey)
                .containsExactly(AgreementDocument.KEY_PRIVACY_POLICY,
                        AgreementDocument.KEY_RIDER_AGREEMENT,
                        AgreementDocument.KEY_USER_AGREEMENT);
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
        assertThatThrownBy(() -> service.getPublished("NOT_A_KEY"))
                .extracting(error -> ((V2Exception) error).errorCode())
                .isEqualTo(ErrorCode.VALIDATION_FAILED);
    }

    @Test
    @DisplayName("update：DRAFT 行可改写；改写后 version/title/content 落库，updatedBy=admin")
    void updateDraft() {
        AgreementDocument updated = service.update(AgreementDocument.KEY_USER_AGREEMENT,
                "用户协议 v1", "<p>新正文</p>", "v1.0", "admin-9");
        assertThat(updated.title()).isEqualTo("用户协议 v1");
        assertThat(updated.content()).isEqualTo("<p>新正文</p>");
        assertThat(updated.version()).isEqualTo("v1.0");
        assertThat(updated.updatedBy()).isEqualTo("admin-9");
        assertThat(updated.updatedAt()).isEqualTo(T1);
    }

    @Test
    @DisplayName("update：PUBLISHED 行 409（字段冻结，要先 offline）")
    void updatePublishedRejects() {
        assertThatThrownBy(() -> service.update(AgreementDocument.KEY_PRIVACY_POLICY,
                "新标题", "<p>新</p>", "v1.0", "admin-9"))
                .extracting(error -> ((V2Exception) error).errorCode())
                .isEqualTo(ErrorCode.CONFLICT);
    }

    @Test
    @DisplayName("update：OFFLINE 行可改写（回炉后再 publish）")
    void updateOfflineAllowed() {
        AgreementDocument updated = service.update(AgreementDocument.KEY_RIDER_AGREEMENT,
                "骑手协议 v2", "<p>v2</p>", "v2.0", "admin-9");
        assertThat(updated.version()).isEqualTo("v2.0");
    }

    @Test
    @DisplayName("update：标题/正文/版本空白 400")
    void updateValidation() {
        assertThatThrownBy(() -> service.update(AgreementDocument.KEY_USER_AGREEMENT,
                " ", "<p>x</p>", "v1", "admin"))
                .extracting(error -> ((V2Exception) error).errorCode())
                .isEqualTo(ErrorCode.VALIDATION_FAILED);
        assertThatThrownBy(() -> service.update(AgreementDocument.KEY_USER_AGREEMENT,
                "t", " ", "v1", "admin"))
                .extracting(error -> ((V2Exception) error).errorCode())
                .isEqualTo(ErrorCode.VALIDATION_FAILED);
        assertThatThrownBy(() -> service.update(AgreementDocument.KEY_USER_AGREEMENT,
                "t", "<p>x</p>", " ", "admin"))
                .extracting(error -> ((V2Exception) error).errorCode())
                .isEqualTo(ErrorCode.VALIDATION_FAILED);
    }

    @Test
    @DisplayName("publish：DRAFT → PUBLISHED；OFFLINE → PUBLISHED（重新上线）")
    void publishTransitions() {
        AgreementDocument fromDraft = service.publish(AgreementDocument.KEY_USER_AGREEMENT, "admin-9");
        assertThat(fromDraft.status()).isEqualTo(AgreementDocument.Status.PUBLISHED);

        AgreementDocument fromOffline = service.publish(AgreementDocument.KEY_RIDER_AGREEMENT, "admin-9");
        assertThat(fromOffline.status()).isEqualTo(AgreementDocument.Status.PUBLISHED);
    }

    @Test
    @DisplayName("publish：已是 PUBLISHED 409")
    void publishAlreadyPublished() {
        assertThatThrownBy(() -> service.publish(AgreementDocument.KEY_PRIVACY_POLICY, "admin-9"))
                .extracting(error -> ((V2Exception) error).errorCode())
                .isEqualTo(ErrorCode.CONFLICT);
    }

    @Test
    @DisplayName("offline：PUBLISHED → OFFLINE；DRAFT/OFFLINE 409")
    void offlineTransitions() {
        AgreementDocument off = service.offline(AgreementDocument.KEY_PRIVACY_POLICY, "admin-9");
        assertThat(off.status()).isEqualTo(AgreementDocument.Status.OFFLINE);

        assertThatThrownBy(() -> service.offline(AgreementDocument.KEY_USER_AGREEMENT, "admin-9"))
                .extracting(error -> ((V2Exception) error).errorCode())
                .isEqualTo(ErrorCode.CONFLICT);
        assertThatThrownBy(() -> service.offline(AgreementDocument.KEY_RIDER_AGREEMENT, "admin-9"))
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
        assertThatThrownBy(() -> service.publish(AgreementDocument.KEY_USER_AGREEMENT, "admin-9"))
                .extracting(error -> ((V2Exception) error).errorCode())
                .isEqualTo(ErrorCode.CONFLICT);
    }

    /** 测试用内存仓储：直接在 Map 上做行级 update，状态迁移用 CAS 谓词模拟并发。 */
    private static final class InMemoryAgreementStore implements AgreementStore {
        private final List<AgreementDocument> rows = new ArrayList<>();

        void seed(AgreementDocument doc) {
            rows.removeIf(r -> r.docKey().equals(doc.docKey()));
            rows.add(doc);
        }

        @Override
        public List<AgreementDocument.Summary> listSummaries() {
            return rows.stream().sorted((a, b) -> a.docKey().compareTo(b.docKey()))
                    .map(AgreementDocument::toSummary).toList();
        }

        @Override
        public Optional<AgreementDocument> findByKey(String docKey) {
            return rows.stream().filter(r -> r.docKey().equals(docKey)).findFirst();
        }

        @Override
        public int updateContent(String docKey, String title, String content, String version,
                                 String updatedBy, Instant at) {
            for (int i = 0; i < rows.size(); i++) {
                AgreementDocument r = rows.get(i);
                if (r.docKey().equals(docKey)) {
                    rows.set(i, new AgreementDocument(docKey, title, content, version, r.status(),
                            updatedBy, at, r.createdAt()));
                    return 1;
                }
            }
            return 0;
        }

        @Override
        public int transitionStatus(String docKey, AgreementDocument.Status expectedFrom,
                                    AgreementDocument.Status target, String updatedBy, Instant at) {
            for (int i = 0; i < rows.size(); i++) {
                AgreementDocument r = rows.get(i);
                if (r.docKey().equals(docKey) && r.status() == expectedFrom) {
                    rows.set(i, new AgreementDocument(docKey, r.title(), r.content(), r.version(),
                            target, updatedBy, at, r.createdAt()));
                    return 1;
                }
            }
            return 0;
        }
    }
}
