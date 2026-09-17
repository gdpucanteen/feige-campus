$f = "C:\Users\Admin\Desktop\feige-campus\server\feige-service\src\test\java\com\feige\service\ServiceGapBatch9Test.java"
$txt = [System.IO.File]::ReadAllText($f)
$nl = "`r`n"
$old = "        assertNull(m.invoke(svc, (Object) null, `"title`"));" + $nl +
       "        assertNull(m.invoke(svc, `"正常描述`", (Object) null));" + $nl +
       "        String warning = (String) m.invoke(svc, `"正常描述`", `"加微信交易`");"
$new = "        assertNull(m.invoke(svc, (Object) null));" + $nl +
       "        assertNull(m.invoke(svc, `"正常描述`"));" + $nl +
       "        String warning = (String) m.invoke(svc, `"加微信交易`");"
if ($txt.Contains($old)) {
    $txt = $txt.Replace($old, $new)
    [System.IO.File]::WriteAllText($f, $txt, (New-Object System.Text.UTF8Encoding($false)))
    Write-Output "OK"
} else {
    Write-Output "MISS"
}
