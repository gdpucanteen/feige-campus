-- U125: 回滚 V125（会话置顶/免打扰偏好表）。
-- 回滚意味着置顶与免打扰能力整体下线：偏好事实随表删除（这是个人偏好，不是资金/账务事实）。
DELETE FROM schema_catalog WHERE table_name = 'conversation_participant_pref';

DROP TABLE IF EXISTS `conversation_participant_pref`;
