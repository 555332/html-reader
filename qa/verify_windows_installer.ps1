param(
    [Parameter(Mandatory = $true, Position = 0)]
    [string]$Installer
)

$ErrorActionPreference = 'Stop'
$file = Get-Item -LiteralPath $Installer
if ($file.PSIsContainer -or $file.Name -cne 'JingYue-2.1.2-x64.exe') {
    throw 'Expected a Windows installer named JingYue-2.1.2-x64.exe.'
}

$reader = [System.IO.BinaryReader]::new($file.OpenRead())
try {
    if ($reader.ReadUInt16() -ne 0x5A4D) { throw 'Missing Windows executable signature.' }
    $reader.BaseStream.Position = 0x3C
    $reader.BaseStream.Position = $reader.ReadUInt32()
    if ($reader.ReadUInt32() -ne 0x4550) { throw 'Missing Windows executable header.' }
} finally {
    $reader.Dispose()
}

$version = $file.VersionInfo
if ($version.ProductMajorPart -ne 2 -or $version.ProductMinorPart -ne 1 -or $version.ProductBuildPart -ne 2 -or $version.ProductPrivatePart -ne 0) {
    throw "Expected installer product version 2.1.2, found $($version.ProductVersion)."
}
$digest = (Get-FileHash -LiteralPath $file.FullName -Algorithm SHA256).Hash.ToLowerInvariant()
Set-Content -LiteralPath ($file.FullName + '.sha256') -Value "$digest  $($file.Name)" -Encoding ascii
Write-Output "$($file.Name) $($file.Length) bytes, product version $($version.ProductVersion)"
Write-Output "Installer SHA-256: $digest"
