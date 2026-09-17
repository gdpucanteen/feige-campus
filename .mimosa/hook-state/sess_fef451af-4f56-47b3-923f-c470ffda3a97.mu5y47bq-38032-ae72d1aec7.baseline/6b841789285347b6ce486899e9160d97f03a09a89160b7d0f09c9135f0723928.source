package com.feige.web.controller;

import com.feige.common.result.CommonResult;
import com.feige.web.config.OssConfig;
import com.aliyun.oss.OSS;
import jakarta.servlet.http.HttpServletRequest;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.*;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.mock.web.MockMultipartFile;

import java.io.*;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
@DisplayName("文件上传控制器测试")
class OssControllerTest {

    @InjectMocks
    private OssController ossController;

    @Mock
    private OssConfig ossConfig;

    @Mock
    private HttpServletRequest request;

    @Mock
    private OSS ossClient;

    // D-4修复: 每日配额依赖
    @Mock
    private org.springframework.data.redis.core.StringRedisTemplate redisTemplate;
    @Mock
    private org.springframework.data.redis.core.ValueOperations<String, String> valueOps;

    @BeforeEach
    void setUpQuotaDefaults() {
        // 默认放行（未超配额）
        lenient().when(redisTemplate.opsForValue()).thenReturn(valueOps);
        lenient().when(valueOps.increment(anyString())).thenReturn(1L);
    }

    @Test
    @DisplayName("正常场景 - 上传图片成功(JPG)")
    void testUploadImage_jpg_success() throws IOException {
        when(ossConfig.getMaxImageSize()).thenReturn(5);
        byte[] jpgBytes = new byte[]{(byte) 0xFF, (byte) 0xD8, (byte) 0xFF, 0x00, 0x00, 0x00, 0x00, 0x00};
        MockMultipartFile file = new MockMultipartFile("file", "test.jpg", "image/jpeg", jpgBytes);
        when(ossConfig.getOssClient()).thenReturn(ossClient);
        when(ossConfig.getBucketName()).thenReturn("test-bucket");
        when(ossConfig.getPublicUrl(any())).thenReturn("http://cdn.test.com/image.jpg");
        doReturn(null).when(ossClient).putObject(any(), any(), any(InputStream.class), any(com.aliyun.oss.model.ObjectMetadata.class));

        CommonResult<String> result = ossController.uploadImage(file, null, request);

        assertEquals(200, result.getCode());
        assertNotNull(result.getData());
    }

    @Test
    @DisplayName("参数校验 - 图片文件过大")
    void testUploadImage_fileTooLarge() {
        when(ossConfig.getMaxImageSize()).thenReturn(1);
        byte[] largeBytes = new byte[2 * 1024 * 1024]; // 2MB
        MockMultipartFile file = new MockMultipartFile("file", "test.jpg", "image/jpeg", largeBytes);

        CommonResult<String> result = ossController.uploadImage(file, null, request);

        assertEquals(60001, result.getCode());
    }

    @Test
    @DisplayName("参数校验 - 非图片Content-Type")
    void testUploadImage_wrongContentType() {
        when(ossConfig.getMaxImageSize()).thenReturn(5);
        MockMultipartFile file = new MockMultipartFile("file", "test.txt", "text/plain", "data".getBytes());

        CommonResult<String> result = ossController.uploadImage(file, null, request);

        assertEquals(60002, result.getCode());
    }

    @Test
    @DisplayName("安全校验 - 不支持的图片格式")
    void testUploadImage_unsupportedFormat() {
        when(ossConfig.getMaxImageSize()).thenReturn(5);
        MockMultipartFile file = new MockMultipartFile("file", "test.exe", "image/jpeg", "data".getBytes());

        CommonResult<String> result = ossController.uploadImage(file, null, request);

        assertEquals(60002, result.getCode());
    }

    @Test
    @DisplayName("安全校验 - Magic Number不匹配(伪造文件)")
    void testUploadImage_fakeFile() {
        when(ossConfig.getMaxImageSize()).thenReturn(5);
        byte[] fakeBytes = new byte[]{0x00, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00};
        MockMultipartFile file = new MockMultipartFile("file", "test.jpg", "image/jpeg", fakeBytes);

        CommonResult<String> result = ossController.uploadImage(file, null, request);

        assertEquals(60002, result.getCode());
    }

    @Test
    @DisplayName("安全校验 - folder路径遍历防护")
    void testUploadImage_pathTraversal() {
        when(ossConfig.getMaxImageSize()).thenReturn(5);
        byte[] jpgBytes = new byte[]{(byte) 0xFF, (byte) 0xD8, (byte) 0xFF, 0x00, 0x00, 0x00, 0x00, 0x00};
        MockMultipartFile file = new MockMultipartFile("file", "test.jpg", "image/jpeg", jpgBytes);

        CommonResult<String> result = ossController.uploadImage(file, "../etc", request);

        assertEquals(400, result.getCode());
    }

    @Test
    @DisplayName("安全校验 - 文件名过长")
    void testUploadImage_fileNameTooLong() {
        when(ossConfig.getMaxImageSize()).thenReturn(5);
        String longName = "a".repeat(256) + ".jpg";
        MockMultipartFile file = new MockMultipartFile("file", longName, "image/jpeg", new byte[]{0x00, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00});

        CommonResult<String> result = ossController.uploadImage(file, null, request);

        assertEquals(400, result.getCode());
    }

    @Test
    @DisplayName("正常场景 - 上传视频成功(MP4)")
    void testUploadVideo_mp4_success() throws IOException {
        when(ossConfig.getMaxVideoSize()).thenReturn(100);
        byte[] mp4Bytes = new byte[]{0x00, 0x00, 0x00, 0x18, 0x66, 0x74, 0x79, 0x70};
        MockMultipartFile file = new MockMultipartFile("file", "test.mp4", "video/mp4", mp4Bytes);
        when(ossConfig.getOssClient()).thenReturn(ossClient);
        when(ossConfig.getBucketName()).thenReturn("test-bucket");
        when(ossConfig.getPublicUrl(any())).thenReturn("http://cdn.test.com/video.mp4");
        doReturn(null).when(ossClient).putObject(any(), any(), any(InputStream.class), any(com.aliyun.oss.model.ObjectMetadata.class));

        CommonResult<String> result = ossController.uploadVideo(file, null, request);

        assertEquals(200, result.getCode());
    }

