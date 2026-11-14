-- U182：回滚"二手议价时限后台可配"。
DROP TABLE IF EXISTS `secondhand_trade_timing`;
DELETE FROM schema_catalog WHERE table_name = 'secondhand_trade_timing';

