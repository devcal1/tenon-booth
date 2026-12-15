# Builds Scooch Admin and puts it on the owner's phone over Wi-Fi (wireless debugging). Steps: README.md.
#   powershell -ExecutionPolicy Bypass -File apps\owner-android\install.ps1          every time
#   powershell -ExecutionPolicy Bypass -File apps\owner-android\install.ps1 -Pair    first time, to pair this PC
#   ... -Address 192.168.1.50:41234    if the phone isn't found by itself (the address on the Wireless debugging screen)
#   ... -Choose                        to switch to a different phone
param([switch]$Pair, [string]$Address, [switch]$Choose)
$ErrorActionPreference = 'Stop'
$adb = Join-Path $env:LOCALAPPDATA 'Android\Sdk\platform-tools\adb.exe'
# Outside the repo, which is public: the signing key, and which phone is the owner's.
$keep = if ($env:SCOOCH_HOME) { $env:SCOOCH_HOME } else { Join-Path $env:USERPROFILE '.scooch' }
$phoneFile = Join-Path $keep 'owner-phone.txt'
function Stop-With([string]$why) { Write-Host $why -ForegroundColor Red; exit 1 }
if (-not (Test-Path $adb)) { Stop-With "adb is missing: $adb" }
New-Item -ItemType Directory -Force $keep | Out-Null

if ($Pair) {
    Write-Host 'On the phone: Settings > Developer options > Wireless debugging > Pair device with pairing code.'
    $at = Read-Host 'IP address and port shown there (e.g. 192.168.1.50:37123)'
    $code = Read-Host 'Wi-Fi pairing code (6 digits)'
    $out = & $adb pair $at $code
    if ("$out" -notmatch 'Successfully paired') { Stop-With "Pairing failed: $out" }
    Write-Host 'Paired.'
}
if ($Address) { & $adb connect $Address | Out-Host }

# Every connected Android device, by its hardware serial, which never changes (the Wi-Fi port does).
function Get-Phones {
    foreach ($line in (& $adb devices | Select-Object -Skip 1)) {
        if ($line -notmatch '^(\S+)\s+device$') { continue }
        $id = $Matches[1]
        # Never the booth tablet, whatever was picked or saved.
        # (--user 0: Samsung's Secure Folder is a second user that adb may not read.)
        $system = "$(& $adb -s $id shell pm list packages --user 0)"
        if ($system -notmatch 'package:android\b' -or $system -match 'package:au\.tenon\.booth\b') { continue }
        [pscustomobject]@{
            Id = $id
            Serial = "$(& $adb -s $id shell getprop ro.serialno)".Trim()
            Name = "$(& $adb -s $id shell getprop ro.product.manufacturer) $(& $adb -s $id shell getprop ro.product.model)".Trim()
        }
    }
}

$want = if (-not $Choose -and (Test-Path $phoneFile)) { (Get-Content $phoneFile -TotalCount 1).Trim() }
$phones = @()
for ($try = 0; $try -lt 8; $try++) { # a paired phone takes a few seconds to show up by itself
    $phones = @(Get-Phones | Sort-Object Serial -Unique)
    if ($want) { $phones = @($phones | Where-Object { $_.Serial -eq $want }) }
    if ($phones) { break }
    Start-Sleep -Seconds 2
}
if (-not $phones) { Stop-With 'No phone found. Turn on Wireless debugging, with the phone on the same Wi-Fi as this PC. First time: add -Pair. If it still is not found: add -Address with the address on the Wireless debugging screen.' }
if ($want) { $phone = $phones[0] }
else {
    for ($i = 0; $i -lt $phones.Count; $i++) { Write-Host "  $($i + 1). $($phones[$i].Name) ($($phones[$i].Serial))" }
    $pick = Read-Host 'Which one is your phone? (number, or Enter to stop)'
    if ($pick -notmatch '^\d+$' -or [int]$pick -lt 1 -or [int]$pick -gt $phones.Count) { Stop-With 'Nothing installed.' }
    $phone = $phones[[int]$pick - 1]
    Set-Content $phoneFile $phone.Serial -Encoding ascii
}

# The signing key: made once. Losing it means uninstalling the app and signing in again.
$props = Join-Path $keep 'owner-signing.properties'
if (-not (Test-Path $props)) {
    $bytes = New-Object byte[] 24
    [Security.Cryptography.RandomNumberGenerator]::Create().GetBytes($bytes)
    $env:SCOOCH_KEY_PASS = ([BitConverter]::ToString($bytes) -replace '-', '').ToLower()
    $jks = Join-Path $keep 'owner.jks'
    & keytool -genkeypair -keystore $jks -alias owner -keyalg RSA -keysize 3072 -validity 10000 -dname 'CN=Scooch Admin' -storepass:env SCOOCH_KEY_PASS -keypass:env SCOOCH_KEY_PASS
    if ($LASTEXITCODE -ne 0) { Stop-With 'Could not make the signing key.' }
    Set-Content $props @("storeFile=$($jks -replace '\\', '/')", "password=$env:SCOOCH_KEY_PASS") -Encoding ascii
    Remove-Item Env:SCOOCH_KEY_PASS
    Write-Host "Made the signing key in $keep. Keep a copy somewhere safe, never in the repo."
}

Write-Host 'Building...'
Push-Location $PSScriptRoot
try { & .\gradlew.bat :app:assembleRelease -q; $built = $LASTEXITCODE } finally { Pop-Location }
if ($built -ne 0) { Stop-With 'The build failed.' }
$apk = Join-Path $PSScriptRoot 'app\build\outputs\apk\release\app-release.apk'
if (-not (Test-Path $apk)) { Stop-With 'The build made no signed app.' }

Write-Host "Installing on $($phone.Name)..."
& $adb -s $phone.Id install --user 0 -r $apk | Out-Host
if ($LASTEXITCODE -ne 0) { Stop-With 'The install failed.' }
& $adb -s $phone.Id shell am start -n au.tenon.owner/.MainActivity | Out-Null
Write-Host 'Done. Scooch Admin is open on your phone.' -ForegroundColor Green
