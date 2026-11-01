package com.feige.v2.platform.operation;

import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.error.V2Exception;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * 平台客服联系方式用例（V137）：缺省回落、媒体 ID 校验、公告归一、CAS 冲突、
 * fail-closed、缓存命中。与 {@link NavConfigServiceTest} 同一测试范式（假仓储不进 Docker）。
 */
class PlatformContactConfigServiceTest {

    private static final Instant NOW = Instant.parse("2026-11-01T08:00:00Z");
    /** 合法 dashed UUIDv7（媒体对象 ID 形态）。 */
    private static final String MEDIA_ID = "019061d4-8a2f-7abc-9de0-112233445566";

    static final class FakeStore implements PlatformContactConfigStore {
        PlatformContactConfigService.ContactConfig row;
        long version = 0L;
        String updatedBy;
        int loadCalls = 0;

        FakeStore() {
        }

        FakeStore(PlatformContactConfigService.ContactConfig row, long version) {
            this.row = PlatformContactConfigService.ContactConfig.copyOf(row);
            this.version = version;
        }

        @Override
        public Optional<StoredConfig> load() {
            loadCalls++;
            if (row == null) {
                return Optional.empty();
            }
            return Optional.of(new StoredConfig(PlatformContactConfigService.ContactConfig.copyOf(row),
                    version, updatedBy, NOW));
        }

        @Override
        public long casUpdate(PlatformContactConfigService.ContactConfig config, long expectedVersion,
                              String by, Instant at) {
            if (row == null) {
                if (expectedVersion != 0L) {
                    throw ErrorCode.CONFLICT.of("尚未初始化");
                }
                row = PlatformContactConfigService.ContactConfig.copyOf(config);
                version = 1L;
                updatedBy = by;
                return 1L;
            }
            if (version != expectedVersion) {
                throw ErrorCode.CONFLICT.of("并发保存冲突");
            }
            row = PlatformContactConfigService.ContactConfig.copyOf(config);
            version = expectedVersion + 1;
            updatedBy = by;
            return version;
        }
    }

    private static PlatformContactConfigService service(PlatformContactConfigStore store) {
        return new PlatformContactConfigService(store, () -> NOW);
    }

    @Test
    @DisplayName("无行：回落空配置（两字段 null），version=0——端上据此隐藏客服入口")
    void defaultsWhenNoRow() {
        var resolved = service(new FakeStore()).current();
        assertThat(resolved.version()).isZero();
        assertThat(resolved.config().serviceQrMediaId()).isNull();
        assertThat(resolved.config().announcement()).isNull();
        assertThat(resolved.config().isEmpty()).isTrue();
        assertThat(resolved.updatedBy()).isNull();
    }

    @Test
    @DisplayName("serviceQrMediaId：非 UUID / UUIDv4 形态一律 400，合法 UUIDv7 通过")
    void mediaIdValidationRejects() {
        PlatformContactConfigService service = service(new FakeStore());
        // 非法字符串
        assertThatThrownBy(() -> service.update(
                new PlatformContactConfigService.ContactConfig("media:123", null), 0, "admin"))
                .isInstanceOf(V2Exception.class).hasMessageContaining("UUIDv7");
        // UUIDv4（非 v7）：PublicId 拒绝历史自增 ID 与随机 UUID 泄漏
        assertThatThrownBy(() -> service.update(
                new PlatformContactConfigService.ContactConfig(
                        "3f2504e0-4f89-41d3-9a0c-0305e82c3301", null), 0, "admin"))
                .isInstanceOf(V2Exception.class).hasMessageContaining("UUIDv7");
        // 合法 v7 通过且按归一化形态保存
        long version = service.update(
                new PlatformContactConfigService.ContactConfig(MEDIA_ID, null), 0, "admin");
        assertThat(version).isEqualTo(1);
        assertThat(service.current().config().serviceQrMediaId()).isEqualTo(MEDIA_ID);
    }

