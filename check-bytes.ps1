$bytes = [System.IO.File]::ReadAllBytes('C:\Users\Admin\Desktop\feige-campus\server\feige-service\src\test\java\com\feige\service\AIContentModerationServiceUnitTest.java')
Write-Host ("File size: " + $bytes.Length)
Write-Host "First 10 bytes:"
($bytes[0..9] | ForEach-Object { $_.ToString('X2') }) -join ' '
Write-Host "Bytes around position 1500 (line 78):"
($bytes[1490..1530] | ForEach-Object { $_.ToString('X2') }) -join ' '
Write-Host "Content as UTF8:"
[System.Text.Encoding]::UTF8.GetString($bytes[1480..1540])
