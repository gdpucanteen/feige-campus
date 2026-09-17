package com.feige.web.controller;

import com.feige.common.result.CommonResult;
import com.feige.common.result.ErrorCode;
import com.feige.web.config.OssConfig;
import com.feige.web.security.RateLimit;
import com.feige.common.utils.IdUtils;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.time.Duration;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.Set;

/**
 * 文件上传控制器 — 迁移自原始 OssController
 * 支持图片/视频上传到阿里云OSS
 * 原始路径: /oss/uploadFileApi → 新路径: /v1/upload
 * 
 * 安全修复:
 * 1. 文件扩展名白名单校验
 * 2. Content-Type校验
 * 3. Magic Number(文件头)校验 — 防止伪造扩展名上传恶意文件
 * 4. 上传错误信息不泄露内部异常
 * P2修复: Magic Number校验只读8字节，避免大文件OOM
 */
@Slf4j
@RestController
@RequestMapping("/v1/upload")
@RequiredArgsConstructor
@Tag(name = "文件上传", description = "图片/视频上传到OSS")
public class OssController {

    private final OssConfig ossConfig;
    // D-4修复: 每用户日上传总量配额（Redis INCR）
    private final StringRedisTemplate redisTemplate;

    /** D-4修复: 单用户每日图片上传上限 */
    private static final int DAILY_IMAGE_QUOTA = 200;
    /** D-4修复: 单用户每日视频上传上限 */
    private static final int DAILY_VIDEO_QUOTA = 50;
    private static final String UPLOAD_QUOTA_KEY = "feige:upload:quota:";

    // 安全修复: 文件扩展名白名单，防止上传恶意文件
    private static final Set<String> ALLOWED_IMAGE_EXTENSIONS = Set.of(
            ".jpg", ".jpeg", ".png", ".gif", ".webp", ".bmp"
    );
    private static final Set<String> ALLOWED_VIDEO_EXTENSIONS = Set.of(
            ".mp4", ".avi", ".mov", ".wmv", ".flv", ".mkv"
    );

    // 安全修复: Magic Number(文件头)白名单 — 检测真实文件类型
    // 防止攻击者伪造Content-Type和扩展名上传恶意文件(如.php/.jsp伪装成.jpg)
    private static final byte[] JPG_MAGIC = {(byte) 0xFF, (byte) 0xD8, (byte) 0xFF};
    private static final byte[] PNG_MAGIC = {(byte) 0x89, 0x50, 0x4E, 0x47};
    private static final byte[] GIF_MAGIC_1 = {0x47, 0x49, 0x46, 0x38, 0x37, 0x61}; // GIF87a
    private static final byte[] GIF_MAGIC_2 = {0x47, 0x49, 0x46, 0x38, 0x39, 0x61}; // GIF89a
    private static final byte[] BMP_MAGIC = {0x42, 0x4D}; // BM
    private static final byte[] WEBP_MAGIC = {0x52, 0x49, 0x46, 0x46}; // RIFF (WebP容器)
    // D-1修复: WebP 需在 RIFF 之后 offset 8 处携带 "WEBP" — 与 AVI(共享 RIFF 头)区分，防"错位通过"
    private static final byte[] WEBP_SUB = {0x57, 0x45, 0x42, 0x50}; // "WEBP" (bytes 8-11)
    private static final byte[] MP4_MAGIC_1 = {0x00, 0x00, 0x00, 0x18, 0x66, 0x74, 0x79, 0x70}; // ftyp
    private static final byte[] MP4_MAGIC_2 = {0x00, 0x00, 0x00, 0x20, 0x66, 0x74, 0x79, 0x70}; // ftyp
    // BUG-P2-50修复: 补充视频格式 Magic Number 校验
    private static final byte[] AVI_MAGIC = {0x52, 0x49, 0x46, 0x46}; // RIFF
    // D-1修复: AVI 需在 RIFF 之后 offset 8 处携带 "AVI " — 与 WebP(共享 RIFF 头)区分
    private static final byte[] AVI_SUB = {0x41, 0x56, 0x49, 0x20}; // "AVI " (bytes 8-11)
    private static final byte[] FLV_MAGIC = {0x46, 0x4C, 0x56}; // FLV
    private static final byte[] MKV_MAGIC = {0x1A, 0x45, (byte)0xDF, (byte)0xA3}; // EBML
    private static final byte[] WMV_MAGIC = {0x30, 0x26, (byte)0xB2, 0x75}; // ASF GUID
    private static final byte[] MOV_FTYP = {0x66, 0x74, 0x79, 0x70}; // ftyp (bytes 4-7)

