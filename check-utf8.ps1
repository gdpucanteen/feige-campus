$p = 'C:\Users\Admin\Desktop\feige-campus\server\feige-service\src\test\java\com\feige\service\FinalUncoveredServicesTest.java'
$bytes = [System.IO.File]::ReadAllBytes($p)
$content = [System.Text.Encoding]::UTF8.GetString($bytes)
$lines = $content -split "`r`n"
Write-Host "UTF-8 line 68: $($lines[67])"
Write-Host "UTF-8 line 69: $($lines[68])"
Write-Host "UTF-8 line 116: $($lines[115])"
Write-Host "UTF-8 line 532: $($lines[531])"
Write-Host "UTF-8 line 536: $($lines[535])"
# Check if there's a stray quote or backslash
$line68 = $lines[67]
$quoteCount = ($line68.ToCharArray() | Where-Object { $_ -eq '"' }).Count
Write-Host "Quote count in line 68: $quoteCount"
$line536 = $lines[535]
Write-Host "Line 536 content: $line536"
$quoteCount536 = ($line536.ToCharArray() | Where-Object { $_ -eq '"' }).Count
Write-Host "Quote count in line 536: $quoteCount536"
