# Build phonewheel-bridge.exe with the official vJoy installer embedded.
# First run on a PC without vJoy: driver install (UAC) + Device 1 config, then normal start.
param(
    [string]$Out = (Join-Path $PSScriptRoot 'bridge-c\phonewheel-bridge.exe'),
    [switch]$NoInstaller
)
$ErrorActionPreference = 'Stop'
$root = $PSScriptRoot
$bridge = Join-Path $root 'bridge-c'
$setup = Join-Path $bridge 'vjoy-setup.exe'
$url = 'https://github.com/BrunnerInnovation/vJoy/releases/download/v2.2.2.0/vJoySetup_v2.2.2.0_Win10_Win11.exe'
$sha = 'EF569A3105CD301B89580F18F60C66B339E95296ACF2C0DFCAF4B4BBF8AB68FE'
$gcc = if ($env:GCC_EXE) { $env:GCC_EXE }
       elseif (Get-Command gcc -ErrorAction SilentlyContinue) { (Get-Command gcc).Source }
       else { 'C:\Program Files\mingw64\bin\gcc.exe' }
$windres = if ($env:WINDRES_EXE) { $env:WINDRES_EXE }
           elseif (Get-Command windres -ErrorAction SilentlyContinue) { (Get-Command windres).Source }
           else { 'C:\Program Files\mingw64\bin\windres.exe' }
$res = @()

if (-not $NoInstaller) {
    if (-not (Test-Path $setup) -or (Get-FileHash $setup -Algorithm SHA256).Hash -ne $sha) {
        Write-Host "Downloading pinned vJoy setup..."
        & curl.exe -fsSL $url -o $setup
        if ($LASTEXITCODE -ne 0) { throw "vJoy setup download failed" }
        $h = (Get-FileHash $setup -Algorithm SHA256).Hash
        if ($h -ne $sha) { throw "vJoy setup SHA-256 mismatch: $h (expected $sha)" }
    }
    Push-Location $bridge
    try {
        & $windres 'vjoy.rc' -O coff -o 'vjoy.res'
        if ($LASTEXITCODE -ne 0) { throw "windres failed" }
    } finally { Pop-Location }
    $res = @(Join-Path $bridge 'vjoy.res')
}

$sources = Get-ChildItem (Join-Path $bridge '*.c') | Sort-Object Name | ForEach-Object { $_.FullName }
& $gcc -O2 -std=c11 -Wall -Wextra -o $Out @sources @res -lws2_32 -lm -lsetupapi -lhid -ladvapi32 -lshell32
if ($LASTEXITCODE -ne 0) { exit $LASTEXITCODE }
Write-Host "BUILT: $Out ($((Get-Item $Out).Length) bytes)"