    /**
     * 安全修复: 通过Magic Number验证文件真实类型
     * 防止攻击者将恶意文件伪装成图片/视频上传
     * P2修复: 只读文件头8字节做校验，避免file.getBytes()将整个文件加载到JVM堆导致OOM
     */
    private boolean validateMagicNumber(byte[] fileHeader, String ext) {
        if (fileHeader == null || fileHeader.length < 8) return false;

        switch (ext) {
            case ".jpg":
            case ".jpeg":
                return startsWith(fileHeader, JPG_MAGIC);
            case ".png":
                return startsWith(fileHeader, PNG_MAGIC);
            case ".gif":
                return startsWith(fileHeader, GIF_MAGIC_1) || startsWith(fileHeader, GIF_MAGIC_2);
            case ".bmp":
                return startsWith(fileHeader, BMP_MAGIC);
            case ".webp":
                // D-1修复: RIFF + offset8 "WEBP" 双重校验，杜绝与 AVI 共享 RIFF 头的"错位通过"
                return startsWith(fileHeader, WEBP_MAGIC) && startsAt(fileHeader, WEBP_SUB, 8);
            case ".mp4":
                return startsWith(fileHeader, MP4_MAGIC_1) || startsWith(fileHeader, MP4_MAGIC_2);
            case ".avi":
                // D-1修复: RIFF + offset8 "AVI " 双重校验
                return startsWith(fileHeader, AVI_MAGIC) && startsAt(fileHeader, AVI_SUB, 8);
            case ".mov":
                // BUG-P2-50修复: MOV 文件以 ftyp 开头（偏移4处）
                return fileHeader.length >= 8 && startsAt(fileHeader, MOV_FTYP, 4);
            case ".wmv":
                // BUG-P2-50修复: WMV/ASF 文件以 ASF GUID 开头
                return startsWith(fileHeader, WMV_MAGIC);
            case ".flv":
                // BUG-P2-50修复: FLV 文件以 FLV 开头
                return startsWith(fileHeader, FLV_MAGIC);
            case ".mkv":
                // BUG-P2-50修复: MKV/WebM 文件以 EBML 开头
                return startsWith(fileHeader, MKV_MAGIC);
            default:
                // 未知格式拒绝上传
                return false;
        }
    }

    private boolean startsWith(byte[] data, byte[] magic) {
        if (data.length < magic.length) return false;
        for (int i = 0; i < magic.length; i++) {
            if (data[i] != magic[i]) return false;
        }
        return true;
    }

    /**
     * BUG-P2-50修复: 检查 data 在指定 offset 处是否以 magic 开头
     */
    private boolean startsAt(byte[] data, byte[] magic, int offset) {
        if (data.length < offset + magic.length) return false;
        for (int i = 0; i < magic.length; i++) {
            if (data[offset + i] != magic[i]) return false;
        }
        return true;
    }

    /**
     * D-1修复: 读文件头12字节做Magic Number校验（WebP/AVI 需 offset8 的子格式标识），
     * 只读头部不加载整个文件，避免大文件OOM
     */
    private byte[] readFileHeader(MultipartFile file) throws IOException {
        byte[] header = new byte[12];
        try (InputStream is = file.getInputStream()) {
            // InputStream.read(byte[]) may return fewer bytes than requested even when more data is available.
            // Accumulate partial reads so valid multipart streams are not rejected by a short first read.
            int total = 0;
            while (total < header.length) {
                int read = is.read(header, total, header.length - total);
                if (read <= 0) break;
                total += read;
            }
            return total == header.length ? header : java.util.Arrays.copyOf(header, total);
        }
    }

    /**
     * D-4修复: 每用户每日上传配额校验 — Redis INCR 原子计数，键按天滚动(TTL 25h)。
     * Redis 异常时放行（fail-open，限流注解仍兜底），配额超限返回 false。
     */
    private boolean withinDailyQuota(String kind, String userId, int limit) {
        if (userId == null || userId.isBlank()) {
            return true;
        }
        String day = LocalDate.now().format(DateTimeFormatter.ofPattern("yyyyMMdd"));
        String key = UPLOAD_QUOTA_KEY + kind + ":" + userId + ":" + day;
        try {
            Long count = redisTemplate.opsForValue().increment(key);
            if (count != null && count == 1) {
                redisTemplate.expire(key, Duration.ofHours(25));
            }
            return count == null || count <= limit;
        } catch (Exception e) {
            log.warn("上传配额检查Redis异常，放行: kind={}, userId={}, err={}", kind, userId, e.getMessage());
            return true;
        }
    }

