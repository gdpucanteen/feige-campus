-- U142 回滚：移除 V142 追加的"内容与媒体文件的删除"章节（只回退该章节文本）。
UPDATE agreement_document
SET content = REPLACE(content, '<h2>第六章 内容与媒体文件的删除</h2><p>您删除帖子、评论或注销账号后，相关内容将立即对其他用户不可见。其中的图片等媒体文件进入回收期（保留期），保留期内仅用于安全审计与争议处理，期满后由系统删除。受对象存储异步清理机制影响，媒体文件字节可能在保留期结束后的同步窗口内仍存在于存储桶中，但已不可通过本平台访问，也不再用于任何业务展示。</p>', ''),
    updated_at = UTC_TIMESTAMP(6)
WHERE doc_key = 'PRIVACY_POLICY'
  AND status = 'DRAFT'
  AND content LIKE '%内容与媒体文件的删除%';