    @Test
    @DisplayName("参数校验 - 视频文件过大")
    void testUploadVideo_fileTooLarge() {
        when(ossConfig.getMaxVideoSize()).thenReturn(1);
        byte[] largeBytes = new byte[2 * 1024 * 1024];
        MockMultipartFile file = new MockMultipartFile("file", "test.mp4", "video/mp4", largeBytes);

        CommonResult<String> result = ossController.uploadVideo(file, null, request);

        assertEquals(60001, result.getCode());
    }

    @Test
    @DisplayName("参数校验 - 非视频Content-Type")
    void testUploadVideo_wrongContentType() {
        when(ossConfig.getMaxVideoSize()).thenReturn(100);
        MockMultipartFile file = new MockMultipartFile("file", "test.txt", "text/plain", "data".getBytes());

        CommonResult<String> result = ossController.uploadVideo(file, null, request);

        assertEquals(60002, result.getCode());
    }

    @Test
    @DisplayName("安全校验 - 视频不支持的格式")
    void testUploadVideo_unsupportedFormat() {
        when(ossConfig.getMaxVideoSize()).thenReturn(100);
        MockMultipartFile file = new MockMultipartFile("file", "test.exe", "video/mp4", "data".getBytes());

        CommonResult<String> result = ossController.uploadVideo(file, null, request);

        assertEquals(60002, result.getCode());
    }

    @Test
    @DisplayName("安全校验 - 视频Magic Number不匹配")
    void testUploadVideo_fakeFile() {
        when(ossConfig.getMaxVideoSize()).thenReturn(100);
        byte[] fakeBytes = new byte[]{0x00, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00};
        MockMultipartFile file = new MockMultipartFile("file", "test.mp4", "video/mp4", fakeBytes);

        CommonResult<String> result = ossController.uploadVideo(file, null, request);

        assertEquals(60002, result.getCode());
    }

    @Test
    @DisplayName("安全校验 - 视频路径遍历防护")
    void testUploadVideo_pathTraversal() {
        when(ossConfig.getMaxVideoSize()).thenReturn(100);
        byte[] mp4Bytes = new byte[]{0x00, 0x00, 0x00, 0x18, 0x66, 0x74, 0x79, 0x70};
        MockMultipartFile file = new MockMultipartFile("file", "test.mp4", "video/mp4", mp4Bytes);

        CommonResult<String> result = ossController.uploadVideo(file, "../etc", request);

        assertEquals(400, result.getCode());
    }

    @Test
    @DisplayName("安全校验 - 视频文件名过长")
    void testUploadVideo_fileNameTooLong() {
        when(ossConfig.getMaxVideoSize()).thenReturn(100);
        String longName = "a".repeat(256) + ".mp4";
        MockMultipartFile file = new MockMultipartFile("file", longName, "video/mp4", new byte[]{0x00, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00});

        CommonResult<String> result = ossController.uploadVideo(file, null, request);

        assertEquals(400, result.getCode());
    }

    @Test
    @DisplayName("正常场景 - 上传PNG图片成功")
    void testUploadImage_png_success() throws IOException {
        when(ossConfig.getMaxImageSize()).thenReturn(5);
        byte[] pngBytes = new byte[]{(byte) 0x89, 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A};
        MockMultipartFile file = new MockMultipartFile("file", "test.png", "image/png", pngBytes);
        when(ossConfig.getOssClient()).thenReturn(ossClient);
        when(ossConfig.getBucketName()).thenReturn("test-bucket");
        when(ossConfig.getPublicUrl(any())).thenReturn("http://cdn.test.com/image.png");
        doReturn(null).when(ossClient).putObject(any(), any(), any(InputStream.class), any(com.aliyun.oss.model.ObjectMetadata.class));

        CommonResult<String> result = ossController.uploadImage(file, null, request);

        assertEquals(200, result.getCode());
    }

    @Test
    @DisplayName("正常场景 - 上传GIF图片成功")
    void testUploadImage_gif_success() throws IOException {
        when(ossConfig.getMaxImageSize()).thenReturn(5);
        byte[] gifBytes = new byte[]{0x47, 0x49, 0x46, 0x38, 0x37, 0x61, 0x00, 0x00};
        MockMultipartFile file = new MockMultipartFile("file", "test.gif", "image/gif", gifBytes);
        when(ossConfig.getOssClient()).thenReturn(ossClient);
        when(ossConfig.getBucketName()).thenReturn("test-bucket");
        when(ossConfig.getPublicUrl(any())).thenReturn("http://cdn.test.com/image.gif");
        doReturn(null).when(ossClient).putObject(any(), any(), any(InputStream.class), any(com.aliyun.oss.model.ObjectMetadata.class));

        CommonResult<String> result = ossController.uploadImage(file, null, request);

        assertEquals(200, result.getCode());
    }

    @Test
    @DisplayName("正常场景 - 上传GIF89a图片成功")
    void testUploadImage_gif89a_success() throws IOException {
        when(ossConfig.getMaxImageSize()).thenReturn(5);
        byte[] gifBytes = new byte[]{0x47, 0x49, 0x46, 0x38, 0x39, 0x61, 0x00, 0x00};
        MockMultipartFile file = new MockMultipartFile("file", "test.gif", "image/gif", gifBytes);
        when(ossConfig.getOssClient()).thenReturn(ossClient);
        when(ossConfig.getBucketName()).thenReturn("test-bucket");
        when(ossConfig.getPublicUrl(any())).thenReturn("http://cdn.test.com/image.gif");
        doReturn(null).when(ossClient).putObject(any(), any(), any(InputStream.class), any(com.aliyun.oss.model.ObjectMetadata.class));

        CommonResult<String> result = ossController.uploadImage(file, null, request);

        assertEquals(200, result.getCode());
    }

