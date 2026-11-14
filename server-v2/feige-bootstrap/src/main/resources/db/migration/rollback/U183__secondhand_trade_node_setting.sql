-- U183：回滚"二手交易节点时限后台可配"。
DROP TABLE IF EXISTS `secondhand_trade_node_setting`;
DELETE FROM schema_catalog WHERE table_name = 'secondhand_trade_node_setting';
