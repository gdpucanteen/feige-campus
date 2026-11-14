$ErrorActionPreference = 'Stop'
$root = 'C:\Users\Admin\Desktop\feige-campus'
$base = "$root\server-v2\feige-infrastructure\src\main\java\com\feige\v2\infrastructure"
function GetLines([string]$p) {
  try { $raw = [IO.File]::ReadAllText($p) } catch { return -1 }
  if ([string]::IsNullOrEmpty($raw)) { return 0 }
  return ($raw -split "`n").Count
}
Get-ChildItem -LiteralPath $base -Directory -Force | ForEach-Object {
  $f = Get-ChildItem -LiteralPath $_.FullName -Recurse -File -Force | Where-Object { $_.Extension -eq '.java' }
  $l = 0; foreach ($x in $f) { $l += (GetLines $x.FullName) }
  Write-Output ('{0}`t{1}f`t{2}l' -f $_.Name, $f.Count, $l)
}
$rf = Get-ChildItem -LiteralPath $base -File -Force | Where-Object { $_.Extension -eq '.java' }
$rl = 0; foreach ($x in $rf) { $rl += (GetLines $x.FullName) }
Write-Output ('(root)`t{0}f`t{1}l' -f $rf.Count, $rl)
Write-Output '=== mini-program src/v2 subtree ==='
$mb = "$root\apps\mini-program\src\v2"
Get-ChildItem -LiteralPath $mb -Directory -Force | ForEach-Object {
  $f = Get-ChildItem -LiteralPath $_.FullName -Recurse -File -Force | Where-Object { $_.Extension -in '.ts','.json','.scss','.css','.vue' }
  $l = 0; foreach ($x in $f) { $l += (GetLines $x.FullName) }
  Write-Output ('{0}`t{1}f`t{2}l' -f $_.Name, $f.Count, $l)
}
$mr = Get-ChildItem -LiteralPath $mb -File -Force | Where-Object { $_.Extension -in '.ts','.json','.scss','.css','.vue' }
$mrl = 0; foreach ($x in $mr) { $mrl += (GetLines $x.FullName) }
Write-Output ('(root)`t{0}f`t{1}l' -f $mr.Count, $mrl)
Write-Output '=== packages detail ==='
foreach ($d in @('api-contract','api-core','ui','i18n')) {
  Get-ChildItem -LiteralPath "$root\packages\$d" -Directory -Force | ForEach-Object {
    $f = Get-ChildItem -LiteralPath $_.FullName -Recurse -File -Force | Where-Object { $_.Extension -in '.ts','.json','.yaml','.yml' }
    $l = 0; foreach ($x in $f) { $l += (GetLines $x.FullName) }
    Write-Output ('  {0}/{1}`t{2}f`t{3}l' -f $d, $_.Name, $f.Count, $l)
  }
  $f = Get-ChildItem -LiteralPath "$root\packages\$d" -File -Force | Where-Object { $_.Extension -in '.ts','.json','.yaml','.yml' }
  $l = 0; foreach ($x in $f) { $l += (GetLines $x.FullName) }
  Write-Output ('  {0}(root)`t{1}f`t{2}l' -f $d, $f.Count, $l)
}
