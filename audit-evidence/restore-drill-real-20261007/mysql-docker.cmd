@echo off
rem Host-side wrapper: forwards restore-drill.ps1 mysql calls into the staging
rem mysql container (container localhost = drill instance). Password travels via
rem MYSQL_PWD env var only. Machine-local ops wrapper, not a repo deliverable.
docker exec -i -e MYSQL_PWD=%V2_DRILL_MYSQL_PWD% feige-v2-mysql mysql %*
