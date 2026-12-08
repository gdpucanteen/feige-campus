DELETE FROM schema_catalog
WHERE table_name IN ('agreement_action_policy_clause', 'agreement_action_policy');

DROP TABLE IF EXISTS agreement_action_policy_clause;
DROP TABLE IF EXISTS agreement_action_policy;
