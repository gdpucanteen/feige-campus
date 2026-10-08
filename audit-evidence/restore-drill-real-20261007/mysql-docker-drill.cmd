@echo off
rem Host-side wrapper pointing at the ISOLATED drill instance (one-shot container
rem v2-drill-mysql), not the staging business instance. Password via MYSQL_PWD env.
docker exec -i -e MYSQL_PWD=%V2_DRILL_MYSQL_PWD% v2-drill-mysql mysql %*
