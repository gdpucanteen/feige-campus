$f = "C:\Users\Admin\Desktop\feige-campus\server\feige-service\src\test\java\com\feige\service\ServiceGapBatch9Test.java"
$raw = [System.IO.File]::ReadAllLines($f, (New-Object System.Text.UTF8Encoding($false)))
$start = -1
for ($i = 0; $i -lt $raw.Length; $i++) {
    if ($raw[$i] -match 'void secondhand_validateStatusTransition_moreCases\(\) throws Exception \{') { $start = $i; break }
}
if ($start -lt 0) { Write-Output "MISS"; exit 1 }
$end = $start + 1
while ($end -lt $raw.Length) {
    if ($raw[$end] -match '^    \}$') { break }
    $end++
}
if ($end -ge $raw.Length) { Write-Output "NO END"; exit 1 }
$body = @(
'        Method m = SecondhandServiceImpl.class.getDeclaredMethod("validateStatusTransition", int.class, int.class);',
'        m.setAccessible(true);',
'        m.invoke(svc, 0, 1);',
'        m.invoke(svc, 0, 3); // 0->3 legal',
'        m.invoke(svc, 1, 2); // 1->2 legal',
'        m.invoke(svc, 3, 0); // 3->0 legal',
'        InvocationTargetException ite = assertThrows(InvocationTargetException.class, () -> m.invoke(svc, 1, 3)); // 1->3 invalid',
'        assertTrue(ite.getCause() instanceof BusinessException);',
'        ite = assertThrows(InvocationTargetException.class, () -> m.invoke(svc, 2, 1)); // 2->1 invalid',
'        assertTrue(ite.getCause() instanceof BusinessException);',
'        ite = assertThrows(InvocationTargetException.class, () -> m.invoke(svc, 3, 1)); // 3->1 invalid',
'        assertTrue(ite.getCause() instanceof BusinessException);',
'        assertThrows(InvocationTargetException.class, () -> m.invoke(svc, 4, 1)); // invalid status code'
)
$out = New-Object System.Collections.Generic.List[string]
for ($i = 0; $i -lt $raw.Length; $i++) {
    if ($i -eq $start) {
        $out.Add($raw[$i])
        foreach ($b in $body) { $out.Add($b) }
        $out.Add('    }')
        $i = $end
    } else {
        $out.Add($raw[$i])
    }
}
[System.IO.File]::WriteAllLines($f, $out.ToArray(), (New-Object System.Text.UTF8Encoding($false)))
Write-Output "OK start=$start end=$end"
