param(
    [switch]$Force,
    [switch]$SkipVlc,
    [string]$OutpaceZip = ""
)

# Prepara els binaris de runtime per a ASLTV Windows (x64):
#   runtime/bin/outpace.exe    - Outpace Engine 1.4.0+fix634.3 amb els pedaços
#                                d'ASLTV (inclou OUTPACE_CATALOG_PROXY i rutes de
#                                control selectiu). S'agafa del prebuilt inclòs
#                                al repositori (desktop\prebuilt\windows-x64).
#   runtime/bin/wireproxy.exe  - wireproxy 1.1.3 (Windows amd64)
#   runtime/vlc/               - VLC portable 3.0.x (win64)
#
# L'usuari final no ha de fer res: els binaris queden dins l'instal·lador.
# Per reconstruir outpace.exe des del codi font: scripts\build-outpace-windows.ps1.

$ErrorActionPreference = "Stop"
$root = Split-Path -Parent $PSScriptRoot
$bin = Join-Path $root "runtime\bin"
$vlc = Join-Path $root "runtime\vlc"
New-Item -ItemType Directory -Force -Path $bin | Out-Null
$tmp = Join-Path $env:TEMP ("asltv-fetch-" + [guid]::NewGuid().ToString("N"))
New-Item -ItemType Directory -Force -Path $tmp | Out-Null

function Download([string]$url, [string]$dest) {
    Write-Host "Descarregant $url"
    $curl = Get-Command curl.exe -ErrorAction SilentlyContinue
    if ($null -ne $curl) {
        & curl.exe -L --fail --silent --show-error --retry 3 --retry-delay 2 -o $dest $url
        if ($LASTEXITCODE -ne 0) { throw "curl.exe ha fallat descarregant $url" }
        return
    }
    $old = $ProgressPreference
    $ProgressPreference = "SilentlyContinue"
    try {
        Invoke-WebRequest -UseBasicParsing -Uri $url -OutFile $dest -TimeoutSec 600
    } finally {
        $ProgressPreference = $old
    }
}

function Copy-WithRetry([string]$src, [string]$dst) {
    for ($i = 0; $i -lt 5; $i++) {
        try {
            Copy-Item -LiteralPath $src -Destination $dst -Force
            return
        } catch {
            Start-Sleep -Milliseconds 400
        }
    }
    throw "No s'ha pogut copiar $src a $dst"
}

