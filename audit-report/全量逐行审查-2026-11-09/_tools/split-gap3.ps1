$ErrorActionPreference='Stop'
$base='C:\Users\Admin\Desktop\feige-campus\audit-report\全量逐行审查-2026-11-09'
$inv=Join-Path $base '_inventory'
$parts=Join-Path $base 'parts'
$r=Import-Csv -LiteralPath (Join-Path $base '_tools\未逐行读完清单.csv') -Encoding utf8

$done=@{}
Get-ChildItem -LiteralPath $parts -Filter 'GAP*-ledger.csv' -File -ErrorAction SilentlyContinue | ForEach-Object {
  try{ $rows=Import-Csv -LiteralPath $_.FullName -Encoding utf8 } catch { return }
  if($rows.Count -eq 0){ return }
  $cols=$rows[0].PSObject.Properties.Name
  if(-not ($cols -contains 'file')){ return }
  foreach($x in $rows){ $done[($x.file -replace '\\','/')]=$true }
}
# 正在跑的 B23/B24 清单也算已分配
foreach($n in @('GAPB23','GAPB24')){
  $p=Join-Path $inv ($n+'.txt')
  if(Test-Path -LiteralPath $p){
    foreach($l in [IO.File]::ReadAllLines($p)){
      if([string]::IsNullOrWhiteSpace($l)){continue}
      $done[(($l -split '\|')[2] -replace '\\','/')]=$true
    }
  }
}
'excluded: ' + $done.Count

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
'real-gap: ' + $rows.Count + ' files ' + (($rows|Measure-Object -Property lines -Sum).Sum) + ' lines'

$maxFiles=45;$maxLines=12000
$rows=$rows | Sort-Object module,file
Get-ChildItem -LiteralPath $inv -Filter 'GAPC*.txt' -File -ErrorAction SilentlyContinue | Remove-Item -Force
$idx=0;$cur=@();$curL=0;$curN=0
foreach($x in $rows){
  if($curN -gt 0 -and (($curN+1) -gt $maxFiles -or ($curL+$x.lines) -gt $maxLines)){
    $idx++;$name=('GAPC{0}' -f $idx)
    [IO.File]::WriteAllLines((Join-Path $inv ($name+'.txt')),$cur,(New-Object Text.UTF8Encoding $false))
    '{0}|{1}f|{2}l' -f $name,$curN,$curL
    $cur=@();$curL=0;$curN=0
  }
  $cur += ('GAP|{0}|{1}|{2}|{3}' -f $x.module,$x.file,$x.lines,$x.start)
  $curL += $x.lines;$curN++
}
if($curN -gt 0){
  $idx++;$name=('GAPC{0}' -f $idx)
  [IO.File]::WriteAllLines((Join-Path $inv ($name+'.txt')),$cur,(New-Object Text.UTF8Encoding $false))
  '{0}|{1}f|{2}l' -f $name,$curN,$curL
}
