package com.feige.v2.infrastructure.cache;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.feige.v2.content.port.ContentCachePort.CachedProjection;
import com.feige.v2.kernel.id.PublicId;
import com.fasterxml.jackson.databind.ObjectMapper;

/**
 * 内容缓存适配器的值体语义（不起真 Redis 也要钉住的部分）。
 *
 * <p>挑这三件事测，是因为它们各自对应一种"缓存静默做错事"的方式：
 * 权限字段丢了就把放行投影喂给无权读者；TTL 不校验就会留下永久缓存的脱敏投影；
 * 坏值当命中就会在滚动发布期间按旧字段含义读新数据。
 */
@DisplayName("Redis 内容缓存适配器")
class RedisContentCacheAdapterTest {

    private static final PublicId CONTENT = PublicId.random();
    private static final PublicId AUTHOR = PublicId.random();
    private static final Instant T0 = Instant.parse("2026-03-01T00:00:00Z");

    private final FakeValues store = new FakeValues();
    private final RedisContentCacheAdapter adapter =
            new RedisContentCacheAdapter(store, new ObjectMapper());

    @Test
    @DisplayName("put/get 往返保住判定字段与 cachedAt；key 未写过即未命中")
    void roundTripsAuthorizationFacts() {
        CachedProjection value = allowed("正文摘要", AUTHOR, "小明");
        adapter.put("k1", value, Duration.ofMinutes(5));

        assertThat(adapter.get("k1")).get()
                .extracting(CachedProjection::contentId, CachedProjection::projectedText,
                        CachedProjection::exposedAuthorId, CachedProjection::authorHandle,
                        CachedProjection::authorVerification,
                        CachedProjection::allowed, CachedProjection::cachedAt)
                .containsExactly(CONTENT, "正文摘要", AUTHOR, "小明", "VERIFIED", true, T0);
        assertThat(adapter.get("missing")).isEmpty();
        assertThat(store.ttlOf("k1")).isEqualTo(Duration.ofMinutes(5));
    }

    @Test
    @DisplayName("非正 TTL 不写入：永久缓存一条脱敏投影等于策略降级后继续漏内容")
    void nonPositiveTtlIsNeverWritten() {
        adapter.put("k2", allowed("正文", AUTHOR, "小明"), Duration.ZERO);
        adapter.put("k3", allowed("正文", AUTHOR, "小明"), Duration.ofSeconds(-1));
        adapter.put("k4", allowed("正文", AUTHOR, "小明"), null);

        assertThat(store.writes).isEmpty();
        assertThat(adapter.get("k2")).isEmpty();
    }

    @Test
    @DisplayName("值体坏了按未命中处理并顺手删除，不把坏数据留在缓存里")
    void corruptValueIsTreatedAsMissAndDropped() {
        store.raw.put("k5", "{not json");
        assertThat(adapter.get("k5")).isEmpty();
        assertThat(store.raw).doesNotContainKey("k5");

        // 字段缺失（旧版本写的值体）同样不能"按默认值猜一个投影出来"。
        store.raw.put("k6", "{\"contentId\":\"" + CONTENT.value() + "\",\"allowed\":true}");
        assertThat(adapter.get("k6")).isEmpty();
        assertThat(store.raw).doesNotContainKey("k6");
    }

    @Test
    @DisplayName("被拒投影可以往返：allowed=false 且不带任何作者标识")
    void deniedProjectionRoundTrips() {
        CachedProjection denied = new CachedProjection(CONTENT, 7L, "UNVERIFIED", false, false,
                "内容不可见", null, null, null, T0);
        adapter.put("k7", denied, Duration.ofMinutes(1));

        assertThat(adapter.get("k7")).get()
                .extracting(CachedProjection::allowed, CachedProjection::exposedAuthorId,
                        CachedProjection::authorHandle)
                .containsExactly(false, null, null);
    }

    @Test
    @DisplayName("evict 批量删除且空集合不打 Redis")
    void evictRemovesOnlyWhatIsAsked() {
        adapter.put("a", allowed("A", AUTHOR, "小明"), Duration.ofMinutes(1));
        adapter.put("b", allowed("B", AUTHOR, "小明"), Duration.ofMinutes(1));

        adapter.evict(List.of("a", "gone"));
        adapter.evict(List.of());

        assertThat(adapter.get("a")).isEmpty();
        assertThat(adapter.get("b")).isPresent();
        assertThat(store.deleteCalls).isEqualTo(1);
    }

    private static CachedProjection allowed(String text, PublicId exposedAuthor, String handle) {
        return new CachedProjection(CONTENT, 3L, "VERIFIED_SAME_SCHOOL", true, false, text, exposedAuthor, handle,
                "VERIFIED", T0);
    }

    /** 内存假值：只记录写了什么、TTL 多少、删了哪些，够验证端口语义。 */
    private static final class FakeValues implements RedisContentCacheAdapter.Values {

        private final Map<String, String> raw = new HashMap<>();
        private final Map<String, Duration> ttls = new HashMap<>();
        private final List<List<String>> writes = new ArrayList<>();
        private int deleteCalls;

        @Override
        public String read(String key) {
            return raw.get(key);
        }

        @Override
        public void write(String key, String value, Duration ttl) {
            raw.put(key, value);
            ttls.put(key, ttl);
            writes.add(List.of(key));
        }

        @Override
        public void remove(Collection<String> keys) {
            deleteCalls++;
            keys.forEach(key -> {
                raw.remove(key);
                ttls.remove(key);
            });
        }

        Duration ttlOf(String key) {
            return ttls.get(key);
        }
    }
}
