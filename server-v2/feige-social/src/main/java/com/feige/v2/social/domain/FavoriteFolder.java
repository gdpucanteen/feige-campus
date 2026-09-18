package com.feige.v2.social.domain;

import java.time.Instant;
import java.util.Objects;

import com.feige.v2.contracts.tenant.ActiveTenant;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.error.V2Exception;
import com.feige.v2.kernel.id.PublicId;

/**
 * 收藏夹。
 *
 * <p>默认可见性 PRIVATE：收藏的内容可能本身就是受认证闸门保护的内容，
 * 一个 PUBLIC 收藏夹等于把这些内容的存在性对全校公开（清单即摘要）。
 * 改成 PUBLIC 必须由作者显式动作，并且读取时仍要对每条内容重新过策略。
 */
public final class FavoriteFolder {

    public enum Visibility {
        PRIVATE, PUBLIC
    }

    private final PublicId folderId;
    private final PublicId ownerId;
    private final long tenantId;
    private final Instant createdAt;

    private String name;
    private Visibility visibility;
    private int itemCount;
    private Instant updatedAt;
    private long lockVersion;

    private FavoriteFolder(PublicId folderId, PublicId ownerId, long tenantId, String name, Visibility visibility,
                           int itemCount, Instant createdAt, Instant updatedAt, long lockVersion) {
        this.folderId = Objects.requireNonNull(folderId, "folderId");
        this.ownerId = Objects.requireNonNull(ownerId, "ownerId");
        this.createdAt = Objects.requireNonNull(createdAt, "createdAt");
        this.name = requireName(name);
        this.visibility = Objects.requireNonNull(visibility, "visibility");
        this.itemCount = Math.max(0, itemCount);
        this.updatedAt = updatedAt == null ? createdAt : updatedAt;
        this.lockVersion = lockVersion;
        if (tenantId < 0) {
            throw ErrorCode.VALIDATION_FAILED.of("收藏夹租户非法");
        }
        this.tenantId = tenantId;
    }

    public static FavoriteFolder create(PublicId folderId, ActiveTenant tenant, PublicId owner, String name,
                                        Instant now) {
        return new FavoriteFolder(folderId, owner, tenant.tenantId(), name, Visibility.PRIVATE, 0, now, now, 1L);
    }

    public static FavoriteFolder restore(PublicId folderId, PublicId ownerId, long tenantId, String name,
                                         Visibility visibility, int itemCount, Instant createdAt, Instant updatedAt,
                                         long lockVersion) {
        return new FavoriteFolder(folderId, ownerId, tenantId, name, visibility, itemCount, createdAt, updatedAt,
                lockVersion);
    }

    public FavoriteFolder rename(String newName, PublicId actorId, Instant now) {
        requireOwner(actorId);
        this.name = requireName(newName);
        touch(now);
        return this;
    }

    /** 由 PRIVATE 改为 PUBLIC 会让条目对全校可枚举，因此必须显式声明并留下更新时间。 */
    public FavoriteFolder changeVisibility(Visibility target, PublicId actorId, Instant now) {
        requireOwner(actorId);
        this.visibility = Objects.requireNonNull(target, "target");
        touch(now);
        return this;
    }

    public FavoriteFolder addItem(Instant now) {
        this.itemCount++;
        touch(now);
        return this;
    }

    public FavoriteFolder removeItem(Instant now) {
        this.itemCount = Math.max(0, this.itemCount - 1);
        touch(now);
        return this;
    }

    public void requireOwner(PublicId actorId) {
        if (!ownerId.equals(actorId)) {
            throw new V2Exception(ErrorCode.ACCESS_DENIED, "只能操作自己的收藏夹");
        }
    }

    /** 非公开收藏夹只对所有者可读；管理员也不能"顺路"读别人的收藏。 */
    public boolean readableBy(PublicId actorId) {
        return visibility == Visibility.PUBLIC || ownerId.equals(actorId);
    }

    private static String requireName(String name) {
        if (name == null || name.isBlank()) {
            throw ErrorCode.VALIDATION_FAILED.of("收藏夹名称不能为空");
        }
        if (name.length() > 30) {
            throw ErrorCode.VALIDATION_FAILED.of("收藏夹名称不得超过 30 字");
        }
        return name.trim();
    }

    private void touch(Instant now) {
        this.updatedAt = now;
        this.lockVersion++;
    }

    public PublicId folderId() {
        return folderId;
    }

    public PublicId ownerId() {
        return ownerId;
    }

    public long tenantId() {
        return tenantId;
    }

    public String name() {
        return name;
    }

    public Visibility visibility() {
        return visibility;
    }

    public int itemCount() {
        return itemCount;
    }

    public Instant createdAt() {
        return createdAt;
    }

    public Instant updatedAt() {
        return updatedAt;
    }

    public long lockVersion() {
        return lockVersion;
    }
}
