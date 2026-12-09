package com.feige.v2.commerce.application;

import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;

import com.feige.v2.commerce.domain.support.Invariant;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;

public final class SecondhandCampusService {
    public static final int MAX_CAMPUSES = 32;
    public static final int MAX_NAME_LENGTH = 36;

    public record Campus(PublicId id, String name, boolean enabled) { }

    public record Directory(long version, List<Campus> campuses) {
        public Directory {
            campuses = List.copyOf(campuses);
        }
    }

    public interface Repository {
        Directory read(long tenantId, boolean enabledOnly);
        Optional<Campus> find(long tenantId, PublicId id, boolean forShare);
        boolean beginUpdate(long tenantId, long expectedVersion);
        void save(long tenantId, List<Campus> campuses);
    }

    private final Repository repository;

    public SecondhandCampusService(Repository repository) {
        this.repository = Objects.requireNonNull(repository);
    }

    public Directory directory(long tenantId, boolean enabledOnly) {
        return repository.read(tenantId, enabledOnly);
    }

    /** The directory update and its admin audit run inside the caller's transaction. */
    public Directory save(long tenantId, Directory previous, long expectedVersion, List<Campus> proposed) {
        Invariant.check(previous.version() == expectedVersion && repository.beginUpdate(tenantId, expectedVersion),
                ErrorCode.OPTIMISTIC_LOCK_CONFLICT, "校区目录已更新，请刷新后重试");
        Invariant.check(proposed.size() <= MAX_CAMPUSES, ErrorCode.VALIDATION_FAILED, "校区目录最多登记 32 项");
        Set<PublicId> existing = previous.campuses().stream().map(Campus::id).collect(Collectors.toSet());
        Set<PublicId> included = new HashSet<>();
        Set<String> names = new HashSet<>();
        List<Campus> campusRows = proposed.stream().map(campus -> {
            PublicId id = campus.id() == null ? PublicId.random() : campus.id();
            Invariant.check(campus.id() == null || existing.contains(id), ErrorCode.RESOURCE_NOT_FOUND,
                    "校区未在当前学校登记");
            String name = campus.name() == null ? "" : campus.name().strip();
            Invariant.check(!name.isBlank() && name.codePointCount(0, name.length()) <= MAX_NAME_LENGTH
                            && name.codePoints().noneMatch(Character::isISOControl),
                    ErrorCode.VALIDATION_FAILED, "校区名称需为 1 至 36 个字符");
            Invariant.check(included.add(id) && names.add(name.toLowerCase(Locale.ROOT)),
                    ErrorCode.VALIDATION_FAILED, "校区名称和编号不得重复");
            return new Campus(id, name, campus.enabled());
        }).toList();
        Invariant.check(included.containsAll(existing), ErrorCode.VALIDATION_FAILED, "已登记校区可停用，请保留记录");
        repository.save(tenantId, campusRows);
        return new Directory(expectedVersion + 1, campusRows);
    }

    public void requireKnown(long tenantId, PublicId campusId) {
        find(tenantId, campusId, false);
    }

    public boolean isEnabled(long tenantId, PublicId campusId, boolean forShare) {
        return repository.find(tenantId, campusId, forShare).map(Campus::enabled).orElse(false);
    }

    /** Acquire the shared campus row lock before assigning it to a listing in the same transaction. */
    public void requireEnabled(long tenantId, PublicId campusId) {
        Invariant.check(find(tenantId, campusId, true).enabled(), ErrorCode.CONFLICT, "校区已停用，请重新选择");
    }

    private Campus find(long tenantId, PublicId campusId, boolean forShare) {
        return repository.find(tenantId, campusId, forShare)
                .orElseThrow(() -> ErrorCode.RESOURCE_NOT_FOUND.of("校区未在当前学校登记"));
    }
}