    /**
     * D-2修复: 构造 OSS ObjectMetadata — 显式设置 Content-Type（按扩展名白名单映射，
     * 防存储桶将文件按 text/html 渲染）与 Content-Disposition（非图片类强制 attachment，
     * 即便 bucket 域与主站未隔离也阻断存储型 XSS 渲染面）。
     */
    private com.aliyun.oss.model.ObjectMetadata buildMetadata(String ext, boolean inline) {
        com.aliyun.oss.model.ObjectMetadata metadata = new com.aliyun.oss.model.ObjectMetadata();
        metadata.setContentType(resolveContentType(ext));
        metadata.setContentDisposition((inline ? "inline" : "attachment") + "; filename=\"file" + ext + "\"");
        metadata.setCacheControl("public, max-age=31536000");
        return metadata;
    }

    /** 扩展名 → MIME 映射（仅白名单内的扩展名会走到这里） */
    private String resolveContentType(String ext) {
        return switch (ext) {
            case ".jpg", ".jpeg" -> "image/jpeg";
            case ".png" -> "image/png";
            case ".gif" -> "image/gif";
            case ".bmp" -> "image/bmp";
            case ".webp" -> "image/webp";
            case ".mp4" -> "video/mp4";
            case ".mov" -> "video/quicktime";
            case ".avi" -> "video/x-msvideo";
            case ".wmv" -> "video/x-ms-wmv";
            case ".flv" -> "video/x-flv";
            case ".mkv" -> "video/x-matroska";
            default -> "application/octet-stream";
        };
    }

    @Operation(summary = "上传图片")
    @RateLimit(key = "user", limit = 10, window = 60, name = "upload-image")
    @PostMapping("/image")
    public CommonResult<String> uploadImage(@RequestParam("file") MultipartFile file,
                                             @RequestParam(required = false) String folder,
                                             HttpServletRequest request) {
        // 校验文件大小
        if (file.getSize() > ossConfig.getMaxImageSize() * 1024L * 1024L) {
            return CommonResult.fail(ErrorCode.FILE_TOO_LARGE, "图片大小不能超过" + ossConfig.getMaxImageSize() + "MB");
        }

        // 校验文件类型
        String contentType = file.getContentType();
        if (contentType == null || !contentType.startsWith("image/")) {
            return CommonResult.fail(ErrorCode.FILE_TYPE_NOT_ALLOWED, "只能上传图片文件");
        }

        // 安全修复: 校验文件扩展名（防止伪造Content-Type上传恶意文件）
        String originalName = file.getOriginalFilename();
        // B15修复: 校验文件名长度，防止超长文件名导致OS异常
        if (originalName != null && originalName.length() > 255) {
            return CommonResult.fail(ErrorCode.BAD_REQUEST, "文件名过长，请限制在255字符以内");
        }
        String ext = originalName != null && originalName.contains(".")
                ? originalName.substring(originalName.lastIndexOf(".")).toLowerCase()
                : ".jpg";
        if (!ALLOWED_IMAGE_EXTENSIONS.contains(ext)) {
            return CommonResult.fail(ErrorCode.FILE_TYPE_NOT_ALLOWED, "不支持的图片格式: " + ext);
        }

        // 安全修复: Magic Number校验 — 检测文件真实类型
        // P2修复: 只读8字节文件头，避免大文件file.getBytes()导致OOM
        try {
            byte[] fileHeader = readFileHeader(file);
            if (!validateMagicNumber(fileHeader, ext)) {
                log.warn("文件Magic Number校验失败，疑似伪造文件: ext={}, size={}", ext, file.getSize());
                return CommonResult.fail(ErrorCode.FILE_TYPE_NOT_ALLOWED, "文件内容与格式不匹配，请上传真实的图片文件");
            }
        } catch (IOException e) {
            return CommonResult.fail(ErrorCode.FILE_UPLOAD_FAILED, "文件读取失败");
        }

        // Bug#89修复: 对folder参数做路径遍历验证，防止 "../" 注入
        if (folder != null && (folder.contains("..") || folder.contains("/") || folder.contains("\\"))) {
            return CommonResult.fail(ErrorCode.BAD_REQUEST, "非法的文件夹路径");
        }

        // D-4修复: 每用户每日图片上传配额
        String userId = (String) request.getAttribute("userId");
        if (!withinDailyQuota("image", userId, DAILY_IMAGE_QUOTA)) {
            log.warn("图片上传超每日配额: userId={}", userId);
            return CommonResult.fail(ErrorCode.BAD_REQUEST, "今日上传次数已达上限，请明日再试");
        }

        // 生成OSS路径: {folder}/{date}/{uuid}.{ext}
        String datePath = LocalDate.now().format(DateTimeFormatter.ofPattern("yyyy/MM/dd"));
        String objectKey = (folder != null ? folder : "images") + "/" + datePath + "/"
                + IdUtils.generateOrderedId() + ext;

        try {
            // 上传到OSS — D-2修复: 携带显式 Content-Type/Content-Disposition 元数据
            ossConfig.getOssClient().putObject(ossConfig.getBucketName(), objectKey, file.getInputStream(),
                    buildMetadata(ext, true));
            String url = ossConfig.getPublicUrl(objectKey);
            log.info("图片上传成功: {}", url);
            return CommonResult.ok(url, "上传成功");
        } catch (Exception e) {
            // 安全修复: 不泄露内部异常信息
            // R16修复: 补充完整stacktrace用于排查
            log.error("图片上传失败", e);
            return CommonResult.fail(ErrorCode.FILE_UPLOAD_FAILED, "上传失败，请稍后重试");
        }
    }

