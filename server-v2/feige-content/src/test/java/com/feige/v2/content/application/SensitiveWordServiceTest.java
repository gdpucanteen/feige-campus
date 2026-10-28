package com.feige.v2.content.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import com.feige.v2.content.port.SensitiveWordRepository;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.error.V2Exception;
import com.feige.v2.kernel.id.PublicId;
import org.junit.jupiter.api.Test;

/**
 * {@link SensitiveWordService} 本地词表管理用例单测：形状校验、批量幂等、租户隔离、启停 CAS。
 *
 * <p>用内存 fake 承载 {@link SensitiveWordRepository}，断言应用服务自己的分支与校验，
 * 不依赖真库。
 */
class SensitiveWordServiceTest {

    private static final long TENANT = 71L;
    private static final long OTHER_TENANT = 72L;

    private final FakeWords words = new FakeWords();
    private final SensitiveWordService service = new SensitiveWordService(words);

    @Test
    void list_clampsLimitAndFiltersByTenantAndEnabled() {
        words.seed(TENANT, new SensitiveWordRepository.WordRow(PublicId.random(), TENANT, "赌博", true, 1L,
                Instant.parse("2026-01-01T00:00:00Z"), Instant.parse("2026-01-01T00:00:00Z")));
        words.seed(TENANT, new SensitiveWordRepository.WordRow(PublicId.random(), TENANT, "诈骗", false, 1L,
                Instant.parse("2026-01-01T00:00:00Z"), Instant.parse("2026-01-01T00:00:00Z")));
        words.seed(OTHER_TENANT, new SensitiveWordRepository.WordRow(PublicId.random(), OTHER_TENANT, "跨校", true,
                1L, Instant.parse("2026-01-01T00:00:00Z"), Instant.parse("2026-01-01T00:00:00Z")));

        List<SensitiveWordService.WordView> all = service.list(TENANT, null, 500);
        assertThat(all).extracting(SensitiveWordService.WordView::word).containsExactlyInAnyOrder("赌博", "诈骗");
        assertThat(words.lastListLimit).isEqualTo(SensitiveWordService.LIST_MAX);

        List<SensitiveWordService.WordView> enabledOnly = service.list(TENANT, true, 50);
        assertThat(enabledOnly).extracting(SensitiveWordService.WordView::word).containsExactly("赌博");
        assertThat(words.lastListLimit).isEqualTo(50);
    }

    @Test
    void find_returnsEmptyForForeignTenant() {
        PublicId id = PublicId.random();
        words.seed(TENANT, new SensitiveWordRepository.WordRow(id, TENANT, "赌博", true, 1L,
                Instant.parse("2026-01-01T00:00:00Z"), Instant.parse("2026-01-01T00:00:00Z")));

        assertThat(service.find(OTHER_TENANT, id)).isEmpty();
        assertThat(service.find(TENANT, id)).isPresent();
    }

    @Test
    void addWords_rejectsEmptyBatch() {
        assertThatThrownBy(() -> service.addWords(TENANT, List.of()))
                .isInstanceOf(V2Exception.class);
        assertThatThrownBy(() -> service.addWords(TENANT, null))
                .isInstanceOf(V2Exception.class);
    }

    @Test
    void addWords_rejectsBatchOverLimit() {
        List<String> big = new ArrayList<>();
        for (int i = 0; i <= SensitiveWordService.BATCH_MAX; i++) {
            big.add("词" + i);
        }
        assertThatThrownBy(() -> service.addWords(TENANT, big))
                .isInstanceOf(V2Exception.class);
    }

    @Test
    void addWords_rejectsOutOfShapeWords() {
        assertThatThrownBy(() -> service.addWords(TENANT, List.of("a"))).isInstanceOf(V2Exception.class);
        String tooLong = "x".repeat(SensitiveWordService.WORD_MAX_LENGTH + 1);
        assertThatThrownBy(() -> service.addWords(TENANT, List.of(tooLong))).isInstanceOf(V2Exception.class);
        assertThatThrownBy(() -> service.addWords(TENANT, List.of("   "))).isInstanceOf(V2Exception.class);
    }

