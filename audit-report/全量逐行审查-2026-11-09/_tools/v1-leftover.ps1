$ErrorActionPreference = 'Stop'
$root = 'C:\Users\Admin\Desktop\feige-campus'
$out  = Join-Path $root 'audit-report\全量逐行审查-2026-11-09\parts\V1仓库卫生-报告.md'

$v1paths = @('docker','k8s','scripts')
Write-Output '== V1 candidate dirs/files =='
$hits = @()
foreach ($p in @('docker','k8s')) {
  $full = Join-Path $root $p
  if (Test-Path -LiteralPath $full) {
    $files = Get-ChildItem -LiteralPath $full -Recurse -File -Force -ErrorAction SilentlyContinue
    Write-Output ("{0}: exists, {1} files" -f $p, $files.Count)
    foreach ($f in $files) { Write-Output ('   ' + $f.FullName.Substring($root.Length+1)) }
  } else { Write-Output ("{0}: NOT EXISTS" -f $p) }
}
foreach ($n in @('docker-compose.yml','docker-compose.prod.yml','docker-compose.staging.yml')) {
  $full = Join-Path $root $n
  Write-Output ("{0}: {1}" -f $n, (Test-Path -LiteralPath $full))
}
Get-ChildItem -LiteralPath (Join-Path $root 'scripts') -File -Force | Where-Object { $_.Name -like 'blue-green*' } | ForEach-Object { Write-Output ('scripts/' + $_.Name) }
Write-Output '== git tracked? =='
foreach ($p in @('docker','k8s')) { Write-Output ("git ls-files {0} count: {1}" -f $p, (git -C $root ls-files $p | Measure-Object -Line).Lines) }
foreach ($n in @('docker-compose.yml')) { Write-Output ("git ls-files {0}: {1}" -f $n, (git -C $root ls-files $n)) }
