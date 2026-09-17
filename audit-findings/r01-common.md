# feige-common 模块安全与代码审查报告 (r01)

- 审查范围: `C:/Users/Admin/Desktop/feige-campus/server/feige-common/src/main` 全部 47 个 .java 文件 + 4 个 i18n 资源文件
- 审查方式: 只读逐文件审查；关键结论均通过调用方交叉验证（feige-web / feige-service / 前端客户端 / docker/nginx.conf），加解密行为在 Temurin JDK 21.0.11 上用 jshell 实测复现
- 审查日期: 2026-09-08

---

### BUG-1 [P0] RsaUtils.decrypt 的 OAEP 转换未显式指定 OAEPParameterSpec，MGF1 落到 SHA-1，与全部前端客户端密文格式不兼容，解密必然失败

- 文件: C:/Users/Admin/Desktop/feige-campus/server/feige-common/src/main/java/com/feige/common/security/RsaUtils.java
- 行号: L109-119（密文协商根因），前端客户端: `apps/admin/src/stores/auth.ts` L94-99、`apps/mini-program/src/utils/rsa.ts` L208-224、`apps/mini-program/src/pages/login/index.vue` L201-233
- 现有代码:
```java
public String decrypt(String encryptedBase64) {
    try {
        Cipher cipher = Cipher.getInstance("RSA/ECB/OAEPWithSHA-256AndMGF1Padding");
        cipher.init(Cipher.DECRYPT_MODE, privateKey);
        byte[] decrypted = cipher.doFinal(Base64.getDecoder().decode(encryptedBase64));
        return new String(decrypted, StandardCharsets.UTF_8);
    } catch (Exception e) {
        log.error("RSA解密失败: {}", e.getMessage());
        throw new BusinessException(ErrorCode.SYSTEM_ERROR, "解密失败");
    }
}
```
- 问题:
  - 机制：JCA 的转换名 `RSA/ECB/OAEPWithSHA-256AndMGF1Padding` 只指定了 OAEP 主摘要为 SHA-256，**未指定 MGF1 的哈希**。SunJCE 对该名称默认使用 **MGF1-SHA1**。本项目实际 JDK（Temurin 21.0.11）实测输出：`DIGEST=SHA-256 MGF_ALG=MGF1 MGF1_HASH=SHA-1`。
  - 前端实际密文（已核实两处调用方）：
    1. H5 手机号登录/发验证码（mini-program `rsa.ts` / `login/index.vue`）使用 Web Crypto `RSA-OAEP`，key 导入时 `hash: 'SHA-256'`。按 W3C WebCrypto 规范，OAEP 主摘要与 MGF1 **都用 SHA-256**。
    2. 管理后台登录（admin `auth.ts` L94-96）使用 **JSEncrypt**，它只支持 **PKCS#1 v1.5** 填充，根本不是 OAEP。
  - 触发条件：任何一次真实解密请求。实测（jshell 模拟两种客户端密文 → 按 RsaUtils 现有代码解密）：WebCrypto 型密文 → `BadPaddingException`；JSEncrypt 型（PKCS1）密文 → `BadPaddingException`。
  - 后果：`AuthController.adminLogin`（L148 decrypt）、`EduSystemController`（L68 decrypt）、`UserServiceImpl.sendSmsCode`（L172）/`loginByPhone`（L233）全部解密失败 → 管理后台密码登录、H5 手机号+验证码登录、短信验证码发送**恒定失败**，且无明文回退（`sendSmsCode` catch 后直接抛"手机号解密失败"）。整个 RSA 传输加密链路自上线即不可用。
- 修复: 解密时显式传 OAEPParameterSpec 以固定 MGF1=SHA-256（与 Web Crypto 对齐）；同时管理后台前端需改用 Web Crypto（或后端增加 PKCS#1 v1.5 兼容分支）：
```java
public String decrypt(String encryptedBase64) {
    try {
        Cipher cipher = Cipher.getInstance("RSA/ECB/OAEPWithSHA-256AndMGF1Padding");
        // 显式指定 OAEP 参数：digest=SHA-256 且 MGF1=SHA-256，与 Web Crypto RSA-OAEP(SHA-256) 对齐
        cipher.init(Cipher.DECRYPT_MODE, privateKey,
                new OAEPParameterSpec("SHA-256", "MGF1",
                        MGF1ParameterSpec.SHA256, PSource.PSpecified.DEFAULT));
        byte[] decrypted = cipher.doFinal(Base64.getDecoder().decode(encryptedBase64));
        return new String(decrypted, StandardCharsets.UTF_8);
    } catch (Exception e) {
        log.error("RSA解密失败: {}", e.getMessage());
        throw new BusinessException(ErrorCode.SYSTEM_ERROR, "解密失败");
    }
}
```
  （admin 端 `new JSEncrypt().encrypt()` 产出的是 PKCS#1 v1.5 密文，与本修复仍不兼容，需同步改为 `apps/mini-program/src/utils/rsa.ts` 同款 WebCrypto 实现。）

