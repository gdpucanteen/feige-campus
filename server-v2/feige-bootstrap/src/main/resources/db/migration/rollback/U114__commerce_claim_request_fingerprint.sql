-- U114: 回滚 V114（丢弃请求指纹列；回滚后重放判定回到"只认键"）
ALTER TABLE commerce_command_claim DROP COLUMN request_fingerprint;
