-- =====================================================================================
-- V90 media_object.strip_exif：受理用途决定的"入库前剥离 EXIF"隐私位
--
-- 起因：手机/相机直出的 JPEG 在 APP1(EXIF) 段里携带 GPS 坐标、机型、拍摄时间——
-- 用户发的校园帖子图、头像等公开可见图一旦原图落库，这些位置/设备隐私就随签名 URL
-- 一起泄露。审核用的证件照（VERIFICATION_PROOF）则相反：审核需要看原件，不能剥。
--
-- 为什么需要这一列：三步上传契约（prepareUpload 登记 → 客户端直传/代理写字节 →
-- completeUpload 服务端读回字节做最终校验）里，只有 prepareUpload 知道 purpose，
-- completeUpload 只拿到 mediaId。剥不剥是受理时拍板、完成时执行，这个决定必须落库
-- 跨 HTTP 请求存活，不能由客户端在 complete 时自报（可被抓包改成"不剥"）。
--
-- 语义：
--   strip_exif = 1  → completeUpload 对 image/jpeg 走 JpegMetadataStripper 摘除
--                     APP1/APP13/APP14/COM 段，按清洗字节重算内容寻址 key/size/sha 后 CAS 换身份；
--   strip_exif = 0  → 原字节落库（证件照、跑腿凭证、聊天、AI 文档、历史行）。
--
-- 为什么 NOT NULL DEFAULT 0 而不是 NULLable：与 V21 的事实时间戳不同——这是一个布尔开关，
-- 安全缺省就是 false（保留原件）。历史行无法也不应回溯清洗，DEFAULT 0 让它们语义正确，
-- 读路径无需三态判空。
-- 无新表、无新 ciphertext 列：schema_catalog 不需要新登记（同 V21 口径）。
-- =====================================================================================

ALTER TABLE media_object
    ADD COLUMN strip_exif TINYINT(1) NOT NULL DEFAULT 0
        COMMENT '受理用途隐私位：1=入库前剥离 JPEG EXIF 等元数据（发帖/头像）；0=保留原件（证件等）'
        AFTER deleted_at;