---

### BUG-2 [P0] ClientIpUtils 取 X-Forwarded-For 第一个值，可被请求头伪造，支付回调 IP 白名单与全部按 IP 限流可被绕过

- 文件: C:/Users/Admin/Desktop/feige-campus/server/feige-common/src/main/java/com/feige/common/utils/ClientIpUtils.java
- 行号: L77-97（`getClientIp`），关联配置: `docker/nginx/nginx.conf` L120/132/145/158
- 现有代码:
```java
if (isTrustedProxy(remoteAddr)) {
    String ip = request.getHeader("X-Forwarded-For");
    if (StringUtils.hasText(ip) && !"unknown".equalsIgnoreCase(ip)) {
        if (ip.contains(",")) {
            ip = ip.split(",")[0].trim();   // 取第一个 = 最左侧 = 客户端可任意伪造的值
        }
        return ip;
    }
    ip = request.getHeader("X-Real-IP");
    ...
```
- 问题:
  - 机制：nginx 配置使用 `proxy_set_header X-Forwarded-For $proxy_add_x_forwarded_for;`（已核实 docker/nginx/nginx.conf 四处），该指令是**追加**而非覆盖：客户端自带任意 `X-Forwarded-For: <伪造值>` 时，到达后端的头为 `<伪造值>, <真实IP>`。`getClientIp` 恰恰取第一段，即攻击者完全可控的值。只有当请求方不可信（remoteAddr 非内网）时才忽略该头，但正常部署中所有外部请求都经 nginx 转入（remoteAddr=内网），判定形同虚设。
  - 触发条件：攻击者对任意经 nginx 的接口携带伪造 XFF 头。
  - 后果（均已在调用方核实）：
    1. `feige-web/security/PaymentCallbackIpFilter.java` L65 用该值做微信支付回调端点（/v1/payment/paySuccess、refundSuccess、transferSuccess）的 IP 白名单——携带 `X-Forwarded-For: <白名单IP>` 即可通过校验，白名单层完全失效（该类注释声称"防止伪造 X-Forwarded-For 绕过"，实际实现正是可绕过）。后续仅剩微信签名校验一道防线，且验签失败重放/DoS 防护被剥除。
    2. `feige-web/security/RateLimitAspect.java` L126 所有 `key="ip"` 限流（admin-login 5次/分、sms-send、phone-login、payment 等）按伪造 IP 计数，轮换 XFF 即可无限绕过 → 管理员密码爆破、短信轰炸（短信费用损失）、支付接口滥用。
- 修复: 单层可信代理下应使用 nginx **覆盖式**设置的头或 XFF 最右段。nginx 已用 `proxy_set_header X-Real-IP $remote_addr;` 覆盖（不可伪造），优先取它；若取 XFF 则取最右侧非可信段：
```java
public static String getClientIp(HttpServletRequest request) {
    if (request == null) return "unknown";
    String remoteAddr = request.getRemoteAddr();
    if (isTrustedProxy(remoteAddr)) {
        // X-Real-IP 由可信 Nginx 覆盖设置（$remote_addr），客户端无法伪造
        String ip = request.getHeader("X-Real-IP");
        if (StringUtils.hasText(ip) && !"unknown".equalsIgnoreCase(ip)) {
            return ip.trim();
        }
        ip = request.getHeader("X-Forwarded-For");
        if (StringUtils.hasText(ip) && !"unknown".equalsIgnoreCase(ip)) {
            // 多级代理下从右向左跳过可信代理，取第一个非可信 IP
            String[] parts = ip.split(",");
            for (int i = parts.length - 1; i >= 0; i--) {
                String candidate = parts[i].trim();
                if (!isTrustedProxy(candidate)) {
                    return candidate;
                }
            }
        }
    }
    return remoteAddr != null ? remoteAddr : "unknown";
}
```

