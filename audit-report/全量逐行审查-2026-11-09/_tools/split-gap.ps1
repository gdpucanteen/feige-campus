$ErrorActionPreference='Stop'
$base='C:\Users\Admin\Desktop\feige-campus\audit-report\全量逐行审查-2026-11-09'
$inv=Join-Path $base '_inventory'
$r=Import-Csv -LiteralPath (Join-Path $base '_tools\未逐行读完清单.csv') -Encoding utf8
$target=15000
# group by module family order
$order=@('infrastructure','web','mini','bootstrap','admin','other')
function Fam($m){
  if($m -like '*infra*'){return 'infrastructure'}
  if($m -like '*web*'){return 'web'}
  if($m -like '*mini*'){return 'mini'}
  if($m -like '*bootstrap*'){return 'bootstrap'}
  if($m -like '*admin*'){return 'admin'}
  return 'other'
}
$rows=@()
foreach($x in $r){
  $gap=0; try{$gap=[int]$x.gap_lines}catch{$gap=0}
  if($gap -le 0){ continue }
  $start=0; try{$start=[int]$x.read_to_line}catch{$start=0}
  $rows += [pscustomobject]@{fam=(Fam $x.module);module=$x.module;file=($x.file -replace '\\','/');lines=$gap;start=$start;total=$x.inventory_lines}
}
Get-ChildItem -LiteralPath $inv -Filter 'GAPq*.txt' -File -ErrorAction SilentlyContinue | Remove-Item -Force
$idx=0
foreach($fam in $order){
  $set=$rows | Where-Object {$_.fam -eq $fam} | Sort-Object module,file
  if(-not $set){ continue }
  $b=1;$curL=0
  foreach($x in $set){
    if($curL -gt 0 -and ($curL + $x.lines) -gt $target){
      $idx++; $name=('GAPq{0}' -f $idx)
      [IO.File]::WriteAllLines((Join-Path $inv ($name+'.txt')),$cur,(New-Object Text.UTF8Encoding $false))
      '{0}|fam={1}|{2} files|{3} lines' -f $name,$fam,$cur.Count,$curL
      $cur=@();$curL=0
    }
    $cur += ('{0}|{1}|{2}|{3}|{4}' -f 'GAP',$x.module,$x.file,$x.lines,$x.start)
    $curL += $x.lines
  }
  if($cur.Count -gt 0){
    $idx++; $name=('GAPq{0}' -f $idx)
    [IO.File]::WriteAllLines((Join-Path $inv ($name+'.txt')),$cur,(New-Object Text.UTF8Encoding $false))
    '{0}|fam={1}|{2} files|{3} lines' -f $name,$fam,$cur.Count,$curL
  }
}
