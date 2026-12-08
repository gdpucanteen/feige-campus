-- Growth business-event references include their source type and full PublicId.
-- A content reference such as "content:<uuid>" is 44 characters, so VARCHAR(32)
-- silently prevented valid POST points from being recorded by the fail-soft adapter.
ALTER TABLE user_points_log
    MODIFY COLUMN ref_type VARCHAR(64) NULL
        COMMENT '业务来源定位（含 content:<uuid>），供积分流水审计与幂等回收';