---

### BUG-3 [P2] ErrorCode 409 码重复（CONFLICT 与 CONCURRENT_UPDATE_FAILED），异常处理器按 code 反查导致并发冲突错误文案被"资源冲突"顶替

- 文件: C:/Users/Admin/Desktop/feige-campus/server/feige-common/src/main/java/com/feige/common/result/ErrorCode.java（L23、L27）；触发点: C:/Users/Admin/Desktop/feige-campus/server/feige-common/src/main/java/com/feige/common/exception/GlobalExceptionHandler.java（L67-78 `resolveI18nMessage`）
- 行号: ErrorCode.java L118-123（`fromCode` 线性扫描返回首个匹配）
- 现有代码:
```java
CONFLICT(409, "资源冲突", "common.conflict"),
...
CONCURRENT_UPDATE_FAILED(409, "操作冲突，数据已被其他请求修改，请刷新后重试", "common.concurrent_update_failed"),

public static ErrorCode fromCode(int code) {
    for (ErrorCode ec : values()) {
        if (ec.code == code) return ec;
    }
    return SYSTEM_ERROR;
}
```
```java
private String resolveI18nMessage(BusinessException e) {
    ErrorCode errorCode = ErrorCode.fromCode(e.getCode());   // 409 永远命中先声明的 CONFLICT
    ...
    if (errorCode != ErrorCode.SYSTEM_ERROR) {
        return MessageUtils.get(errorCode.getMessageKey());  // 返回 "资源冲突"
    }
```
- 问题:
  - 机制：两个枚举共用 code=409，`fromCode` 按声明顺序返回第一个（CONFLICT）。`GlobalExceptionHandler.resolveI18nMessage` 只拿 `e.getCode()` 反查，丢弃了 BusinessException 实际携带的 ErrorCode/messageKey。
  - 触发条件：任何抛出 `CONCURRENT_UPDATE_FAILED` 的路径——已核实真实存在于 `feige-service/.../PageTemplateServiceImpl.java` L482 及代码生成模板 `ServiceTemplate.java`/`CasTemplate.java`（乐观锁 CAS 失败时抛出）。
  - 后果：用户/前端收到的 message 恒为"资源冲突"，而非"操作冲突，数据已被其他请求修改，请刷新后重试"；i18n 的 `common.concurrent_update_failed` 在 4 种语言里配置了却永远不会命中。功能上仍返回 409，仅文案/语义降级，故定 P2。
- 修复: BusinessException 增加并保留 errorCode 字段的权威性，`resolveI18nMessage` 直接使用 `e.getErrorCode()`（BusinessException 已有 `getErrorCode()`），不再用 `fromCode(e.getCode())` 反查：
```java
private String resolveI18nMessage(BusinessException e) {
    ErrorCode errorCode = e.getErrorCode();
    if (errorCode == null) {
        return e.getMessage() != null ? e.getMessage() : MessageUtils.get("common.system_error_retry");
    }
    return MessageUtils.get(errorCode.getMessageKey());
}
```
  同时消除重复码（如 CONCURRENT_UPDATE_FAILED 改为 40901），避免其他按 code 反查的地方再踩坑。

---

### BUG-4 [P2] i18n 资源文件缺失已上线错误码的 messageKey，用户直接看到原始 key（如 "user.openid_duplicate"）

- 文件: C:/Users/Admin/Desktop/feige-campus/server/feige-common/src/main/resources/i18n/messages.properties、messages_en_US.properties、messages_zh_TW.properties、messages_ja_JP.properties；触发链: ErrorCode.java（L45-47、L92-108）+ GlobalExceptionHandler.java L56 `resolveI18nMessage` + MessageUtils.java L53-60
- 行号: messages.properties 全文（缺少 `user.openid_duplicate`、`user.school_not_selected`、`rate_limit.*`（8 个）、`ws.*`（6 个））
- 现有代码:
```java
// MessageUtils.get —— key 不存在时返回 key 本身
return ms.getMessage(key, args, key, locale);
```
```java
OPENID_DUPLICATE(10016, "登录冲突，请重试", "user.openid_duplicate"),
```
- 问题:
  - 机制：`GlobalExceptionHandler.handleBusinessException` 对所有带 ErrorCode 的异常统一走 `MessageUtils.get(errorCode.getMessageKey())`；四个 properties 文件均未定义 `user.openid_duplicate` 等 key，`ResourceBundleMessageSource`（`useCodeAsDefaultMessage=true`）兜底返回 **key 字符串本身**，枚举里的中文默认 message 被覆盖丢弃。
  - 触发条件（已核实真实可达）：`feige-service/.../UserServiceImpl.java` L117 微信登录并发注册冲突时抛 `BusinessException(OPENID_DUPLICATE, "注册冲突，请重试")` → 前端收到 `message="user.openid_duplicate"`。
  - 后果：用户看到无意义的技术字符串；en/zh_TW/ja 本地化全部失效。其余缺 key 的码：`user.school_not_selected`、`rate_limit.publish~api`（90001-90008）、`ws.*`（100001-100006）当前无 BusinessException 调用方，属埋雷（一旦接入限流/WS 错误透出即同样露 key）。