    @Test
    @DisplayName("正常场景 - 上传BMP图片成功")
    void testUploadImage_bmp_success() throws IOException {
        when(ossConfig.getMaxImageSize()).thenReturn(5);
        byte[] bmpBytes = new byte[]{0x42, 0x4D, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00};
        MockMultipartFile file = new MockMultipartFile("file", "test.bmp", "image/bmp", bmpBytes);
        when(ossConfig.getOssClient()).thenReturn(ossClient);
        when(ossConfig.getBucketName()).thenReturn("test-bucket");
        when(ossConfig.getPublicUrl(any())).thenReturn("http://cdn.test.com/image.bmp");
        doReturn(null).when(ossClient).putObject(any(), any(), any(InputStream.class), any(com.aliyun.oss.model.ObjectMetadata.class));

        CommonResult<String> result = ossController.uploadImage(file, null, request);

        assertEquals(200, result.getCode());
    }

    @Test
    @DisplayName("正常场景 - 上传WebP图片成功(RIFF+WEBP子标识)")
    void testUploadImage_webp_success() throws IOException {
        when(ossConfig.getMaxImageSize()).thenReturn(5);
        // D-1修复: WebP 需要 RIFF + offset8 "WEBP" 完整12字节头
        byte[] webpBytes = new byte[]{0x52, 0x49, 0x46, 0x46, 0x00, 0x00, 0x00, 0x00, 0x57, 0x45, 0x42, 0x50};
        MockMultipartFile file = new MockMultipartFile("file", "test.webp", "image/webp", webpBytes);
        when(ossConfig.getOssClient()).thenReturn(ossClient);
        when(ossConfig.getBucketName()).thenReturn("test-bucket");
        when(ossConfig.getPublicUrl(any())).thenReturn("http://cdn.test.com/image.webp");
        doReturn(null).when(ossClient).putObject(any(), any(), any(InputStream.class), any(com.aliyun.oss.model.ObjectMetadata.class));

        CommonResult<String> result = ossController.uploadImage(file, null, request);

        assertEquals(200, result.getCode());
    }

    @Test
    @DisplayName("D-1修复 - 仅RIFF头无WEBP子标识的伪WebP被拒绝")
    void testUploadImage_fakeWebp_rejected() {
        when(ossConfig.getMaxImageSize()).thenReturn(5);
        // 伪造: 仅 RIFF 头，offset8 缺 "WEBP"（旧校验会放行的"错位通过"样本）
        byte[] fakeWebp = new byte[]{0x52, 0x49, 0x46, 0x46, 0x00, 0x00, 0x00, 0x00, 0x41, 0x56, 0x49, 0x20};
        MockMultipartFile file = new MockMultipartFile("file", "test.webp", "image/webp", fakeWebp);

        CommonResult<String> result = ossController.uploadImage(file, null, request);

        assertEquals(60002, result.getCode());
    }

    @Test
    @DisplayName("正常场景 - 上传图片带folder")
    void testUploadImage_withFolder_success() throws IOException {
        when(ossConfig.getMaxImageSize()).thenReturn(5);
        byte[] jpgBytes = new byte[]{(byte) 0xFF, (byte) 0xD8, (byte) 0xFF, 0x00, 0x00, 0x00, 0x00, 0x00};
        MockMultipartFile file = new MockMultipartFile("file", "test.jpg", "image/jpeg", jpgBytes);
        when(ossConfig.getOssClient()).thenReturn(ossClient);
        when(ossConfig.getBucketName()).thenReturn("test-bucket");
        when(ossConfig.getPublicUrl(any())).thenReturn("http://cdn.test.com/image.jpg");
        doReturn(null).when(ossClient).putObject(any(), any(), any(InputStream.class), any(com.aliyun.oss.model.ObjectMetadata.class));

        CommonResult<String> result = ossController.uploadImage(file, "avatar", request);

        assertEquals(200, result.getCode());
    }

    @Test
    @DisplayName("异常场景 - 图片上传OSS失败")
    void testUploadImage_ossFailure() throws IOException {
        when(ossConfig.getMaxImageSize()).thenReturn(5);
        byte[] jpgBytes = new byte[]{(byte) 0xFF, (byte) 0xD8, (byte) 0xFF, 0x00, 0x00, 0x00, 0x00, 0x00};
        MockMultipartFile file = new MockMultipartFile("file", "test.jpg", "image/jpeg", jpgBytes);
        when(ossConfig.getOssClient()).thenReturn(ossClient);
        when(ossConfig.getBucketName()).thenReturn("test-bucket");
        when(ossConfig.getPublicUrl(any())).thenReturn("http://cdn.test.com/image.jpg");
        doThrow(new RuntimeException("OSS不可用")).when(ossClient).putObject(any(), any(), any(InputStream.class), any(com.aliyun.oss.model.ObjectMetadata.class));

        CommonResult<String> result = ossController.uploadImage(file, null, request);

        assertEquals(60003, result.getCode());
    }

    @Test
    @DisplayName("异常场景 - 图片读取失败")
    void testUploadImage_readFailure() {
        when(ossConfig.getMaxImageSize()).thenReturn(5);
        MockMultipartFile file = mock(MockMultipartFile.class);
        when(file.getSize()).thenReturn(100L);
        when(file.getContentType()).thenReturn("image/jpeg");
        when(file.getOriginalFilename()).thenReturn("test.jpg");
        try {
            when(file.getInputStream()).thenThrow(new IOException("读取失败"));
        } catch (IOException e) {
            fail(e);
        }

        CommonResult<String> result = ossController.uploadImage(file, null, request);

        assertEquals(60003, result.getCode());
    }

    @Test
    @DisplayName("异常场景 - 视频上传OSS失败")
    void testUploadVideo_ossFailure() throws IOException {
        when(ossConfig.getMaxVideoSize()).thenReturn(100);
        byte[] mp4Bytes = new byte[]{0x00, 0x00, 0x00, 0x18, 0x66, 0x74, 0x79, 0x70};
        MockMultipartFile file = new MockMultipartFile("file", "test.mp4", "video/mp4", mp4Bytes);
        when(ossConfig.getOssClient()).thenReturn(ossClient);
        when(ossConfig.getBucketName()).thenReturn("test-bucket");
        when(ossConfig.getPublicUrl(any())).thenReturn("http://cdn.test.com/video.mp4");
        doThrow(new RuntimeException("OSS不可用")).when(ossClient).putObject(any(), any(), any(InputStream.class), any(com.aliyun.oss.model.ObjectMetadata.class));

        CommonResult<String> result = ossController.uploadVideo(file, null, request);

        assertEquals(60003, result.getCode());
    }

