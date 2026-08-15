$p = 'C:\Users\Admin\Desktop\feige-campus\server\feige-service\src\test\java\com\feige\service'
$utf8NoBom = New-Object System.Text.UTF8Encoding $false
Get-ChildItem $p -Filter '*.java' | ForEach-Object {
  $c = Get-Content $_.FullName -Raw -Encoding UTF8
  [System.IO.File]::WriteAllText($_.FullName, $c, $utf8NoBom)
}
Write-Host 'Done - all files converted to UTF-8 no BOM'
