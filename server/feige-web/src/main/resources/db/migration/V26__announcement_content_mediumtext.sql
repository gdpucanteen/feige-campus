-- SQL-05-01修复: 公告 content 字段从 TEXT(64KB) 改为 MEDIUMTEXT(16MB)，防止长公告截断
ALTER TABLE `bbs_announcement` MODIFY COLUMN `content` MEDIUMTEXT NULL COMMENT '内容';