    @Test
    @DisplayName("安全校验 - 无扩展名文件默认jpg")
    void testUploadImage_noExtension_defaultsJpg() throws IOException {
        when(ossConfig.getMaxImageSize()).thenReturn(5);
        byte[] jpgBytes = new byte[]{(byte) 0xFF, (byte) 0xD8, (byte) 0xFF, 0x00, 0x00, 0x00, 0x00, 0x00};
        MockMultipartFile file = new MockMultipartFile("file", "noext", "image/jpeg", jpgBytes);
        when(ossConfig.getOssClient()).thenReturn(ossClient);
        when(ossConfig.getBucketName()).thenReturn("test-bucket");
        when(ossConfig.getPublicUrl(any())).thenReturn("http://cdn.test.com/image.jpg");
        doReturn(null).when(ossClient).putObject(any(), any(), any(InputStream.class), any(com.aliyun.oss.model.ObjectMetadata.class));

        CommonResult<String> result = ossController.uploadImage(file, null, request);

        assertEquals(200, result.getCode());
    }

    @Test
    @DisplayName("安全校验 - 视频无扩展名文件默认mp4")
    void testUploadVideo_noExtension_defaultsMp4() throws IOException {
        when(ossConfig.getMaxVideoSize()).thenReturn(100);
        byte[] mp4Bytes = new byte[]{0x00, 0x00, 0x00, 0x18, 0x66, 0x74, 0x79, 0x70};
        MockMultipartFile file = new MockMultipartFile("file", "noext", "video/mp4", mp4Bytes);
        when(ossConfig.getOssClient()).thenReturn(ossClient);
        when(ossConfig.getBucketName()).thenReturn("test-bucket");
        when(ossConfig.getPublicUrl(any())).thenReturn("http://cdn.test.com/video.mp4");
        doReturn(null).when(ossClient).putObject(any(), any(), any(InputStream.class), any(com.aliyun.oss.model.ObjectMetadata.class));

        CommonResult<String> result = ossController.uploadVideo(file, null, request);

        assertEquals(200, result.getCode());
    }

    @Test
    @DisplayName("安全校验 - folder包含斜杠被拒绝")
    void testUploadImage_folderWithSlash() {
        when(ossConfig.getMaxImageSize()).thenReturn(5);
        byte[] jpgBytes = new byte[]{(byte) 0xFF, (byte) 0xD8, (byte) 0xFF, 0x00, 0x00, 0x00, 0x00, 0x00};
        MockMultipartFile file = new MockMultipartFile("file", "test.jpg", "image/jpeg", jpgBytes);

        CommonResult<String> result = ossController.uploadImage(file, "a/b", request);

        assertEquals(400, result.getCode());
    }

    @Test
    @DisplayName("安全校验 - folder包含反斜杠被拒绝")
    void testUploadImage_folderWithBackSlash() {
        when(ossConfig.getMaxImageSize()).thenReturn(5);
        byte[] jpgBytes = new byte[]{(byte) 0xFF, (byte) 0xD8, (byte) 0xFF, 0x00, 0x00, 0x00, 0x00, 0x00};
        MockMultipartFile file = new MockMultipartFile("file", "test.jpg", "image/jpeg", jpgBytes);

        CommonResult<String> result = ossController.uploadImage(file, "a\\b", request);

        assertEquals(400, result.getCode());
    }

    @Test
    @DisplayName("正常场景 - 上传AVI视频成功(RIFF+AVI子标识)")
    void testUploadVideo_avi_success() throws IOException {
        when(ossConfig.getMaxVideoSize()).thenReturn(100);
        // D-1修复: AVI 需要 RIFF + offset8 "AVI " 完整12字节头
        byte[] aviBytes = new byte[]{0x52, 0x49, 0x46, 0x46, 0x00, 0x00, 0x00, 0x00, 0x41, 0x56, 0x49, 0x20};
        MockMultipartFile file = new MockMultipartFile("file", "test.avi", "video/x-msvideo", aviBytes);
        when(ossConfig.getOssClient()).thenReturn(ossClient);
        when(ossConfig.getBucketName()).thenReturn("test-bucket");
        when(ossConfig.getPublicUrl(any())).thenReturn("http://cdn.test.com/video.avi");
        doReturn(null).when(ossClient).putObject(any(), any(), any(InputStream.class), any(com.aliyun.oss.model.ObjectMetadata.class));

        CommonResult<String> result = ossController.uploadVideo(file, null, request);

        assertEquals(200, result.getCode());
    }

    @Test
    @DisplayName("正常场景 - 上传FLV视频成功")
    void testUploadVideo_flv_success() throws IOException {
        when(ossConfig.getMaxVideoSize()).thenReturn(100);
        byte[] flvBytes = new byte[]{0x46, 0x4C, 0x56, 0x00, 0x00, 0x00, 0x00, 0x00};
        MockMultipartFile file = new MockMultipartFile("file", "test.flv", "video/x-flv", flvBytes);
        when(ossConfig.getOssClient()).thenReturn(ossClient);
        when(ossConfig.getBucketName()).thenReturn("test-bucket");
        when(ossConfig.getPublicUrl(any())).thenReturn("http://cdn.test.com/video.flv");
        doReturn(null).when(ossClient).putObject(any(), any(), any(InputStream.class), any(com.aliyun.oss.model.ObjectMetadata.class));

        CommonResult<String> result = ossController.uploadVideo(file, null, request);

        assertEquals(200, result.getCode());
    }

