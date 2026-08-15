$p = 'C:\Users\Admin\Desktop\feige-campus\server\feige-service\src\test\java\com\feige\service'
Get-ChildItem $p -Filter '*.java' | ForEach-Object {
  $c = Get-Content $_.FullName -Raw -Encoding Default
  [System.IO.File]::WriteAllText($_.FullName, $c, [System.Text.Encoding]::UTF8)
}
Write-Host 'Done'
