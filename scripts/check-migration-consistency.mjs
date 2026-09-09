import fs from 'node:fs'
import path from 'node:path'

const root = process.cwd()
const migrationDir = path.join(root, 'server', 'feige-web', 'src', 'main', 'resources', 'db', 'migration')
const rollbackDir = path.join(migrationDir, 'rollback')

function fail(message) {
  console.error(`Migration consistency check failed: ${message}`)
  process.exitCode = 1
}

if (!fs.existsSync(migrationDir)) {
  fail(`migration directory does not exist: ${migrationDir}`)
} else {
  const migrationFiles = fs.readdirSync(migrationDir)
    .filter((name) => /^V\d+__.+\.sql$/i.test(name))
  const versions = migrationFiles.map((name) => Number(name.match(/^V(\d+)/i)[1]))
  const uniqueVersions = new Set(versions)

  if (uniqueVersions.size !== versions.length) {
    fail('duplicate Flyway migration version detected')
  }

  const maxVersion = Math.max(...versions)
  const missing = []
  for (let version = 1; version <= maxVersion; version += 1) {
    if (!uniqueVersions.has(version)) missing.push(version)
  }
  if (missing.length > 0) {
    fail(`missing migration versions: ${missing.join(', ')}`)
  }

  const baseline = fs.readFileSync(path.join(migrationDir, 'V1__baseline.sql'), 'utf8')
  const payRecord = fs.readFileSync(path.join(root, 'server', 'feige-service', 'src', 'main', 'java', 'com', 'feige', 'service', 'domain', 'payment', 'entity', 'PayRecord.java'), 'utf8')
  const transferMigration = fs.readFileSync(path.join(migrationDir, 'V28__pay_record_transfer_batch_scope.sql'), 'utf8')
  const sevenDayMigrationPath = path.join(migrationDir, 'V31__seven_day_matching_schema.sql')

  if (!baseline.includes('bbs_pay_record')) fail('baseline does not define bbs_pay_record')
  if (!payRecord.includes('@TableField("transferBatchNum")')) fail('PayRecord is missing transferBatchNum mapping')
  if (!transferMigration.includes('transferBatchNum')) fail('V28 does not add transferBatchNum')
  if (fs.existsSync(sevenDayMigrationPath)) {
    const sevenDayMigration = fs.readFileSync(sevenDayMigrationPath, 'utf8')
    for (const table of ['bbs_seven_day_person', 'bbs_seven_day_square']) {
      if (!sevenDayMigration.includes(`CREATE TABLE IF NOT EXISTS \`${table}\``)) {
        fail(`V31 does not create ${table}`)
      }
    }
    for (const column of ['boy_user_id', 'girl_user_id', 'batch_num']) {
      // V38 前置修复历史语法: MySQL 8.4 不支持 `ADD COLUMN IF NOT EXISTS`（MariaDB 语法），
      // V31 已原地改写为 information_schema 探测 + PREPARE/EXECUTE 幂等风格，
      // 故此处匹配守卫内动态 SQL 的 `ADD COLUMN \`<col>\`` 形态
      if (!sevenDayMigration.includes(`ADD COLUMN \`${column}\``)) {
        fail(`V31 does not add seven-day couple column ${column}`)
      }
    }
  }

  const rollbackFiles = fs.existsSync(rollbackDir) ? fs.readdirSync(rollbackDir) : []
  const rollbackVersions = new Set(
    rollbackFiles
      .map((name) => name.match(/^U(\d+)__/i)?.[1])
      .filter(Boolean)
      .map(Number),
  )
  if (!rollbackVersions.has(maxVersion)) {
    fail(`latest migration V${maxVersion} has no rollback script`)
  }

  if (process.exitCode !== 1) {
    console.log(`Migration consistency check passed: ${migrationFiles.length} migrations, latest V${maxVersion}`)
  }
}