    @Test
    @DisplayName("正常场景 - 上传MKV视频成功")
    void testUploadVideo_mkv_success() throws IOException {
        when(ossConfig.getMaxVideoSize()).thenReturn(100);
        byte[] mkvBytes = new byte[]{(byte) 0x1A, 0x45, (byte) 0xDF, (byte) 0xA3, 0x00, 0x00, 0x00, 0x00};
        MockMultipartFile file = new MockMultipartFile("file", "test.mkv", "video/x-matroska", mkvBytes);
        when(ossConfig.getOssClient()).thenReturn(ossClient);
        when(ossConfig.getBucketName()).thenReturn("test-bucket");
        when(ossConfig.getPublicUrl(any())).thenReturn("http://cdn.test.com/video.mkv");
        doReturn(null).when(ossClient).putObject(any(), any(), any(InputStream.class), any(com.aliyun.oss.model.ObjectMetadata.class));

        CommonResult<String> result = ossController.uploadVideo(file, null, request);

        assertEquals(200, result.getCode());
    }

    @Test
    @DisplayName("正常场景 - 上传WMV视频成功")
    void testUploadVideo_wmv_success() throws IOException {
        when(ossConfig.getMaxVideoSize()).thenReturn(100);
        byte[] wmvBytes = new byte[]{0x30, 0x26, (byte) 0xB2, 0x75, 0x00, 0x00, 0x00, 0x00};
        MockMultipartFile file = new MockMultipartFile("file", "test.wmv", "video/x-ms-wmv", wmvBytes);
        when(ossConfig.getOssClient()).thenReturn(ossClient);
        when(ossConfig.getBucketName()).thenReturn("test-bucket");
        when(ossConfig.getPublicUrl(any())).thenReturn("http://cdn.test.com/video.wmv");
        doReturn(null).when(ossClient).putObject(any(), any(), any(InputStream.class), any(com.aliyun.oss.model.ObjectMetadata.class));

        CommonResult<String> result = ossController.uploadVideo(file, null, request);

        assertEquals(200, result.getCode());
    }

    @Test
    @DisplayName("正常场景 - 上传MOV视频成功")
    void testUploadVideo_mov_success() throws IOException {
        when(ossConfig.getMaxVideoSize()).thenReturn(100);
        byte[] movBytes = new byte[]{0x00, 0x00, 0x00, 0x18, 0x66, 0x74, 0x79, 0x70};
        MockMultipartFile file = new MockMultipartFile("file", "test.mov", "video/quicktime", movBytes);
        when(ossConfig.getOssClient()).thenReturn(ossClient);
        when(ossConfig.getBucketName()).thenReturn("test-bucket");
        when(ossConfig.getPublicUrl(any())).thenReturn("http://cdn.test.com/video.mov");
        doReturn(null).when(ossClient).putObject(any(), any(), any(InputStream.class), any(com.aliyun.oss.model.ObjectMetadata.class));

        CommonResult<String> result = ossController.uploadVideo(file, null, request);

        assertEquals(200, result.getCode());
    }

    // ==================== 补充边界覆盖 ====================

    @Test
    @DisplayName("边界条件 - 图片Content-Type为null")
    void testUploadImage_nullContentType() {
        when(ossConfig.getMaxImageSize()).thenReturn(5);
        MockMultipartFile file = mock(MockMultipartFile.class);
        when(file.getSize()).thenReturn(100L);
        when(file.getContentType()).thenReturn(null);
        when(file.getOriginalFilename()).thenReturn("test.jpg");

        CommonResult<String> result = ossController.uploadImage(file, null, request);

        assertEquals(60002, result.getCode());
    }

    @Test
    @DisplayName("边界条件 - 图片originalFilename为null")
    void testUploadImage_nullFilename() throws IOException {
        when(ossConfig.getMaxImageSize()).thenReturn(5);
        byte[] jpgBytes = new byte[]{(byte) 0xFF, (byte) 0xD8, (byte) 0xFF, 0x00, 0x00, 0x00, 0x00, 0x00};
        MockMultipartFile file = new MockMultipartFile("file", null, "image/jpeg", jpgBytes);
        when(ossConfig.getOssClient()).thenReturn(ossClient);
        when(ossConfig.getBucketName()).thenReturn("test-bucket");
        when(ossConfig.getPublicUrl(any())).thenReturn("http://cdn.test.com/image.jpg");
        doReturn(null).when(ossClient).putObject(any(), any(), any(InputStream.class), any(com.aliyun.oss.model.ObjectMetadata.class));

        CommonResult<String> result = ossController.uploadImage(file, null, request);

        assertEquals(200, result.getCode());
    }

    @Test
    @DisplayName("边界条件 - 视频Content-Type为null")
    void testUploadVideo_nullContentType() {
        when(ossConfig.getMaxVideoSize()).thenReturn(100);
        MockMultipartFile file = mock(MockMultipartFile.class);
        when(file.getSize()).thenReturn(100L);
        when(file.getContentType()).thenReturn(null);
        when(file.getOriginalFilename()).thenReturn("test.mp4");

        CommonResult<String> result = ossController.uploadVideo(file, null, request);

        assertEquals(60002, result.getCode());
    }

    @Test
    @DisplayName("边界条件 - 视频originalFilename为null")
    void testUploadVideo_nullFilename() throws IOException {
        when(ossConfig.getMaxVideoSize()).thenReturn(100);
        byte[] mp4Bytes = new byte[]{0x00, 0x00, 0x00, 0x18, 0x66, 0x74, 0x79, 0x70};
        MockMultipartFile file = new MockMultipartFile("file", null, "video/mp4", mp4Bytes);
        when(ossConfig.getOssClient()).thenReturn(ossClient);
        when(ossConfig.getBucketName()).thenReturn("test-bucket");
        when(ossConfig.getPublicUrl(any())).thenReturn("http://cdn.test.com/video.mp4");
        doReturn(null).when(ossClient).putObject(any(), any(), any(InputStream.class), any(com.aliyun.oss.model.ObjectMetadata.class));

        CommonResult<String> result = ossController.uploadVideo(file, null, request);

        assertEquals(200, result.getCode());
    }

    @Test
    @DisplayName("边界条件 - 图片文件头不足8字节(read < 8)")
    void testUploadImage_shortHeader() throws IOException {
        when(ossConfig.getMaxImageSize()).thenReturn(5);
        byte[] shortBytes = new byte[]{(byte) 0xFF, (byte) 0xD8, (byte) 0xFF};
        MockMultipartFile file = new MockMultipartFile("file", "test.jpg", "image/jpeg", shortBytes);

        CommonResult<String> result = ossController.uploadImage(file, null, request);

        assertEquals(60002, result.getCode());
    }

