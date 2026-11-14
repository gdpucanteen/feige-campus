$ErrorActionPreference = 'Stop'
$root = 'C:\Users\Admin\Desktop\feige-campus'
function GetLines([string]$p) { try { $raw = [IO.File]::ReadAllText($p) } catch { return -1 }; if ([string]::IsNullOrEmpty($raw)) { return 0 }; return ($raw -split "`n").Count }
$db = "$root\server-v2\feige-infrastructure\src\main\java\com\feige\v2\infrastructure\db"
Get-ChildItem -LiteralPath $db -Directory -Force | ForEach-Object {
  $f = Get-ChildItem -LiteralPath $_.FullName -Recurse -File -Force | Where-Object { $_.Extension -eq '.java' }
  $l = 0; foreach ($x in $f) { $l += (GetLines $x.FullName) }
  Write-Output ('db/{0}`t{1}f`t{2}l' -f $_.Name, $f.Count, $l)
}
$rf = Get-ChildItem -LiteralPath $db -File -Force | Where-Object { $_.Extension -eq '.java' }
$rl = 0; foreach ($x in $rf) { $rl += (GetLines $x.FullName) }
Write-Output ('db(root)`t{0}f`t{1}l' -f $rf.Count, $rl)
Write-Output '=== infra test subdirs ==='
$t = "$root\server-v2\feige-infrastructure\src\test"
Get-ChildItem -LiteralPath $t -Directory -Force | ForEach-Object {
  $f = Get-ChildItem -LiteralPath $_.FullName -Recurse -File -Force
  $l = 0; foreach ($x in $f) { $l += (GetLines $x.FullName) }
  Write-Output ('test/{0}`t{1}f`t{2}l' -f $_.Name, $f.Count, $l)
}
Write-Output '=== web main subdirs ==='
$w = "$root\server-v2\feige-web\src\main\java\com\feige\v2\web"
Get-ChildItem -LiteralPath $w -Directory -Force | ForEach-Object {
  $f = Get-ChildItem -LiteralPath $_.FullName -Recurse -File -Force | Where-Object { $_.Extension -eq '.java' }
  $l = 0; foreach ($x in $f) { $l += (GetLines $x.FullName) }
  Write-Output ('web/{0}`t{1}f`t{2}l' -f $_.Name, $f.Count, $l)
}