    @Test
    void addWords_dedupsWithinRequestAndAgainstStored() {
        words.stored.put(TENANT + ":赌博", new SensitiveWordRepository.WordRow(PublicId.random(), TENANT, "赌博",
                true, 1L, Instant.now(), Instant.now()));

        SensitiveWordService.AddResult result = service.addWords(TENANT,
                List.of("赌博", "诈骗", "诈骗", "  引流  "));

        assertThat(result.added()).extracting(SensitiveWordService.WordView::word)
                .containsExactlyInAnyOrder("诈骗", "引流");
        assertThat(result.duplicateWords()).containsExactly("赌博");
    }

    @Test
    void setEnabled_throwsNotFoundAndConflictAndReadsBack() {
        PublicId id = PublicId.random();
        words.seed(TENANT, new SensitiveWordRepository.WordRow(id, TENANT, "赌博", true, 3L,
                Instant.now(), Instant.now()));

        assertThatThrownBy(() -> service.setEnabled(OTHER_TENANT, id, false, 3L))
                .isInstanceOf(V2Exception.class);
        assertThatThrownBy(() -> service.setEnabled(TENANT, id, false, 999L))
                .isInstanceOf(V2Exception.class);

        SensitiveWordService.WordView view = service.setEnabled(TENANT, id, false, 3L);
        assertThat(view.enabled()).isFalse();
        assertThat(view.revision()).isEqualTo(4L);
    }

    @Test
    void remove_throwsNotFoundWhenMissing() {
        PublicId id = PublicId.random();
        assertThatThrownBy(() -> service.remove(TENANT, id)).isInstanceOf(V2Exception.class);

        words.seed(TENANT, new SensitiveWordRepository.WordRow(id, TENANT, "赌博", true, 1L,
                Instant.now(), Instant.now()));
        service.remove(TENANT, id);
        assertThat(words.stored).isEmpty();
    }

    /** 内存 fake：insert 按 (tenant,word) 去重，setEnabled 按 revision CAS。 */
    private static final class FakeWords implements SensitiveWordRepository {
        final Map<String, WordRow> stored = new LinkedHashMap<>();
        int lastListLimit = -1;

        void seed(long tenant, WordRow row) {
            stored.put(tenant + ":" + row.word(), row);
        }

        @Override
        public List<WordRow> list(long tenantId, Boolean enabled, int limit) {
            this.lastListLimit = limit;
            return stored.values().stream()
                    .filter(r -> r.tenantId() == tenantId)
                    .filter(r -> enabled == null || r.enabled() == enabled)
                    .limit(limit)
                    .toList();
        }

        @Override
        public Optional<WordRow> find(long tenantId, PublicId id) {
            return stored.values().stream()
                    .filter(r -> r.tenantId() == tenantId && r.id().equals(id))
                    .findFirst();
        }

        @Override
        public Optional<WordRow> insert(long tenantId, String word) {
            String key = tenantId + ":" + word;
            if (stored.containsKey(key)) {
                return Optional.empty();
            }
            WordRow row = new WordRow(PublicId.random(), tenantId, word, true, 1L, Instant.now(), Instant.now());
            stored.put(key, row);
            return Optional.of(row);
        }

        @Override
        public Optional<Long> setEnabled(long tenantId, PublicId id, boolean enabled, long expectedRevision) {
            WordRow row = find(tenantId, id).orElse(null);
            if (row == null || row.revision() != expectedRevision) {
                return Optional.empty();
            }
            WordRow updated = new WordRow(row.id(), tenantId, row.word(), enabled, row.revision() + 1L,
                    row.createdAt(), Instant.now());
            stored.put(tenantId + ":" + row.word(), updated);
            return Optional.of(updated.revision());
        }

        @Override
        public boolean delete(long tenantId, PublicId id) {
            WordRow row = find(tenantId, id).orElse(null);
            if (row == null) {
                return false;
            }
            stored.remove(tenantId + ":" + row.word());
            return true;
        }
    }
}
