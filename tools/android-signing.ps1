# PowerShell 7 on Windows. The persistent recovery file is encrypted for the current Windows user.
[CmdletBinding()]
param(
    [Parameter(Mandatory)][ValidateSet('Initialize','Sign','PublishSecrets','Fingerprint')][string]$Action,
    [string]$UnsignedApk,
    [string]$SignedApk,
    [string]$BuildTools = (Join-Path $env:ANDROID_HOME 'build-tools\35.0.0'),
    [string]$Gh = 'gh'
)
$ErrorActionPreference = 'Stop'
if (-not $IsWindows) { throw 'Windows DPAPI is required.' }
$folder = Join-Path ([Environment]::GetFolderPath('LocalApplicationData')) 'JingYue\Signing'
$vault = Join-Path $folder 'html-reader-release.dpapi'
$scope = [Security.Cryptography.DataProtectionScope]::CurrentUser
$repo = '555332/html-reader'
function Assert-SigningCommand {
    if ($LASTEXITCODE -ne 0) { throw "Signing command failed ($LASTEXITCODE)." }
}
function Read-SigningBackup {
    $bytes = [Security.Cryptography.ProtectedData]::Unprotect([IO.File]::ReadAllBytes($vault), $null, $scope)
    try { return [Text.Encoding]::UTF8.GetString($bytes) | ConvertFrom-Json }
    finally { [Array]::Clear($bytes, 0, $bytes.Length) }
}
if ($Action -eq 'Initialize' -and !(Test-Path -LiteralPath $vault)) {
    New-Item -ItemType Directory -Path $folder -Force | Out-Null
    $temporary = Join-Path $folder ([guid]::NewGuid().ToString('N') + '.p12')
    try {
        $env:JY_STORE_PASS = [Convert]::ToBase64String([Security.Cryptography.RandomNumberGenerator]::GetBytes(36))
        $alias = 'jingyue-release'
        & keytool -genkeypair -alias $alias -keyalg RSA -keysize 4096 -sigalg SHA256withRSA -storetype PKCS12 `
            -keystore $temporary -storepass:env JY_STORE_PASS -keypass:env JY_STORE_PASS -validity 14600 `
            -dname 'CN=JingYue Android Release, O=JingYue' -noprompt
        Assert-SigningCommand
        $cert = [Security.Cryptography.X509Certificates.X509Certificate2]::new($temporary, $env:JY_STORE_PASS,
            [Security.Cryptography.X509Certificates.X509KeyStorageFlags]::EphemeralKeySet)
        $backup = @{
            store = [Convert]::ToBase64String([IO.File]::ReadAllBytes($temporary))
            password = $env:JY_STORE_PASS
            alias = $alias
            sha256 = $cert.GetCertHashString([Security.Cryptography.HashAlgorithmName]::SHA256)
        } | ConvertTo-Json -Compress
        $protected = [Security.Cryptography.ProtectedData]::Protect([Text.Encoding]::UTF8.GetBytes($backup), $null, $scope)
        $output = [IO.File]::Open($vault, [IO.FileMode]::CreateNew)
        try { $output.Write($protected, 0, $protected.Length) } finally { $output.Dispose() }
        if ((Read-SigningBackup).sha256 -ne $cert.GetCertHashString('SHA256')) { throw 'Backup verification failed.' }
    } finally {
        $env:JY_STORE_PASS = $null
        if (Test-Path -LiteralPath $temporary) { Remove-Item -LiteralPath $temporary -Force }
    }
}
$identity = Read-SigningBackup
Write-Host "SHA-256 $($identity.sha256)"
if ($Action -eq 'Sign') {
    if (!$UnsignedApk -or !$SignedApk -or ([IO.Path]::GetFullPath($UnsignedApk) -eq [IO.Path]::GetFullPath($SignedApk))) {
        throw 'Specify distinct input and output APKs.'
    }
    $temporary = Join-Path $folder ([guid]::NewGuid().ToString('N') + '.p12')
    try {
        [IO.File]::WriteAllBytes($temporary, [Convert]::FromBase64String($identity.store))
        $env:JY_STORE_PASS = $identity.password
        $signer = Join-Path $BuildTools 'apksigner.bat'
        & $signer sign --ks $temporary --ks-key-alias $identity.alias --ks-pass env:JY_STORE_PASS `
            --key-pass env:JY_STORE_PASS --out $SignedApk $UnsignedApk
        Assert-SigningCommand
        $report = & $signer verify --verbose --print-certs $SignedApk
        Assert-SigningCommand
        if (!($report -match ("^Signer #1 certificate SHA-256 digest: " + $identity.sha256 + '$'))) {
            throw 'Unexpected signing certificate.'
        }
    } finally {
        $env:JY_STORE_PASS = $null
        if (Test-Path -LiteralPath $temporary) { Remove-Item -LiteralPath $temporary -Force }
    }
}
if ($Action -eq 'PublishSecrets') {
    $names = & $Gh secret list --repo $repo --json name --jq '.[].name'
    Assert-SigningCommand
    $values = @{
        ANDROID_KEYSTORE_BASE64 = $identity.store
        ANDROID_KEYSTORE_PASSWORD = $identity.password
        ANDROID_KEY_ALIAS = $identity.alias
        ANDROID_KEY_PASSWORD = $identity.password
    }
    $variables = & $Gh variable list --repo $repo --json name,value | ConvertFrom-Json
    Assert-SigningCommand
    $pinned = ($variables | Where-Object name -eq 'ANDROID_CERT_SHA256').value
    if (($pinned -and $pinned -ne $identity.sha256) -or (!$pinned -and ($names | Where-Object { $values.ContainsKey($_) }))) {
        throw 'Existing signing configuration has an unknown identity. No secrets were changed.'
    }
    & $Gh variable set ANDROID_CERT_SHA256 --repo $repo --body $identity.sha256
    Assert-SigningCommand
    foreach ($key in $values.Keys) {
        if ($names -contains $key) { continue }
        $values[$key] | & $Gh secret set $key --repo $repo
        Assert-SigningCommand
    }
    $configured = & $Gh secret list --repo $repo --json name --jq '.[].name'
    Assert-SigningCommand
    foreach ($key in $values.Keys) { if ($configured -notcontains $key) { throw "Missing $key" } }
    Write-Host 'Verified four signing secret names.'
}
