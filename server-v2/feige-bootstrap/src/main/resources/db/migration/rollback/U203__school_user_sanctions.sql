DELETE FROM schema_catalog WHERE table_name IN (
    'school_user_sanction',
    'school_user_sanction_action',
    'school_user_sanction_command',
    'school_user_sanction_decision',
    'school_user_sanction_appeal',
    'school_user_sanction_notice_outbox'
);

DROP TABLE IF EXISTS `school_user_sanction_notice_outbox`;
DROP TABLE IF EXISTS `school_user_sanction_appeal`;
DROP TABLE IF EXISTS `school_user_sanction_decision`;
DROP TABLE IF EXISTS `school_user_sanction_command`;
DROP TABLE IF EXISTS `school_user_sanction_action`;
DROP TABLE IF EXISTS `school_user_sanction`;
