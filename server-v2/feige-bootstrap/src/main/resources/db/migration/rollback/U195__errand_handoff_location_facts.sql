-- U195 removes the new location-segment facts and their precise coordinates.
DELETE FROM schema_catalog WHERE table_name = 'errand_handoff_location_fact';
DROP TABLE IF EXISTS `errand_handoff_location_fact`;