    @Test
    @DisplayName("announcement：null/纯空白归一为 null，首尾空白裁剪，超 500 字 400")
    void announcementNormalization() {
        PlatformContactConfigService service = service(new FakeStore());
        // 纯空白 → null
        service.update(new PlatformContactConfigService.ContactConfig(MEDIA_ID, "   "), 0, "admin");
        assertThat(service.current().config().announcement()).isNull();
        // 首尾空白裁剪
        service.update(new PlatformContactConfigService.ContactConfig(MEDIA_ID, "  服务时间 9:00-18:00  "), 1, "admin");
        assertThat(service.current().config().announcement()).isEqualTo("服务时间 9:00-18:00");
        // 超长 400
        assertThatThrownBy(() -> service.update(
                new PlatformContactConfigService.ContactConfig(MEDIA_ID, "长".repeat(501)), 2, "admin"))
                .isInstanceOf(V2Exception.class).hasMessageContaining("500");
    }

    @Test
    @DisplayName("全量替换：mediaId 传 null 即清空二维码（下线入口），公告可独立保留")
    void fullReplaceSemantics() {
        PlatformContactConfigService service = service(new FakeStore());
        service.update(new PlatformContactConfigService.ContactConfig(MEDIA_ID, "公告"), 0, "admin");
        service.update(new PlatformContactConfigService.ContactConfig(null, "公告"), 1, "admin");
        var current = service.current().config();
        assertThat(current.serviceQrMediaId()).isNull();
        assertThat(current.announcement()).isEqualTo("公告");
        // 再清公告 = 全空配置
        service.update(new PlatformContactConfigService.ContactConfig(null, null), 2, "admin");
        assertThat(service.current().config().isEmpty()).isTrue();
    }

    @Test
    @DisplayName("CAS 冲突透传：并发方先行保存时 409")
    void casConflictPropagates() {
        PlatformContactConfigService service = service(new FakeStore(
                new PlatformContactConfigService.ContactConfig(MEDIA_ID, null), 4));
        assertThatThrownBy(() -> service.update(
                new PlatformContactConfigService.ContactConfig(MEDIA_ID, "公告"), 2, "admin"))
                .isInstanceOf(V2Exception.class)
                .extracting(ex -> ((V2Exception) ex).errorCode())
                .isEqualTo(ErrorCode.CONFLICT);
    }

    @Test
    @DisplayName("首次保存必须 expectedVersion=0；操作者缺失 400")
    void firstSaveAndActorEnforced() {
        PlatformContactConfigService service = service(new FakeStore());
        assertThatThrownBy(() -> service.update(
                new PlatformContactConfigService.ContactConfig(MEDIA_ID, null), 3, "admin"))
                .isInstanceOf(V2Exception.class).extracting(ex -> ((V2Exception) ex).errorCode())
                .isEqualTo(ErrorCode.CONFLICT);
        assertThatThrownBy(() -> service.update(
                new PlatformContactConfigService.ContactConfig(MEDIA_ID, null), 0, "  "))
                .isInstanceOf(V2Exception.class).hasMessageContaining("操作者");
    }

    @Test
    @DisplayName("fail-closed：存储抛异常回落空配置，帮助页读路径不停摆")
    void storageFailureFallsBackToEmpty() {
        PlatformContactConfigStore broken = new PlatformContactConfigStore() {
            @Override
            public Optional<StoredConfig> load() {
                throw new IllegalStateException("db down");
            }

            @Override
            public long casUpdate(PlatformContactConfigService.ContactConfig config, long expectedVersion,
                                  String updatedBy, Instant at) {
                throw new IllegalStateException("db down");
            }
        };
        var resolved = service(broken).current();
        assertThat(resolved.config().isEmpty()).isTrue();
        assertThat(resolved.version()).isZero();
    }

    @Test
    @DisplayName("保存成功后本实例用新鲜缓存应答，不打库（60s TTL 命中）")
    void updateRefreshesCache() {
        FakeStore store = new FakeStore();
        PlatformContactConfigService service = service(store);
        service.update(new PlatformContactConfigService.ContactConfig(MEDIA_ID, "公告"), 0, "admin");
        assertThat(store.loadCalls).as("update 后 current() 直接命中缓存").isZero();
        assertThat(service.current().version()).isEqualTo(1);
        assertThat(service.current().updatedBy()).isEqualTo("admin");
    }
}
