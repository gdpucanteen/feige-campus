$f = "C:\Users\Admin\Desktop\feige-campus\server\feige-service\src\test\java\com\feige\service\ServiceGapBatch9Test.java"
$txt = [System.IO.File]::ReadAllText($f, (New-Object System.Text.UTF8Encoding($false)))
$old = "com.feige.service.domain.user.entity.SensitiveWord.class"
$new = "com.feige.service.domain.content.entity.SensitiveWord.class"
if ($txt.Contains($old)) { $txt = $txt.Replace($old, $new); [System.IO.File]::WriteAllText($f, $txt, (New-Object System.Text.UTF8Encoding($false))); Write-Output "OK" } else { Write-Output "MISS" }
