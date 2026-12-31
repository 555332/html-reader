[CmdletBinding()]
param(
    [string]$Gradle,
    [string]$Jdk = $env:JAVA_HOME,
    [string]$InnoSetup,
    [string]$ChineseTranslation,
    [switch]$SkipGradle,
    [switch]$AppImageOnly
)

$ErrorActionPreference = 'Stop'
if (-not $IsWindows -and $env:OS -ne 'Windows_NT') { throw 'Run this script on Windows x64.' }
if ([System.Runtime.InteropServices.RuntimeInformation]::OSArchitecture -ne 'X64') {
    throw 'A Windows x64 build host is required.'
}

$projectDir = Split-Path -Parent $PSScriptRoot
$versionLine = Select-String -LiteralPath (Join-Path $PSScriptRoot 'build.gradle.kts') -Pattern '^version = "([0-9.]+)"$'
if (-not $versionLine) { throw 'Unable to read the desktop version.' }
$version = $versionLine.Matches[0].Groups[1].Value
$name = "JingYue-$version-x64"
$outputDir = Join-Path $projectDir 'build\dist'
New-Item -ItemType Directory -Path $outputDir -Force | Out-Null

if ($Jdk) {
    $jpackage = Join-Path $Jdk 'bin\jpackage.exe'
} else {
    $jpackage = (Get-Command jpackage.exe -ErrorAction Stop).Source
}
if (-not (Test-Path -LiteralPath $jpackage -PathType Leaf)) { throw 'Set -Jdk to an x64 JDK home with jpackage.' }

if (-not $AppImageOnly) {
    if (-not $InnoSetup) {
        $InnoSetup = (Get-Command ISCC.exe -ErrorAction SilentlyContinue).Source
    }
    if (-not $InnoSetup) {
        $InnoSetup = @($env:LOCALAPPDATA, ${env:ProgramFiles(x86)}, $env:ProgramFiles) |
            Where-Object { $_ } |
            ForEach-Object { Join-Path $_ 'Programs\Inno Setup 6\ISCC.exe'; Join-Path $_ 'Inno Setup 6\ISCC.exe' } |
            Where-Object { Test-Path -LiteralPath $_ -PathType Leaf } |
            Select-Object -First 1
    }
    if (-not $InnoSetup -or -not (Test-Path -LiteralPath $InnoSetup -PathType Leaf)) {
        throw 'Set -InnoSetup to ISCC.exe from Inno Setup 6.3 or newer.'
    }
    if ($ChineseTranslation) { $ChineseTranslation = (Resolve-Path -LiteralPath $ChineseTranslation).Path }
}

if (-not $SkipGradle) {
    if (-not $Gradle) {
        $wrapper = Join-Path $projectDir 'gradlew.bat'
        if (Test-Path -LiteralPath $wrapper -PathType Leaf) { $Gradle = $wrapper }
        else { $Gradle = (Get-Command gradle.bat -ErrorAction Stop).Source }
    }
    & $Gradle -p $projectDir ':desktop:installDist' '-Pandroid.overridePathCheck=true' --console=plain
    if ($LASTEXITCODE -ne 0) { throw "Gradle failed with exit code $LASTEXITCODE." }
}

$libDir = Join-Path $PSScriptRoot 'build\install\JingYue\lib'
$mainJar = "desktop-$version.jar"
if (-not (Test-Path -LiteralPath (Join-Path $libDir $mainJar) -PathType Leaf)) {
    throw 'The desktop distribution is missing. Run :desktop:installDist first.'
}

$stageDir = Join-Path $PSScriptRoot ('build\package-' + [Guid]::NewGuid().ToString('N'))
New-Item -ItemType Directory -Path $stageDir | Out-Null
try {
    & $jpackage --type app-image --name JingYue --app-version $version `
        --dest $stageDir --input $libDir --main-jar $mainJar `
        --main-class com.local.htmlreader.desktop.MainKt `
        --icon (Join-Path $PSScriptRoot 'jingyue.ico') `
        --java-options '-Dfile.encoding=UTF-8' `
        --add-modules 'java.desktop,java.logging,java.management,java.naming,java.net.http,java.prefs,java.scripting,java.sql,java.xml,jdk.crypto.ec,jdk.jsobject,jdk.unsupported,jdk.unsupported.desktop,jdk.xml.dom,jdk.zipfs'
    if ($LASTEXITCODE -ne 0) { throw "jpackage failed with exit code $LASTEXITCODE." }

    $image = Join-Path $stageDir 'JingYue'
    if ($AppImageOnly) {
        $publishedImage = Join-Path $outputDir "$name-image"
        if (Test-Path -LiteralPath $publishedImage) {
            throw "Move the existing application image before rebuilding it: $publishedImage"
        }
        Move-Item -LiteralPath $image -Destination $publishedImage
        Write-Output (Join-Path $publishedImage 'JingYue.exe')
    } else {
        $compilerArgs = @("/DAppVersion=$version", "/DImageDir=$image", "/DOutputDir=$stageDir")
        if ($ChineseTranslation) { $compilerArgs += "/DChineseTranslation=$ChineseTranslation" }
        & $InnoSetup @compilerArgs (Join-Path $PSScriptRoot 'installer.iss')
        if ($LASTEXITCODE -ne 0) { throw "Inno Setup failed with exit code $LASTEXITCODE." }
        $installer = Join-Path $outputDir "$name.exe"
        Move-Item -LiteralPath (Join-Path $stageDir "$name.exe") -Destination $installer -Force
        Write-Output $installer
    }
} finally {
    $stageRoot = (Resolve-Path -LiteralPath (Join-Path $PSScriptRoot 'build')).Path + '\'
    $resolvedStage = (Resolve-Path -LiteralPath $stageDir).Path
    if ($resolvedStage.StartsWith($stageRoot, [StringComparison]::OrdinalIgnoreCase) -and
        (Split-Path -Leaf $resolvedStage) -match '^package-[0-9a-f]{32}$') {
        Remove-Item -LiteralPath $resolvedStage -Recurse -Force
    }
}