    @Test
    @DisplayName("边界条件 - 视频文件头不足8字节(read < 8)")
    void testUploadVideo_shortHeader() {
        when(ossConfig.getMaxVideoSize()).thenReturn(100);
        byte[] shortBytes = new byte[]{0x00, 0x00, 0x00};
        MockMultipartFile file = new MockMultipartFile("file", "test.mp4", "video/mp4", shortBytes);

        CommonResult<String> result = ossController.uploadVideo(file, null, request);

        assertEquals(60002, result.getCode());
    }

    @Test
    @DisplayName("异常场景 - 视频文件读取失败(IOException)")
    void testUploadVideo_readFailure() {
        when(ossConfig.getMaxVideoSize()).thenReturn(100);
        MockMultipartFile file = mock(MockMultipartFile.class);
        when(file.getSize()).thenReturn(100L);
        when(file.getContentType()).thenReturn("video/mp4");
        when(file.getOriginalFilename()).thenReturn("test.mp4");
        try {
            when(file.getInputStream()).thenThrow(new IOException("读取失败"));
        } catch (IOException e) {
            fail(e);
        }

        CommonResult<String> result = ossController.uploadVideo(file, null, request);

        assertEquals(60003, result.getCode());
    }

    @Test
    @DisplayName("安全校验 - 视频folder包含斜杠被拒绝")
    void testUploadVideo_folderWithSlash() {
        when(ossConfig.getMaxVideoSize()).thenReturn(100);
        byte[] mp4Bytes = new byte[]{0x00, 0x00, 0x00, 0x18, 0x66, 0x74, 0x79, 0x70};
        MockMultipartFile file = new MockMultipartFile("file", "test.mp4", "video/mp4", mp4Bytes);

        CommonResult<String> result = ossController.uploadVideo(file, "a/b", request);

        assertEquals(400, result.getCode());
    }

    @Test
    @DisplayName("安全校验 - 视频folder包含反斜杠被拒绝")
    void testUploadVideo_folderWithBackSlash() {
        when(ossConfig.getMaxVideoSize()).thenReturn(100);
        byte[] mp4Bytes = new byte[]{0x00, 0x00, 0x00, 0x18, 0x66, 0x74, 0x79, 0x70};
        MockMultipartFile file = new MockMultipartFile("file", "test.mp4", "video/mp4", mp4Bytes);

        CommonResult<String> result = ossController.uploadVideo(file, "a\\b", request);

        assertEquals(400, result.getCode());
    }

    @Test
    @DisplayName("正常场景 - 视频上传带folder成功")
    void testUploadVideo_withFolder_success() throws IOException {
        when(ossConfig.getMaxVideoSize()).thenReturn(100);
        byte[] mp4Bytes = new byte[]{0x00, 0x00, 0x00, 0x18, 0x66, 0x74, 0x79, 0x70};
        MockMultipartFile file = new MockMultipartFile("file", "test.mp4", "video/mp4", mp4Bytes);
        when(ossConfig.getOssClient()).thenReturn(ossClient);
        when(ossConfig.getBucketName()).thenReturn("test-bucket");
        when(ossConfig.getPublicUrl(any())).thenReturn("http://cdn.test.com/video.mp4");
        doReturn(null).when(ossClient).putObject(any(), any(), any(InputStream.class), any(com.aliyun.oss.model.ObjectMetadata.class));

        CommonResult<String> result = ossController.uploadVideo(file, "videos", request);

        assertEquals(200, result.getCode());
    }

    @Test
    @DisplayName("边界条件 - JPEG扩展名(.jpeg)上传成功")
    void testUploadImage_jpegExtension_success() throws IOException {
        when(ossConfig.getMaxImageSize()).thenReturn(5);
        byte[] jpgBytes = new byte[]{(byte) 0xFF, (byte) 0xD8, (byte) 0xFF, 0x00, 0x00, 0x00, 0x00, 0x00};
        MockMultipartFile file = new MockMultipartFile("file", "test.jpeg", "image/jpeg", jpgBytes);
        when(ossConfig.getOssClient()).thenReturn(ossClient);
        when(ossConfig.getBucketName()).thenReturn("test-bucket");
        when(ossConfig.getPublicUrl(any())).thenReturn("http://cdn.test.com/image.jpeg");
        doReturn(null).when(ossClient).putObject(any(), any(), any(InputStream.class), any(com.aliyun.oss.model.ObjectMetadata.class));

        CommonResult<String> result = ossController.uploadImage(file, null, request);

        assertEquals(200, result.getCode());
    }

    @Test
    @DisplayName("边界条件 - MP4第二种Magic Number(0x20)上传成功")
    void testUploadVideo_mp4_magic2_success() throws IOException {
        when(ossConfig.getMaxVideoSize()).thenReturn(100);
        byte[] mp4Bytes = new byte[]{0x00, 0x00, 0x00, 0x20, 0x66, 0x74, 0x79, 0x70};
        MockMultipartFile file = new MockMultipartFile("file", "test.mp4", "video/mp4", mp4Bytes);
        when(ossConfig.getOssClient()).thenReturn(ossClient);
        when(ossConfig.getBucketName()).thenReturn("test-bucket");
        when(ossConfig.getPublicUrl(any())).thenReturn("http://cdn.test.com/video.mp4");
        doReturn(null).when(ossClient).putObject(any(), any(), any(InputStream.class), any(com.aliyun.oss.model.ObjectMetadata.class));

        CommonResult<String> result = ossController.uploadVideo(file, null, request);

        assertEquals(200, result.getCode());
    }

    @Test
    @DisplayName("边界条件 - 视频文件名过长")
    void testUploadVideo_fileNameTooLong2() {
        when(ossConfig.getMaxVideoSize()).thenReturn(100);
        String longName = "a".repeat(256) + ".mp4";
        MockMultipartFile file = new MockMultipartFile("file", longName, "video/mp4", new byte[]{0x00, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00});

        CommonResult<String> result = ossController.uploadVideo(file, null, request);

        assertEquals(400, result.getCode());
    }

    // ==================== 私有方法反射测试 ====================

