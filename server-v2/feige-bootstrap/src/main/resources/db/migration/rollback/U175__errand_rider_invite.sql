-- U175：回滚 V175，删掉定向邀约表。
--
-- 回滚后：后台不能再点名请骑手，骑手也看不到待处理邀约；已经发出去的邀约全部作废
-- （订单本身不受影响——接单事实在 errand_order 上，从来不在本表里）。
-- 因此这条回滚是安全的：不需要停写，也不会让任何进行中的订单失去骑手。
DROP TABLE IF EXISTS `errand_rider_invite`;

DELETE FROM schema_catalog WHERE table_name = 'errand_rider_invite';
