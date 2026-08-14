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

    @Test
    @DisplayName("正常场景 - 上传图片成功(JPG)")
    void testUploadImage_jpg_success() throws IOException {
        when(ossConfig.getMaxImageSize()).thenReturn(5);
        byte[] jpgBytes = new byte[]{(byte) 0xFF, (byte) 0xD8, (byte) 0xFF, 0x00, 0x00, 0x00, 0x00, 0x00};
        MockMultipartFile file = new MockMultipartFile("file", "test.jpg", "image/jpeg", jpgBytes);
        when(ossConfig.getOssClient()).thenReturn(ossClient);
        when(ossConfig.getBucketName()).thenReturn("test-bucket");
        when(ossConfig.getPublicUrl(any())).thenReturn("http://cdn.test.com/image.jpg");
        doReturn(null).when(ossClient).putObject(any(), any(), any(InputStream.class));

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
        doReturn(null).when(ossClient).putObject(any(), any(), any(InputStream.class));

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
        doReturn(null).when(ossClient).putObject(any(), any(), any(InputStream.class));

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
        doReturn(null).when(ossClient).putObject(any(), any(), any(InputStream.class));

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
        doReturn(null).when(ossClient).putObject(any(), any(), any(InputStream.class));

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
        doReturn(null).when(ossClient).putObject(any(), any(), any(InputStream.class));

        CommonResult<String> result = ossController.uploadImage(file, null, request);

        assertEquals(200, result.getCode());
    }

    @Test
    @DisplayName("正常场景 - 上传WebP图片成功")
    void testUploadImage_webp_success() throws IOException {
        when(ossConfig.getMaxImageSize()).thenReturn(5);
        byte[] webpBytes = new byte[]{0x52, 0x49, 0x46, 0x46, 0x00, 0x00, 0x00, 0x00};
        MockMultipartFile file = new MockMultipartFile("file", "test.webp", "image/webp", webpBytes);
        when(ossConfig.getOssClient()).thenReturn(ossClient);
        when(ossConfig.getBucketName()).thenReturn("test-bucket");
        when(ossConfig.getPublicUrl(any())).thenReturn("http://cdn.test.com/image.webp");
        doReturn(null).when(ossClient).putObject(any(), any(), any(InputStream.class));

        CommonResult<String> result = ossController.uploadImage(file, null, request);

        assertEquals(200, result.getCode());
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
        doReturn(null).when(ossClient).putObject(any(), any(), any(InputStream.class));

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
        doThrow(new RuntimeException("OSS不可用")).when(ossClient).putObject(any(), any(), any(InputStream.class));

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
        doThrow(new RuntimeException("OSS不可用")).when(ossClient).putObject(any(), any(), any(InputStream.class));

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
        doReturn(null).when(ossClient).putObject(any(), any(), any(InputStream.class));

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
        doReturn(null).when(ossClient).putObject(any(), any(), any(InputStream.class));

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
    @DisplayName("正常场景 - 上传AVI视频成功")
    void testUploadVideo_avi_success() throws IOException {
        when(ossConfig.getMaxVideoSize()).thenReturn(100);
        byte[] aviBytes = new byte[]{0x52, 0x49, 0x46, 0x46, 0x00, 0x00, 0x00, 0x00};
        MockMultipartFile file = new MockMultipartFile("file", "test.avi", "video/x-msvideo", aviBytes);
        when(ossConfig.getOssClient()).thenReturn(ossClient);
        when(ossConfig.getBucketName()).thenReturn("test-bucket");
        when(ossConfig.getPublicUrl(any())).thenReturn("http://cdn.test.com/video.avi");
        doReturn(null).when(ossClient).putObject(any(), any(), any(InputStream.class));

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
        doReturn(null).when(ossClient).putObject(any(), any(), any(InputStream.class));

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
        doReturn(null).when(ossClient).putObject(any(), any(), any(InputStream.class));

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
        doReturn(null).when(ossClient).putObject(any(), any(), any(InputStream.class));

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
        doReturn(null).when(ossClient).putObject(any(), any(), any(InputStream.class));

        CommonResult<String> result = ossController.uploadVideo(file, null, request);

        assertEquals(200, result.getCode());
    }
}