try {
    # 1. Outpace (build propi amb els pedaços d'ASLTV)
    $outpacePath = Join-Path $bin "outpace.exe"
    $prebuilt = Join-Path $root "prebuilt\windows-x64\outpace.exe"
    if ($Force -or -not (Test-Path $outpacePath)) {
        if ($OutpaceZip -ne "") {
            $zip = $OutpaceZip
            $outDir = Join-Path $tmp "outpace"
            Expand-Archive -LiteralPath $zip -DestinationPath $outDir -Force
            $exe = Get-ChildItem -Path $outDir -Recurse -Filter "outpace.exe" | Select-Object -First 1
            if ($null -eq $exe) { throw "outpace.exe no s'ha trobat dins l'arxiu" }
            Copy-WithRetry $exe.FullName $outpacePath
        } elseif (Test-Path $prebuilt) {
            Copy-WithRetry $prebuilt $outpacePath
            Write-Host "outpace.exe copiat del build amb pedaços inclòs (prebuilt\windows-x64)"
        } else {
            $version = "1.5.1"
            $zip = Join-Path $tmp "outpace.zip"
            Download "https://github.com/outpace-stream/outpace-engine/releases/download/v$version/outpace-$version-x86_64-pc-windows-msvc.zip" $zip
            $outDir = Join-Path $tmp "outpace"
            Expand-Archive -LiteralPath $zip -DestinationPath $outDir -Force
            $exe = Get-ChildItem -Path $outDir -Recurse -Filter "outpace.exe" | Select-Object -First 1
            if ($null -eq $exe) { throw "outpace.exe no s'ha trobat dins l'arxiu" }
            Copy-WithRetry $exe.FullName $outpacePath
            Write-Warning "prebuilt\windows-x64\outpace.exe no existeix: s'ha descarregat l'Outpace oficial (sense pedaç WARP selectiu)"
        }
        Write-Host ("outpace.exe: " + (Get-FileHash $outpacePath -Algorithm SHA256).Hash)
    } else {
        Write-Host "outpace.exe ja existeix (fes servir -Force per tornar-lo a copiar)"
    }

    # 2. wireproxy
    $wireproxyPath = Join-Path $bin "wireproxy.exe"
    if ($Force -or -not (Test-Path $wireproxyPath)) {
        $version = "1.1.3"
        $archive = Join-Path $tmp "wireproxy.tar.gz"
        Download "https://github.com/windtf/wireproxy/releases/download/v$version/wireproxy_windows_amd64.tar.gz" $archive
        $outDir = Join-Path $tmp "wireproxy"
        New-Item -ItemType Directory -Force -Path $outDir | Out-Null
        & tar.exe -xzf $archive -C $outDir
        if ($LASTEXITCODE -ne 0) { throw "tar.exe ha fallat extraient wireproxy" }
        $exe = Get-ChildItem -Path $outDir -Recurse -Filter "wireproxy.exe" | Select-Object -First 1
        if ($null -eq $exe) { throw "wireproxy.exe no s'ha trobat dins l'arxiu" }
        Copy-WithRetry $exe.FullName $wireproxyPath
        Write-Host ("wireproxy.exe: " + (Get-FileHash $wireproxyPath -Algorithm SHA256).Hash)
    } else {
        Write-Host "wireproxy.exe ja existeix (fes servir -Force per tornar-lo a descarregar)"
    }

    # 3. VLC portable
    if (-not $SkipVlc) {
        if ($Force -or -not (Test-Path (Join-Path $vlc "libvlc.dll"))) {
            $zipName = "vlc-3.0.24-win64.zip"
            try {
                $listing = (Invoke-WebRequest -UseBasicParsing -Uri "https://get.videolan.org/vlc/last/win64/" -TimeoutSec 30).Content
                $match = [regex]::Match($listing, 'vlc-[0-9.]+-win64\.zip')
                if ($match.Success) { $zipName = $match.Value }
            } catch {
                Write-Host "No s'ha pogut consultar la llista de VLC; s'usa $zipName"
            }
            $zip = Join-Path $tmp "vlc.zip"
            Download "https://get.videolan.org/vlc/last/win64/$zipName" $zip
            $outDir = Join-Path $tmp "vlc"
            New-Item -ItemType Directory -Force -Path $outDir | Out-Null
            & tar.exe -xf $zip -C $outDir
            if ($LASTEXITCODE -ne 0) { throw "tar.exe ha fallat extraient VLC" }
            $inner = Get-ChildItem -Path $outDir -Directory | Select-Object -First 1
            if ($null -eq $inner) { throw "El zip de VLC no conté cap carpeta" }
            if (Test-Path $vlc) { Remove-Item -Path $vlc -Recurse -Force }
            Move-Item -Path $inner.FullName -Destination $vlc
            Write-Host "VLC portable instal·lat a $vlc"
        } else {
            Write-Host "VLC portable ja existeix (fes servir -Force per tornar-lo a descarregar)"
        }
    } else {
        Write-Host "VLC omès (-SkipVlc)"
    }

    Write-Host ""
    Write-Host "Binaris a punt:"
    Get-ChildItem $bin | ForEach-Object { Write-Host ("  " + $_.FullName + " (" + [math]::Round($_.Length / 1MB, 1) + " MB)") }
    if (Test-Path (Join-Path $vlc "libvlc.dll")) { Write-Host "  $vlc" }
} finally {
    Remove-Item -Path $tmp -Recurse -Force -ErrorAction SilentlyContinue
}