- 修复: 在全部 4 个 messages_*.properties 补齐缺失 key，至少覆盖已使用的：
```properties
# --- 用户相关（补充） ---
user.school_not_selected=请先选择学校
user.openid_duplicate=登录冲突，请重试
# --- 限流（补充，与 ErrorCode 90001-90008 对应） ---
rate_limit.publish=发帖过于频繁，请稍后再试
rate_limit.like=点赞过于频繁，请稍后再试
rate_limit.comment=评论过于频繁，请稍后再试
rate_limit.chat=发送消息过于频繁，请稍后再试
rate_limit.search=搜索过于频繁，请稍后再试
rate_limit.payment=支付请求过于频繁，请稍后再试
rate_limit.upload=上传请求过于频繁，请稍后再试
rate_limit.api=API调用过于频繁，请稍后再试
# --- WebSocket（补充，与 ErrorCode 100001-100006 对应） ---
ws.auth_failed=WebSocket认证失败
ws.connection_not_found=WebSocket连接不存在
ws.session_expired=WebSocket会话已过期
ws.rate_limit=WebSocket消息频率超限
ws.message_too_large=WebSocket消息过大
ws.message_invalid=WebSocket消息格式无效
```
  并按语言翻译到 en_US/zh_TW/ja_JP；建议加单测遍历 `ErrorCode.values()` 校验 messageKey 在各 bundle 中存在。

---

### BUG-5 [P2] TotpUtils 防重放黑名单 TTL 计算不足且检查非原子，同一验证码在有效期内可被二次使用

- 文件: C:/Users/Admin/Desktop/feige-campus/server/feige-common/src/main/java/com/feige/common/security/TotpUtils.java
- 行号: L72-100（`verifyCode`）、L82-96（窗口遍历与标记）
- 现有代码:
```java
for (long window : new long[]{currentWindow - 1, currentWindow, currentWindow + 1}) {
    String replayKey = "totp:used:" + secret + ":" + window;
    if (Boolean.TRUE.equals(redisTemplate.hasKey(replayKey))) {
        continue; // 此窗口已使用，尝试下一个窗口
    }
    String expectedCode = generateCode(secret, window);
    if (code.equals(expectedCode)) {
        redisTemplate.opsForValue().set(replayKey, "1", TOTP_PERIOD * 2L, TimeUnit.SECONDS); // TTL=60s，自首次使用时刻起算
        return true;
    }
}
```
- 问题:
  - 机制一（TTL 缺口）：窗口 W 的验证码在接受窗口 `{W-1, W, W+1}` 内始终有效，即从最早可被接受的时刻 `W*30-30` 到 `W*30+60`（最晚可接受点）。而黑名单 TTL=60s 是**自首次验证成功时刻**起算的。若首次使用发生在"未来窗口"容差期（服务端当前窗口为 W-1 时即提交了窗口 W 的码，用户手机时钟偏快 30 秒内即可发生），则 key 在 `t1+60 < W*30+60` 时刻过期，而该码在此之后仍可被接受 → 存在最长约 30 秒的重放缺口（例：首用于 `W*30-29`，key 于 `W*30+31` 过期，`W*30+32` 重放成功）。注释声称"TTL 覆盖前后窗口有效期"与实际不符。
  - 机制二（check-then-act 竞态）：`hasKey` 检查与 `set` 标记是两个独立 Redis 命令、非原子。两个携带同一验证码的并发登录请求可同时通过 `hasKey` 检查并都验证成功（应使用 `SET key val NX EX` 原子占位，或 Lua）。
  - 触发条件：攻击者/复用方捕获管理员刚用过的一次性验证码，在缺口期或并发窗口内重放；后果：2FA 一次性语义被打破，管理员 2FA（`AuthController` L289/L320 调用）防重放承诺失效，属纵深防御削弱，故定 P2。
