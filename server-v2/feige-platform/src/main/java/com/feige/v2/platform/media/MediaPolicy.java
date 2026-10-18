package com.feige.v2.platform.media;

import java.time.Duration;
import java.util.Objects;
import java.util.Set;

/**
 * 媒体受理策略：类型白名单、体积上限、配额、签名 URL 有效期、回收期。
 *
 * <p>由配置注入（构造器参数），不是外部系统，所以不需要端口；
 * 但它决定所有受理判定，任何一项都必须可单独收紧。
 *
 * @param allowedTypes        白名单类型集合（超出即 {@code MEDIA_REJECTED}）
 * @param maxObjectBytes      单对象硬上限，先于类型上限判定，避免把超大文件读进扫描器
 * @param tenantQuotaBytes    租户（学校）总配额
 * @param ownerQuotaBytes     单用户在租户内的配额
 * @param signedUrlTtl        签名 URL 有效期
 * @param retentionPeriod     回收期：逻辑删除后 bytes 仍保留的时长，期内不得物理删除也不得复用同 key
 * @param requireScanClean    是否要求病毒扫描给出 CLEAN 才解除隔离
 * @param moderationTargetTypes 需要送审的媒体类型
 * @param maxImagePixels      图片总像素上限（宽 × 高）：体积上限管不住像素炸弹
 *                           （一张声明 65535×65535 的 PNG 只有几十字节），按一流对象存储网关
 *                           惯例在受理时解析头部宽高拦截
 * @param maxImageDimension   图片单边像素上限：防 1×N 这种绕开总像素上限的极端形状
 */
public record MediaPolicy(
        Set<MediaType> allowedTypes,
        long maxObjectBytes,
        long tenantQuotaBytes,
        long ownerQuotaBytes,
        Duration signedUrlTtl,
        Duration retentionPeriod,
        boolean requireScanClean,
        Set<MediaType> moderationTargetTypes,
        long maxImagePixels,
        int maxImageDimension) {

    public MediaPolicy {
        allowedTypes = Set.copyOf(Objects.requireNonNull(allowedTypes, "allowedTypes"));
        moderationTargetTypes = Set.copyOf(Objects.requireNonNull(moderationTargetTypes, "moderationTargetTypes"));
        if (maxObjectBytes <= 0 || tenantQuotaBytes <= 0 || ownerQuotaBytes <= 0) {
            throw new IllegalArgumentException("媒体上限与配额必须为正数");
        }
        if (maxImagePixels <= 0 || maxImageDimension <= 0) {
            throw new IllegalArgumentException("图片像素上限必须为正数");
        }
        Objects.requireNonNull(signedUrlTtl, "signedUrlTtl");
        Objects.requireNonNull(retentionPeriod, "retentionPeriod");
        if (signedUrlTtl.isZero() || signedUrlTtl.isNegative() || retentionPeriod.isNegative()) {
            throw new IllegalArgumentException("签名有效期必须为正、回收期不得为负");
        }
        if (allowedTypes.isEmpty()) {
            throw new IllegalArgumentException("媒体类型白名单不得为空");
        }
        if (!allowedTypes.containsAll(moderationTargetTypes)) {
            throw new IllegalArgumentException("送审类型必须是白名单子集");
        }
    }

    public boolean typeAllowed(MediaType type) {
        return type != null && allowedTypes.contains(type);
    }

    /** 类型自身上限与全局上限取小，二者任一超限都拒绝。 */
    public long effectiveLimitFor(MediaType type) {
        return Math.min(maxObjectBytes, type.maxBytes());
    }

    public boolean needsModeration(MediaType type) {
        return moderationTargetTypes.contains(type);
    }

    public static MediaPolicy defaults() {
        return new MediaPolicy(
                Set.of(MediaType.values()),
                200L * 1024 * 1024,
                50L * 1024 * 1024 * 1024,
                2L * 1024 * 1024 * 1024,
                Duration.ofMinutes(10),
                Duration.ofDays(7),
                true,
                Set.of(MediaType.IMAGE_JPEG, MediaType.IMAGE_PNG, MediaType.IMAGE_GIF,
                        MediaType.IMAGE_WEBP, MediaType.IMAGE_BMP, MediaType.VIDEO_MP4, MediaType.DOCUMENT_PDF),
                // 1 亿像素（≈10000×10000）：手机照片上限约 1 亿内，帖子图/封面图远低于此；
                // 单边 20000：挡住 1×4 亿这类绕开总像素上限的极端形状。
                100_000_000L,
                20_000);
    }
}
