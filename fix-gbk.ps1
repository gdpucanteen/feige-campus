$p = 'C:\Users\Admin\Desktop\feige-campus\server\feige-service\src\test\java\com\feige\service\FinalUncoveredServicesTest.java'
$bytes = [System.IO.File]::ReadAllBytes($p)
# Try GBK -> UTF-8
$gbk = [System.Text.Encoding]::GetEncoding('GBK')
$content = $gbk.GetString($bytes)
$utf8NoBom = New-Object System.Text.UTF8Encoding $false
[System.IO.File]::WriteAllText($p, $content, $utf8NoBom)
Write-Host 'Done - converted from GBK to UTF-8'
