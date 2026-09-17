package com.feige.service.domain.course.service;

import lombok.Data;

import java.util.List;
import java.util.Map;

/**
 * 教务系统导入服务接口
 * 对接正方教务系统（经 WebVPN + CAS 单点登录），实现「输入账号密码 → 导入课表」。
 *
 * 流程:
 * 1. getCaptcha(): 后端访问教务系统登录页（经 CAS/WebVPN 重定向），获取验证码与会话 Cookie
 * 2. loginAndImport(): 用户提交 账号+密码+验证码，后端完成 CAS 登录、抓取课表并导入
 */
public interface EduSystemService {

    /**
     * 获取教务系统登录验证码（同时建立会话，缓存 Cookie）
     * @return 会话ID + 验证码Base64（无验证码时 captchaBase64 为 null）
     */
    CaptchaResult getCaptcha();

    /**
     * 登录教务系统并导入课表
     * @param req 登录请求（账号/密码/验证码/会话ID/学年/学期）
     * @param userId 当前用户ID
     * @param schoolId 学校ID
     * @return 导入的课程列表
     */
    List<Map<String, Object>> loginAndImport(LoginRequest req, String userId, Integer schoolId);

    /** 验证码获取结果 */
    @Data
    class CaptchaResult {
        /** 会话ID（登录时需回传） */
        private String sessionId;
        /** 验证码图片 Base64（data:image 格式），无验证码时为 null */
        private String captchaBase64;
        /** 是否需要验证码 */
        private boolean hasCaptcha;

        // ===== 诊断字段（联调时用于确认真实登录页结构，不影响正常流程） =====
        /** 跟随重定向后最终落地的登录页 URL */
        private String finalLoginUrl;
        /** 登录表单提交地址（action） */
        private String formAction;
        /** 登录页检测到的表单字段名列表 */
        private List<String> inputFields;
        /** 是否检测到 CAS execution token */
        private boolean hasExecution;
        /** 是否检测到正方 RSA 公钥线索（存在 login_getPublicKey 或 modulus） */
        private boolean rsaHint;
    }

    /** 登录请求 */
    @Data
    class LoginRequest {
        /** 教务系统账号（学号） */
        private String username;
        /** 教务系统密码 */
        private String password;
        /** 验证码（无验证码时可不传） */
        private String captcha;
        /** getCaptcha 返回的会话ID */
        private String sessionId;
        /** 学年，如 "2024-2025"（不传则取当前学年） */
        private String xnm;
        /** 学期，正方: 1=上学期 2=下学期（不传则取当前学期） */
        private String xqm;
    }
}
