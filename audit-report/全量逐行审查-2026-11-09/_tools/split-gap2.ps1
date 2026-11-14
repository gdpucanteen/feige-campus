$ErrorActionPreference='Stop'
$base='C:\Users\Admin\Desktop\feige-campus\audit-report\全量逐行审查-2026-11-09'
$inv=Join-Path $base '_inventory'
$parts=Join-Path $base 'parts'
$src=Join-Path $base '_tools\未逐行读完清单.csv'
$r=Import-Csv -LiteralPath $src -Encoding utf8

# 已由 GAP*ledger 覆盖的文件
$done=@{}
Get-ChildItem -LiteralPath $parts -Filter 'GAP*-ledger.csv' -File -ErrorAction SilentlyContinue | ForEach-Object {
  try{ $rows=Import-Csv -LiteralPath $_.FullName -Encoding utf8 } catch { return }
  if($rows.Count -eq 0){ return }
  $cols=$rows[0].PSObject.Properties.Name
  if(-not ($cols -contains 'file')){ return }
  foreach($x in $rows){ $done[($x.file -replace '\\','/')]=$true }
}
'done-excluded: ' + $done.Count

# 排除工具产物目录
$skipPat='(^|/)(\.mimosa|coverage|node_modules|dist|target|\.turbo)(/|$)'

$rows=@()
foreach($x in $r){
  $gap=0; try{$gap=[int]$x.gap_lines}catch{$gap=0}
  if($gap -le 0){ continue }
  $f=($x.file -replace '\\','/')
  if($f -match $skipPat){ continue }
  if($done.ContainsKey($f)){ continue }
  $start=0; try{$start=[int]$x.read_to_line}catch{$start=0}
  $rows += [pscustomobject]@{module=$x.module;file=$f;lines=$gap;start=$start}
}
'real-gap files: ' + $rows.Count + ' lines: ' + (($rows | Measure-Object -Property lines -Sum).Sum)

$maxFiles=45
$maxLines=12000
$rows=$rows | Sort-Object module,file
Get-ChildItem -LiteralPath $inv -Filter 'GAPB*.txt' -File -ErrorAction SilentlyContinue | Remove-Item -Force
$idx=0;$cur=@();$curL=0;$curN=0
foreach($x in $rows){
  if($curN -gt 0 -and (($curN+1) -gt $maxFiles -or ($curL+$x.lines) -gt $maxLines)){
    $idx++;$name=('GAPB{0}' -f $idx)
    [IO.File]::WriteAllLines((Join-Path $inv ($name+'.txt')),$cur,(New-Object Text.UTF8Encoding $false))
    '{0}|{1} files|{2} lines' -f $name,$curN,$curL
    $cur=@();$curL=0;$curN=0
  }
  $cur += ('GAP|{0}|{1}|{2}|{3}' -f $x.module,$x.file,$x.lines,$x.start)
  $curL += $x.lines; $curN++
}
if($curN -gt 0){
  $idx++;$name=('GAPB{0}' -f $idx)
  [IO.File]::WriteAllLines((Join-Path $inv ($name+'.txt')),$cur,(New-Object Text.UTF8Encoding $false))
  '{0}|{1} files|{2} lines' -f $name,$curN,$curL
}
