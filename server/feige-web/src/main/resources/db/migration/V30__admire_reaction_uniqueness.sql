-- Enforce one active reaction per user/target/type. Historical duplicates are
-- collapsed first, keeping the most recently updated row.
DELETE older
FROM `bbs_admire` older
JOIN `bbs_admire` newer
  ON newer.`userId` = older.`userId`
 AND newer.`targetId` = older.`targetId`
 AND newer.`isContent` = older.`isContent`
 AND (
      newer.`updateTime` > older.`updateTime`
      OR (newer.`updateTime` = older.`updateTime` AND newer.`id` > older.`id`)
 );

ALTER TABLE `bbs_admire`
    ADD UNIQUE KEY `uk_admire_user_target_content` (`userId`, `targetId`, `isContent`);
