param(
    [string]$Toolchain = "",
    [string]$MinGWBin = "",
    [string]$WorkDir = "",
    [switch]$SkipCopy
)

# Construeix outpace.exe per a Windows x64 amb els pedaços d'ASLTV:
#   1. docs/engine/asltv-1.5.3.patch        (#626/#629/#634/#635)
#   2. desktop/patches/asltv-catalog-proxy-base.patch (base OUTPACE_CATALOG_PROXY)
#   3. docs/engine/asltv-1.6.0.patch        (proxy de control selectiu + rutes dinàmiques)
#
# Requisits: Rust 1.100.1 i un linker:
#   - Toolchain MSVC amb Visual Studio C++ Build Tools (link.exe al PATH), o
#   - Toolchain GNU + MinGW-w64 (dlltool.exe/as.exe al PATH, o passa -MinGWBin).
# Exemple amb MinGW-w64 (winlibs):
#   .\build-outpace-windows.ps1 -Toolchain 1.100.1-x86_64-pc-windows-gnu -MinGWBin C:\mingw64\bin
#
# Per defecte copia el binari resultant a desktop\runtime\bin\outpace.exe.

$ErrorActionPreference = "Stop"
$scriptsDir = $PSScriptRoot
$desktopDir = Split-Path -Parent $scriptsDir
$repoRoot = Split-Path -Parent $desktopDir
$patch153 = Join-Path $repoRoot "docs\engine\asltv-1.5.3.patch"
$patchBase = Join-Path $desktopDir "patches\asltv-catalog-proxy-base.patch"
$patch160 = Join-Path $repoRoot "docs\engine\asltv-1.6.0.patch"
$patchNoJemalloc = Join-Path $desktopDir "patches\outpace-windows-no-jemalloc.patch"
$ref = "6d0b8b982a6c7ecd9740d6f50d76f4797bb57c80"

foreach ($p in @($patch153, $patchBase, $patch160, $patchNoJemalloc)) {
    if (-not (Test-Path $p)) { throw "No s'ha trobat el pedaç: $p" }
}

if ([string]::IsNullOrWhiteSpace($WorkDir)) {
    $WorkDir = Join-Path $env:TEMP "asltv-outpace-win-build"
}
if (-not (Test-Path (Join-Path $WorkDir ".git"))) {
    New-Item -ItemType Directory -Force -Path $WorkDir | Out-Null
    Push-Location $WorkDir
    try {
        git init -q
        git remote add origin https://github.com/outpace-stream/outpace-engine.git 2>$null
        if ($LASTEXITCODE -ne 0) { git remote set-url origin https://github.com/outpace-stream/outpace-engine.git }
        git fetch --depth 1 origin $ref
        if ($LASTEXITCODE -ne 0) { throw "No s'ha pogut descarregar el commit $ref d'Outpace" }
        git checkout -q FETCH_HEAD
        git apply $patch153
        if ($LASTEXITCODE -ne 0) { throw "No s'ha pogut aplicar asltv-1.5.3.patch" }
        git apply $patchBase
        if ($LASTEXITCODE -ne 0) { throw "No s'ha pogut aplicar asltv-catalog-proxy-base.patch" }
        git apply $patch160
        if ($LASTEXITCODE -ne 0) { throw "No s'ha pogut aplicar asltv-1.6.0.patch" }
        git apply $patchNoJemalloc
        if ($LASTEXITCODE -ne 0) { throw "No s'ha pogut aplicar outpace-windows-no-jemalloc.patch" }
    } finally {
        Pop-Location
    }
} else {
    Write-Host "Reutilitzant el directori de treball existent: $WorkDir"
}

if ($MinGWBin -ne "") {
    if (-not (Test-Path (Join-Path $MinGWBin "dlltool.exe"))) {
        throw "No s'ha trobat dlltool.exe a $MinGWBin"
    }
    $env:PATH = "$MinGWBin;$env:PATH"
}
if ($Toolchain -like "*windows-gnu*") {
    if ($null -eq (Get-Command dlltool.exe -ErrorAction SilentlyContinue)) {
        throw "La toolchain GNU necessita MinGW-w64 al PATH (dlltool.exe/as.exe). Passa -MinGWBin <carpeta\bin> o fes servir la toolchain MSVC amb Visual Studio C++."
    }
}

$cargoArgs = @()
if ($Toolchain -ne "") { $cargoArgs += "+$Toolchain" }
$cargoArgs += @("build", "--release", "--locked", "-p", "ace-engine", "--bin", "outpace")

Push-Location $WorkDir
try {
    Write-Host ("Executant: cargo " + ($cargoArgs -join " "))
    & cargo @cargoArgs
    if ($LASTEXITCODE -ne 0) {
        throw "cargo build ha fallat. Comprova que el linker de la toolchain ($Toolchain) estigui disponible."
    }
} finally {
    Pop-Location
}

$built = Join-Path $WorkDir "target\release\outpace.exe"
if (-not (Test-Path $built)) { throw "No s'ha generat $built" }
$hash = (Get-FileHash $built -Algorithm SHA256).Hash
Write-Host "outpace.exe construït: $built"
Write-Host "SHA-256: $hash"

if (-not $SkipCopy) {
    $destDir = Join-Path $desktopDir "runtime\bin"
    New-Item -ItemType Directory -Force -Path $destDir | Out-Null
    Copy-Item $built (Join-Path $destDir "outpace.exe") -Force
    Write-Host "Copiat a $(Join-Path $destDir 'outpace.exe')"
}
