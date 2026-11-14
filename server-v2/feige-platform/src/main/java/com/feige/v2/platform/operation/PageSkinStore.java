package com.feige.v2.platform.operation;

import java.time.Instant;
import java.util.Map;

/**
 * 原生页皮肤存储端口（V160，GLOBAL 单行 + CAS）。
 *
 * <p>与 {@link NavConfigStore} 同构：load 返回当前配置 + version + updatedAt；
 * casUpdate 在 version 谓词失败时回查区分"未初始化"与"并发冲突"。
 */
public interface PageSkinStore {

    record StoredSkins(Map<String, Map<String, String>> skins, long version, Instant updatedAt) {
        public StoredSkins {
            // 皮肤配置是"一版定稿"：外层与每张内层表都要自成快照，否则调用方改到内层 Map 就等于
            // 改到了"上一次读到的配置"（SpotBugs EI_EXPOSE_REP / EI_EXPOSE_REP2 的实害版本）。
            java.util.LinkedHashMap<String, Map<String, String>> frozen = new java.util.LinkedHashMap<>();
            if (skins != null) {
                skins.forEach((group, entries) -> frozen.put(group,
                        entries == null ? Map.of() : Map.copyOf(entries)));
            }
            skins = Map.copyOf(frozen);
        }
    }

    java.util.Optional<StoredSkins> load();

    long casUpdate(Map<String, Map<String, String>> skins, long expectedVersion, String reason,
                   String updatedBy, Instant at);
}
