$ErrorActionPreference = 'Stop'
$root = Split-Path $PSScriptRoot
$out = Join-Path $root 'build/alpha7'
New-Item -ItemType Directory -Force $out | Out-Null
$exe = Join-Path $out 'DroidPort-v0.1.0-alpha.7-windows-x64.exe'
& "$env:WINDIR/Microsoft.NET/Framework64/v4.0.30319/csc.exe" /nologo /target:winexe /platform:x64 /codepage:65001 /optimize+ /out:$exe (Join-Path $PSScriptRoot "Viewer.cs")
if ($LASTEXITCODE) { throw 'Viewer build failed' }
if ([Diagnostics.FileVersionInfo]::GetVersionInfo($exe).ProductVersion -ne "0.1.0-alpha.7") { throw "Viewer version mismatch" }
$viewer = [Reflection.Assembly]::LoadFile($exe).GetType('Viewer')
foreach ($address in 'https://droidport.example.ts.net:8443','https://100.64.0.1:8443/') {
    if (!$viewer::Target($address)) { throw $address }
}
foreach ($address in 'https://100.128.0.1:8443','https://100.70.0.999:8443','https://a.ts.net:8443/?token=x','https://a.ts.net:8443 --test','http://a.ts.net:8443','https://user@a.ts.net:8443') {
    if ($viewer::Target($address)) { throw $address }
}
Get-FileHash $exe
