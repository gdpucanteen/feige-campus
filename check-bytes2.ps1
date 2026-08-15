$bytes = [System.IO.File]::ReadAllBytes('C:\Users\Admin\Desktop\feige-campus\server\feige-service\src\test\java\com\feige\service\FinalUncoveredServicesTest.java')
Write-Host ("File size: " + $bytes.Length)
Write-Host "First 5 bytes:"
($bytes[0..4] | ForEach-Object { $_.ToString('X2') }) -join ' '
# Find non-ASCII bytes around line 713 (byte offset ~20000)
Write-Host "Bytes around offset 20000-20050:"
($bytes[19990..20040] | ForEach-Object { $_.ToString('X2') }) -join ' '