    @Operation(summary = "上传视频")
    @RateLimit(key = "user", limit = 5, window = 60, name = "upload-video")
    @PostMapping("/video")
    public CommonResult<String> uploadVideo(@RequestParam("file") MultipartFile file,
                                             @RequestParam(required = false) String folder,
                                             HttpServletRequest request) {
        if (file.getSize() > ossConfig.getMaxVideoSize() * 1024L * 1024L) {
            return CommonResult.fail(ErrorCode.FILE_TOO_LARGE, "视频大小不能超过" + ossConfig.getMaxVideoSize() + "MB");
        }

        String contentType = file.getContentType();
        if (contentType == null || !contentType.startsWith("video/")) {
            return CommonResult.fail(ErrorCode.FILE_TYPE_NOT_ALLOWED, "只能上传视频文件");
        }

        // 安全修复: 校验文件扩展名
        String originalName = file.getOriginalFilename();
        // B15修复: 校验文件名长度，防止超长文件名导致OS异常（视频上传）
        if (originalName != null && originalName.length() > 255) {
            return CommonResult.fail(ErrorCode.BAD_REQUEST, "文件名过长，请限制在255字符以内");
        }
        String ext = originalName != null && originalName.contains(".")
                ? originalName.substring(originalName.lastIndexOf(".")).toLowerCase()
                : ".mp4";
        if (!ALLOWED_VIDEO_EXTENSIONS.contains(ext)) {
            return CommonResult.fail(ErrorCode.FILE_TYPE_NOT_ALLOWED, "不支持的视频格式: " + ext);
        }

        // Bug Fix: 视频上传也需要Magic Number校验，防止伪造文件类型
        // P2修复: 只读8字节文件头，避免大文件file.getBytes()导致OOM
        try {
            byte[] fileHeader = readFileHeader(file);
            if (!validateMagicNumber(fileHeader, ext)) {
                log.warn("视频Magic Number校验失败，疑似伪造文件: ext={}, size={}", ext, file.getSize());
                return CommonResult.fail(ErrorCode.FILE_TYPE_NOT_ALLOWED, "文件内容与格式不匹配，请上传真实的视频文件");
            }
        } catch (IOException e) {
            return CommonResult.fail(ErrorCode.FILE_UPLOAD_FAILED, "文件读取失败");
        }

        // Bug#89修复: 对folder参数做路径遍历验证，防止 "../" 注入(视频上传)
        if (folder != null && (folder.contains("..") || folder.contains("/") || folder.contains("\\"))) {
            return CommonResult.fail(ErrorCode.BAD_REQUEST, "非法的文件夹路径");
        }

        // D-4修复: 每用户每日视频上传配额
        String userId = (String) request.getAttribute("userId");
        if (!withinDailyQuota("video", userId, DAILY_VIDEO_QUOTA)) {
            log.warn("视频上传超每日配额: userId={}", userId);
            return CommonResult.fail(ErrorCode.BAD_REQUEST, "今日上传次数已达上限，请明日再试");
        }

        String datePath = LocalDate.now().format(DateTimeFormatter.ofPattern("yyyy/MM/dd"));
        String objectKey = (folder != null ? folder : "videos") + "/" + datePath + "/"
                + IdUtils.generateOrderedId() + ext;

        try {
            // D-2修复: 视频为非图片类 — Content-Disposition 强制 attachment
            ossConfig.getOssClient().putObject(ossConfig.getBucketName(), objectKey, file.getInputStream(),
                    buildMetadata(ext, false));
            String url = ossConfig.getPublicUrl(objectKey);
            log.info("视频上传成功: {}", url);
            return CommonResult.ok(url, "上传成功");
        } catch (Exception e) {
            // 安全修复: 不泄露内部异常信息
            // R16修复: 补充完整stacktrace用于排查
            log.error("视频上传失败", e);
            return CommonResult.fail(ErrorCode.FILE_UPLOAD_FAILED, "上传失败，请稍后重试");
        }
    }
}