- 修复: 用原子 NX 占位替代 hasKey+set，TTL 覆盖到该码最晚可接受时刻（自窗口起点起 90 秒）：
```java
if (code.equals(expectedCode)) {
    // 原子占位：仅第一个请求成功；TTL 覆盖窗口 W 验证码的整个可接受期（W*30-30 至 W*30+60）
    Boolean acquired = redisTemplate.opsForValue()
            .setIfAbsent(replayKey, "1", TOTP_PERIOD * 3L, TimeUnit.SECONDS);
    if (Boolean.TRUE.equals(acquired)) {
        return true;
    }
    log.warn("TOTP验证码重放被拦截: window={}", window);
    // 占位失败视为重放，继续尝试其他窗口
}
```

---

## 已覆盖文件清单

feige-common/src/main 下共 51 个文件，全部逐一完整读取：

**java (47)**
1. api/client/AuthInternalClient.java
2. api/client/ContentInternalClient.java
3. api/client/ErrandInternalClient.java
4. api/client/PaymentInternalClient.java
5. api/dto/ContentDTO.java
6. api/dto/ErrandOrderDTO.java
7. api/dto/PaymentRecordDTO.java
8. api/dto/UserDTO.java
9. api/result/ApiResult.java
10. config/I18nConfig.java
11. config/ImageUrlSerializer.java
12. config/TrustedProxyConfig.java
13. constant/CommonConstants.java
14. enums/CommentState.java
15. enums/ContentState.java
16. enums/ContentType.java
17. enums/ErrandOrderState.java
18. enums/PartyStatus.java
19. enums/PayState.java
20. enums/SecondhandStatus.java
21. enums/TaskOrderState.java
22. enums/UserState.java
23. enums/UserType.java
24. event/ClockInPaymentEvent.java
25. event/ContentPublishedEvent.java
26. event/DomainEvent.java
27. event/DomainEventHandler.java
28. event/DomainEventPublisher.java
29. event/ErrandOrderCreatedEvent.java
30. event/PaymentCompletedEvent.java
31. event/ScoreRedeemEvent.java
32. event/UserRegisteredEvent.java
33. exception/BusinessException.java
34. exception/GlobalExceptionHandler.java
35. result/CommonResult.java
36. result/ErrorCode.java
37. result/PageResult.java
38. security/JwtUtils.java
39. security/RsaUtils.java
40. security/SecurityUtils.java
41. security/TotpUtils.java
42. utils/ClientIpUtils.java
43. utils/IdUtils.java
44. utils/MessageUtils.java
45. utils/PageUtil.java
46. utils/PasswordUtils.java
47. utils/SnowflakeIdGenerator.java

**resources (4)**

48. i18n/messages.properties
49. i18n/messages_en_US.properties
50. i18n/messages_ja_JP.properties
51. i18n/messages_zh_TW.properties

**交叉验证过的范围外文件（只读，用于自证）**: feige-web `AuthController.java`、`EduSystemController.java`、`PaymentCallbackIpFilter.java`、`RateLimitAspect.java`、`application.yml`；feige-service `UserServiceImpl.java`、`PageTemplateServiceImpl.java`；`docker/nginx/nginx.conf`；前端 `apps/admin/src/stores/auth.ts`、`apps/mini-program/src/utils/rsa.ts`、`apps/mini-program/src/pages/login/index.vue`。

**排查后判定不构成 bug 的疑点（留档）**: `GlobalExceptionHandler.resolveHttpStatus` 对 400-599 区间调用 `HttpStatus.valueOf` 理论可抛 IllegalArgumentException，但生产路径所有 code 均来自 ErrorCode 枚举（值均合法），仅测试代码使用 599，无可达触发路径；`SnowflakeIdGenerator` 时钟回拨处理正确；`JwtUtils` 双密钥 + subject 校验无混用漏洞；`SecurityUtils.isAdmin` 校验链完整；`ImageUrlSerializer` 静态映射在单上下文下行为正确。
