# Build phonewheel-scs.dll — the native ETS2/ATS SCS plugin (input + telemetry).
# Requires MinGW-w64 gcc + g++ (MSYS2 UCRT64, or C:\Program Files\mingw64).
# The mock smoke test (plugin-c/test_mock.cpp) runs unless -SkipTest is given.
param(
    [string]$Out = (Join-Path $PSScriptRoot 'plugin-c\phonewheel-scs.dll'),
    [switch]$SkipTest
)
$ErrorActionPreference = 'Stop'
$root = $PSScriptRoot
$gcc = if ($env:GCC_EXE) { $env:GCC_EXE }
       elseif (Get-Command gcc -ErrorAction SilentlyContinue) { (Get-Command gcc).Source }
       else { 'C:\Program Files\mingw64\bin\gcc.exe' }
$gxx = if ($env:GXX_EXE) { $env:GXX_EXE }
       elseif (Get-Command g++ -ErrorAction SilentlyContinue) { (Get-Command g++).Source }
       else { 'C:\Program Files\mingw64\bin\g++.exe' }
$build = Join-Path $root 'plugin-c\build'
New-Item -ItemType Directory -Force -Path $build | Out-Null
$inc = @('-Iplugin-c\link', '-Iplugin-c', '-Iplugin-c/scs-sdk/include')
$cSrc = @('plugin-c\link\state.c', 'plugin-c\link\protocol.c', 'plugin-c\link\udp.c', 'plugin-c\link\beacon.c')
$cppSrc = @('plugin-c\plugin_main.cpp', 'plugin-c\input_device.cpp', 'plugin-c\telemetry_sub.cpp', 'plugin-c\bridge_glue.cpp')

$objs = @()
Push-Location $root
try {
    foreach ($c in $cSrc) {
        $o = Join-Path $build ((Split-Path $c -Leaf) -replace '\.c$', '.o')
        & $gcc -O2 -std=c11 -Wall -Wextra @inc -c -o $o $c
        if ($LASTEXITCODE -ne 0) { throw "gcc failed on $c" }
        $objs += $o
    }
    foreach ($cpp in $cppSrc) {
        $o = Join-Path $build ((Split-Path $cpp -Leaf) -replace '\.cpp$', '.o')
        & $gxx -O2 -std=c++17 -Wall -Wextra @inc -c -o $o $cpp
        if ($LASTEXITCODE -ne 0) { throw "g++ failed on $cpp" }
        $objs += $o
    }
    # -static: no MinGW runtime dependency on the player's machine (only KERNEL32/WS2_32/msvcrt).
    & $gxx -shared -static -static-libgcc -static-libstdc++ -o $Out 'plugin-c\phonewheel-scs.def' $objs -lws2_32
    if ($LASTEXITCODE -ne 0) { exit $LASTEXITCODE }
    Write-Host "BUILT: $Out ($((Get-Item $Out).Length) bytes)"

    if (-not $SkipTest) {
        $test = Join-Path $build 'test_mock.exe'
        & $gxx -O2 -std=c++17 -Wall -Wextra @inc -o $test 'plugin-c\test_mock.cpp' -lws2_32
        if ($LASTEXITCODE -ne 0) { throw "mock test build failed" }
        & $test (Resolve-Path $Out).Path
        if ($LASTEXITCODE -ne 0) { throw "mock smoke test failed" }
    }
} finally { Pop-Location }
