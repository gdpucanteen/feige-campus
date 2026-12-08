DELETE FROM schema_catalog WHERE table_name IN ('school_policy_revision', 'school_policy_draft', 'school_policy_command');
DROP TABLE IF EXISTS `school_policy_command`;
DROP TABLE IF EXISTS `school_policy_draft`;
DROP TABLE IF EXISTS `school_policy_revision`;
ALTER TABLE school_access_policy DROP COLUMN action_matrix;