    private Object invokePrivate(String methodName, Class<?>[] paramTypes, Object[] args) throws Exception {
        java.lang.reflect.Method method = OssController.class.getDeclaredMethod(methodName, paramTypes);
        method.setAccessible(true);
        return method.invoke(ossController, args);
    }

    @Test
    @DisplayName("私有方法 - validateMagicNumber null header返回false")
    void testValidateMagicNumber_nullHeader() throws Exception {
        Boolean result = (Boolean) invokePrivate("validateMagicNumber",
                new Class[]{byte[].class, String.class},
                new Object[]{null, ".jpg"});
        assertFalse(result);
    }

    @Test
    @DisplayName("私有方法 - validateMagicNumber header不足8字节返回false")
    void testValidateMagicNumber_shortHeader() throws Exception {
        Boolean result = (Boolean) invokePrivate("validateMagicNumber",
                new Class[]{byte[].class, String.class},
                new Object[]{new byte[]{0x00, 0x00}, ".jpg"});
        assertFalse(result);
    }

    @Test
    @DisplayName("私有方法 - validateMagicNumber 未知扩展名返回false")
    void testValidateMagicNumber_unknownExtension() throws Exception {
        byte[] header = new byte[]{0x00, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00};
        Boolean result = (Boolean) invokePrivate("validateMagicNumber",
                new Class[]{byte[].class, String.class},
                new Object[]{header, ".unknown"});
        assertFalse(result);
    }

    @Test
    @DisplayName("私有方法 - startsWith data短于magic返回false")
    void testStartsWith_dataShorterThanMagic() throws Exception {
        Boolean result = (Boolean) invokePrivate("startsWith",
                new Class[]{byte[].class, byte[].class},
                new Object[]{new byte[]{0x00, 0x00}, new byte[]{0x00, 0x00, 0x00, 0x00}});
        assertFalse(result);
    }

    @Test
    @DisplayName("私有方法 - startsWith data匹配magic返回true")
    void testStartsWith_match() throws Exception {
        Boolean result = (Boolean) invokePrivate("startsWith",
                new Class[]{byte[].class, byte[].class},
                new Object[]{new byte[]{0x42, 0x4D, 0x00, 0x00}, new byte[]{0x42, 0x4D}});
        assertTrue(result);
    }

    @Test
    @DisplayName("私有方法 - startsWith data不匹配magic返回false")
    void testStartsWith_noMatch() throws Exception {
        Boolean result = (Boolean) invokePrivate("startsWith",
                new Class[]{byte[].class, byte[].class},
                new Object[]{new byte[]{0x42, 0x4D, 0x00, 0x00}, new byte[]{(byte)0x89, 0x50}});
        assertFalse(result);
    }

    @Test
    @DisplayName("私有方法 - startsAt data长度不足返回false")
    void testStartAt_dataTooShort() throws Exception {
        Boolean result = (Boolean) invokePrivate("startsAt",
                new Class[]{byte[].class, byte[].class, int.class},
                new Object[]{new byte[]{0x00, 0x00, 0x00, 0x00}, new byte[]{0x66, 0x74, 0x79, 0x70}, 4});
        assertFalse(result);
    }

    @Test
    @DisplayName("私有方法 - startsAt 匹配返回true")
    void testStartAt_match() throws Exception {
        byte[] data = new byte[]{0x00, 0x00, 0x00, 0x18, 0x66, 0x74, 0x79, 0x70};
        byte[] magic = new byte[]{0x66, 0x74, 0x79, 0x70};
        Boolean result = (Boolean) invokePrivate("startsAt",
                new Class[]{byte[].class, byte[].class, int.class},
                new Object[]{data, magic, 4});
        assertTrue(result);
    }

    @Test
    @DisplayName("私有方法 - startsAt 不匹配返回false")
    void testStartAt_noMatch() throws Exception {
        byte[] data = new byte[]{0x00, 0x00, 0x00, 0x18, 0x66, 0x74, 0x79, 0x70};
        byte[] magic = new byte[]{(byte)0x89, 0x50, 0x4E, 0x47};
        Boolean result = (Boolean) invokePrivate("startsAt",
                new Class[]{byte[].class, byte[].class, int.class},
                new Object[]{data, magic, 4});
        assertFalse(result);
    }

    @Test
    @DisplayName("私有方法 - validateMagicNumber MOV不匹配(magic不匹配但长度足够)")
    void testValidateMagicNumber_movNoMatch() throws Exception {
        byte[] header = new byte[]{0x00, 0x00, 0x00, 0x18, 0x00, 0x00, 0x00, 0x00};
        Boolean result = (Boolean) invokePrivate("validateMagicNumber",
                new Class[]{byte[].class, String.class},
                new Object[]{header, ".mov"});
        assertFalse(result);
    }

    @Test
    @DisplayName("私有方法 - validateMagicNumber MOV匹配成功")
    void testValidateMagicNumber_movMatch() throws Exception {
        byte[] header = new byte[]{0x00, 0x00, 0x00, 0x18, 0x66, 0x74, 0x79, 0x70};
        Boolean result = (Boolean) invokePrivate("validateMagicNumber",
                new Class[]{byte[].class, String.class},
                new Object[]{header, ".mov"});
        assertTrue(result);
    }

    @Test
    @DisplayName("私有方法 - validateMagicNumber GIF不匹配")
    void testValidateMagicNumber_gifNoMatch() throws Exception {
        byte[] header = new byte[]{0x47, 0x49, 0x46, 0x38, 0x00, 0x00, 0x00, 0x00};
        Boolean result = (Boolean) invokePrivate("validateMagicNumber",
                new Class[]{byte[].class, String.class},
                new Object[]{header, ".gif"});
        assertFalse(result);
    }

    @Test
    @DisplayName("私有方法 - validateMagicNumber MP4不匹配")
    void testValidateMagicNumber_mp4NoMatch() throws Exception {
        byte[] header = new byte[]{0x00, 0x00, 0x00, 0x00, 0x66, 0x74, 0x79, 0x70};
        Boolean result = (Boolean) invokePrivate("validateMagicNumber",
                new Class[]{byte[].class, String.class},
                new Object[]{header, ".mp4"});
        assertFalse(result);
    }

