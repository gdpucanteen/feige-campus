$f = "C:\Users\Admin\Desktop\feige-campus\server\feige-service\src\test\java\com\feige\service\ServiceGapBatch9Test.java"
$txt = [System.IO.File]::ReadAllText($f, (New-Object System.Text.UTF8Encoding($false)))
$nl = "`r`n"
$anchor = "import com.feige.service.domain.payment.service.PaymentService;"
$add = "import com.feige.service.domain.payment.service.PaymentCompensationService;" + $nl +
       "import com.feige.service.domain.payment.service.PaymentService;" + $nl +
       "import com.feige.service.domain.payment.service.WalletService;"
if ($txt.Contains($anchor)) {
    $txt = $txt.Replace($anchor, $add)
    [System.IO.File]::WriteAllText($f, $txt, (New-Object System.Text.UTF8Encoding($false)))
    Write-Output "OK"
} else { Write-Output "MISS" }
