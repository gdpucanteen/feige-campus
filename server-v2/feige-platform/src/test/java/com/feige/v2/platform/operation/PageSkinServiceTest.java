package com.feige.v2.platform.operation;

import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.error.V2Exception;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * 原生页皮肤（V159）用例：空目录回落、逐 token 校验、空值撤销、CAS 冲突、60s 缓存与
 * 保存后即时失效、存储读失败回落缺省。假仓储不进 Docker。
 */
class PageSkinServiceTest {

    private static final Instant NOW = Instant.parse("2026-11-09T00:00:00Z");

    static final class FakeStore implements PageSkinStore {
        Map<String, Map<String, String>> row;
        long version = 0L;
        int loadCalls = 0;
        RuntimeException loadFailure;

        FakeStore() {
        }

        FakeStore(Map<String, Map<String, String>> row, long version) {
            this.row = row;
            this.version = version;
        }

        @Override
        public Optional<StoredSkins> load() {
            loadCalls++;
            if (loadFailure != null) {
                throw loadFailure;
            }
            if (row == null) {
                return Optional.empty();
            }
            return Optional.of(new StoredSkins(row, version, NOW));
        }

        @Override
        public long casUpdate(Map<String, Map<String, String>> skins, long expectedVersion,
                              String reason, String updatedBy, Instant at) {
            if (row == null) {
                if (expectedVersion != 0L) {
                    throw ErrorCode.CONFLICT.of("尚未初始化");
                }
                row = skins;
                version = 1L;
                return 1L;
            }
            if (version != expectedVersion) {
                throw ErrorCode.CONFLICT.of("并发保存冲突");
            }
            row = skins;
            version = expectedVersion + 1;
            return version;
        }
    }

    private static PageSkinService service(PageSkinStore store) {
        return new PageSkinService(store, () -> NOW);
    }

    private static Map<String, Map<String, String>> skins(String page, String... kv) {
        Map<String, String> tokens = new LinkedHashMap<>();
        for (int i = 0; i + 1 < kv.length; i += 2) {
            tokens.put(kv[i], kv[i + 1]);
        }
        return Map.of(page, tokens);
    }

    @Test
    @DisplayName("无行：空目录 + version=0（页面继续走 design-tokens 缺省）")
    void defaultsWhenNoRow() {
        var resolved = service(new FakeStore()).current();
        assertThat(resolved.skins()).isEmpty();
        assertThat(resolved.version()).isZero();
        assertThat(resolved.updatedAt()).isEqualTo(NOW);
    }

    @Test
    @DisplayName("合法颜色/长度：归一保留；空串 token 视为撤销")
    void normalizesValidTokens() {
        var normalized = PageSkinService.validateAndNormalize(skins(
                "feed", "bg", "#101010", "text", "#FFFFFF", "radiusMd", "20", "cardBorderWidth", "0",
                "btnDangerBg", "#2A1A1C", "btnGhostBorderWidth", "3",
                "dividerWidth", "", "unknownButBlank", ""));
        assertThat(normalized.get("feed"))
                .containsEntry("bg", "#101010")
                .containsEntry("text", "#FFFFFF")
                .containsEntry("radiusMd", "20")
                .containsEntry("cardBorderWidth", "0")
                .containsEntry("btnDangerBg", "#2A1A1C")
                .containsEntry("btnGhostBorderWidth", "3")
                .doesNotContainKey("dividerWidth")
                .doesNotContainKey("unknownButBlank");
    }

    @Test
    @DisplayName("空目录合法（允许一次性清空全部页面皮肤）")
    void emptyCatalogAllowed() {
        assertThat(PageSkinService.validateAndNormalize(Map.of())).isEmpty();
    }

    @Test
    @DisplayName("非法颜色 / 未登记 token / 越界长度 / 非法 pageKey 一律 400")
    void rejectsInvalidTokens() {
        assertThatThrownBy(() -> PageSkinService.validateAndNormalize(skins("feed", "bg", "red")))
                .isInstanceOf(V2Exception.class).hasMessageContaining("#RRGGBB");
        assertThatThrownBy(() -> PageSkinService.validateAndNormalize(skins("feed", "shadow", "#000000")))
                .isInstanceOf(V2Exception.class).hasMessageContaining("未登记令牌");
        assertThatThrownBy(() -> PageSkinService.validateAndNormalize(skins("feed", "radiusMd", "201")))
                .isInstanceOf(V2Exception.class).hasMessageContaining("0~200");
        assertThatThrownBy(() -> PageSkinService.validateAndNormalize(skins("feed", "btnBorderWidth", "21")))
                .isInstanceOf(V2Exception.class).hasMessageContaining("0~20");
        assertThatThrownBy(() -> PageSkinService.validateAndNormalize(skins("feed", "radiusMd", "1.5")))
                .isInstanceOf(V2Exception.class).hasMessageContaining("整数");
        assertThatThrownBy(() -> PageSkinService.validateAndNormalize(skins("Feed", "bg", "#000000")))
                .isInstanceOf(V2Exception.class).hasMessageContaining("pageKey 非法");
    }

    @Test
    @DisplayName("变更理由必填 2~200 字")
    void reasonRequired() {
        PageSkinService service = service(new FakeStore());
        assertThatThrownBy(() -> service.update(skins("feed", "bg", "#101010"), 0, " ", "admin"))
                .isInstanceOf(V2Exception.class).hasMessageContaining("理由");
        assertThatThrownBy(() -> service.update(skins("feed", "bg", "#101010"), 0, "x", "admin"))
                .isInstanceOf(V2Exception.class).hasMessageContaining("理由");
    }

    @Test
    @DisplayName("保存成功：版本 +1，缓存即时刷新，不再回源")
    void updateInvalidatesCache() {
        FakeStore store = new FakeStore();
        PageSkinService service = service(store);
        assertThat(service.current().version()).isZero();
        assertThat(store.loadCalls).isEqualTo(1);

        long version = service.update(skins("feed", "bg", "#101010"), 0, "首版深色皮肤", "admin");
        assertThat(version).isEqualTo(1L);
        assertThat(service.current().skins().get("feed")).containsEntry("bg", "#101010");
        assertThat(service.current().version()).isEqualTo(1L);
        assertThat(store.loadCalls).isEqualTo(1); // 保存后本实例缓存已写入，无需回源
    }

    @Test
    @DisplayName("版本不匹配：CONFLICT")
    void casConflict() {
        FakeStore store = new FakeStore(skins("feed", "bg", "#101010"), 2L);
        PageSkinService service = service(store);
        assertThatThrownBy(() -> service.update(skins("feed", "bg", "#202020"), 1, "并发改动", "admin"))
                .isInstanceOf(V2Exception.class).hasMessageContaining("并发保存冲突");
    }

    @Test
    @DisplayName("存储读失败：回落空目录，不拖垮页面")
    void loadFailureFallsBackToDefaults() {
        FakeStore store = new FakeStore();
        store.loadFailure = new IllegalStateException("db down");
        var resolved = service(store).current();
        assertThat(resolved.skins()).isEmpty();
        assertThat(resolved.version()).isZero();
    }
}