    @Test
    @DisplayName("私有方法 - readFileHeader 正常8字节")
    void testReadFileHeader_normal() throws Exception {
        byte[] data = new byte[]{0x42, 0x4D, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00};
        MockMultipartFile file = new MockMultipartFile("file", "test.bmp", "image/bmp", data);
        byte[] result = (byte[]) invokePrivate("readFileHeader",
                new Class[]{org.springframework.web.multipart.MultipartFile.class},
                new Object[]{file});
        assertNotNull(result);
        assertEquals(8, result.length);
    }

    @Test
    @DisplayName("分段返回文件头的合法图片仍应上传成功")
    void testUploadImage_partialHeaderReads() throws IOException {
        byte[] data = new byte[]{(byte) 0xFF, (byte) 0xD8, (byte) 0xFF, 0, 0, 0, 0, 0, 0, 0, 0, 0};
        MockMultipartFile file = new MockMultipartFile("file", "test.jpg", "image/jpeg", data) {
            @Override
            public InputStream getInputStream() {
                return new ByteArrayInputStream(data) {
                    @Override
                    public synchronized int read(byte[] target, int offset, int length) {
                        return super.read(target, offset, Math.min(length, 2));
                    }
                };
            }
        };
        when(ossConfig.getMaxImageSize()).thenReturn(5);
        when(ossConfig.getOssClient()).thenReturn(ossClient);
        when(ossConfig.getBucketName()).thenReturn("test-bucket");
        when(ossConfig.getPublicUrl(any())).thenReturn("https://cdn.test/image.jpg");

        CommonResult<String> result = ossController.uploadImage(file, null, request);

        assertEquals(200, result.getCode());
        verify(ossClient).putObject(any(), any(), any(InputStream.class), any(com.aliyun.oss.model.ObjectMetadata.class));
    }

    @Test
    @DisplayName("空图片应返回格式错误而非抛出服务端异常")
    void testUploadImage_emptyFile() {
        when(ossConfig.getMaxImageSize()).thenReturn(5);
        MockMultipartFile file = new MockMultipartFile("file", "empty.jpg", "image/jpeg", new byte[0]);

        CommonResult<String> result = assertDoesNotThrow(() -> ossController.uploadImage(file, null, request));

        assertEquals(com.feige.common.result.ErrorCode.FILE_TYPE_NOT_ALLOWED.getCode(), result.getCode());
        verify(ossClient, never()).putObject(any(), any(), any(InputStream.class), any(com.aliyun.oss.model.ObjectMetadata.class));
    }

    // ==================== D-4修复: 每日上传配额 ====================

    @Test
    @DisplayName("D-4修复 - 图片超每日配额被拒绝(4xx)")
    void testUploadImage_dailyQuotaExceeded() {
        when(ossConfig.getMaxImageSize()).thenReturn(5);
        when(valueOps.increment(anyString())).thenReturn(201L); // 超过 DAILY_IMAGE_QUOTA=200
        byte[] jpgBytes = new byte[]{(byte) 0xFF, (byte) 0xD8, (byte) 0xFF, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00};
        MockMultipartFile file = new MockMultipartFile("file", "test.jpg", "image/jpeg", jpgBytes);
        when(request.getAttribute("userId")).thenReturn("u1");

        CommonResult<String> result = ossController.uploadImage(file, null, request);

        assertEquals(400, result.getCode());
        verify(ossClient, never()).putObject(any(), any(), any(InputStream.class),
                any(com.aliyun.oss.model.ObjectMetadata.class));
    }

    @Test
    @DisplayName("D-4修复 - Redis配额检查异常时放行(fail-open)")
    void testUploadImage_quotaRedisFailure_failOpen() throws IOException {
        when(ossConfig.getMaxImageSize()).thenReturn(5);
        when(valueOps.increment(anyString())).thenThrow(new RuntimeException("redis down"));
        byte[] jpgBytes = new byte[]{(byte) 0xFF, (byte) 0xD8, (byte) 0xFF, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00};
        MockMultipartFile file = new MockMultipartFile("file", "test.jpg", "image/jpeg", jpgBytes);
        when(request.getAttribute("userId")).thenReturn("u1");
        when(ossConfig.getOssClient()).thenReturn(ossClient);
        when(ossConfig.getBucketName()).thenReturn("test-bucket");
        when(ossConfig.getPublicUrl(any())).thenReturn("http://cdn.test.com/image.jpg");
        doReturn(null).when(ossClient).putObject(any(), any(), any(InputStream.class), any(com.aliyun.oss.model.ObjectMetadata.class));

        CommonResult<String> result = ossController.uploadImage(file, null, request);

        assertEquals(200, result.getCode());
    }

    @Test
    @DisplayName("D-2修复 - 视频上传携带Content-Disposition=attachment元数据")
    void testUploadVideo_setsAttachmentMetadata() throws IOException {
        when(ossConfig.getMaxVideoSize()).thenReturn(100);
        byte[] mp4Bytes = new byte[]{0x00, 0x00, 0x00, 0x18, 0x66, 0x74, 0x79, 0x70, 0x00, 0x00, 0x00, 0x00};
        MockMultipartFile file = new MockMultipartFile("file", "test.mp4", "video/mp4", mp4Bytes);
        when(request.getAttribute("userId")).thenReturn("u1");
        when(ossConfig.getOssClient()).thenReturn(ossClient);
        when(ossConfig.getBucketName()).thenReturn("test-bucket");
        when(ossConfig.getPublicUrl(any())).thenReturn("http://cdn.test.com/video.mp4");
        com.aliyun.oss.model.ObjectMetadata[] captured = new com.aliyun.oss.model.ObjectMetadata[1];
        doAnswer(inv -> {
            captured[0] = inv.getArgument(3);
            return null;
        }).when(ossClient).putObject(any(), any(), any(InputStream.class),
                any(com.aliyun.oss.model.ObjectMetadata.class));

        ossController.uploadVideo(file, null, request);

        assertNotNull(captured[0]);
        assertEquals("video/mp4", captured[0].getContentType());
        assertTrue(captured[0].getContentDisposition().startsWith("attachment"));
    }
}
