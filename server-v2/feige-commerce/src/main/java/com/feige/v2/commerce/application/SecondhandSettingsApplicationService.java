package com.feige.v2.commerce.application;

import java.time.Instant;
import java.util.Objects;
import java.util.Optional;

import com.feige.v2.commerce.domain.policy.SecondhandGlobalSettings;
import com.feige.v2.commerce.port.SecondhandGlobalSettingRepository;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;

/**
 * 二手闲置全局设置用例：管理端读写的唯一入口（web 层不得直依赖 *Repository，架构门禁口径）。
 *
 * <p>fail-closed：仓储读取抛错原样上抛——设置是权限/收费/删除口径的解释源，
 * 读不到就拒绝，不允许拿未知默认值继续。租户从未配置（无行）时返回 version=0 的文档默认口径，
 * PUT 以 expectedVersion=0 完成首次初始化。
 */
public class SecondhandSettingsApplicationService {

    private final SecondhandGlobalSettingRepository settingsStore;
    private final SecondhandCampusService campuses;

    public SecondhandSettingsApplicationService(SecondhandGlobalSettingRepository settingsStore,
                                                 SecondhandCampusService campuses) {
        this.settingsStore = Objects.requireNonNull(settingsStore, "settingsStore");
        this.campuses = Objects.requireNonNull(campuses, "campuses");
    }

    /** 当前设置行；无行 = 未配置（version=0）。 */
    public Optional<Saved> find(long tenantId) {
        return settingsStore.find(tenantId)
                .map(saved -> new Saved(saved.version(), saved.settings(), saved.updatedBy(), saved.updatedAt()));
    }

    /**
     * 保存设置（乐观锁）。expectedVersion 必须显式携带（0 = 首次初始化，仓储层转"仅当无行时插入"）；
     * 并发失败返回 false，由调用方转 409。
     */
    public Optional<Saved> save(long tenantId, SecondhandGlobalSettings settings, PublicId operator,
                                int expectedVersion, Instant at) {
        Objects.requireNonNull(settings, "settings");
        Objects.requireNonNull(operator, "operator");
        Objects.requireNonNull(at, "at");
        if (expectedVersion < 0) {
            throw ErrorCode.VALIDATION_FAILED.of("expectedVersion 不得为负: " + expectedVersion);
        }
        settings.campaignSchedule().campaigns().stream().map(row -> row.campusId())
                .filter(Objects::nonNull).distinct().forEach(id -> campuses.requireKnown(tenantId, id));
        // 仓储的 null 语义是"仅当无行时插入"——契约的 expectedVersion=0（首次初始化）映射到它；
        // 非 0 则原样下传做常规 CAS。行已存在时的 0 同样得到 409（重复初始化），不会静默覆盖。
        Integer repoExpected = expectedVersion == 0 ? null : Integer.valueOf(expectedVersion);
        return settingsStore.save(tenantId, settings, operator, repoExpected, at)
                .map(saved -> new Saved(saved.version(), saved.settings(), saved.updatedBy(), saved.updatedAt()));
    }

    /** 当前生效版本号（未配置为 0），并发冲突提示用。 */
    public long currentVersion(long tenantId) {
        return settingsStore.find(tenantId).map(SecondhandGlobalSettingRepository.Saved::version).orElse(0L);
    }

    /** 设置行视图（version/操作者/时间）。 */
    public record Saved(long version, SecondhandGlobalSettings settings, PublicId updatedBy, Instant updatedAt) {
    }
}
