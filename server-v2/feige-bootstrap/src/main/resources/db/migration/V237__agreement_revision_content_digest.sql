ALTER TABLE agreement_revision
    ADD COLUMN content_sha256 BINARY(32) NULL COMMENT '发布时正文 UTF-8 SHA-256 校验值';

UPDATE agreement_revision
SET content_sha256 = UNHEX(SHA2(content, 256));

ALTER TABLE agreement_revision
    MODIFY COLUMN content_sha256 BINARY(32) NOT NULL COMMENT '发布时正文 UTF-8 SHA-256 校验值';
