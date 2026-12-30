# Builds the mod without Gradle, using the libraries of an existing Forge 1.16.5-36.2.42 client installation.
# Needs a JDK between 9 and 25 in PATH (javac must support "--release 8").
param([string]$Libraries = "$env:USERPROFILE\curseforge\minecraft\Install\libraries")
$ErrorActionPreference = 'Stop'
Set-Location -LiteralPath $PSScriptRoot

$name = 'Instant-Spawn-Points-1.2.1-forge-1.16.5.jar'
$forge = 'net\minecraftforge\forge\1.16.5-36.2.42\forge-1.16.5-36.2.42'
$paths = @(
    "$forge.jar"
    "$forge-client.jar"
    "$forge-universal.jar"
    'net\minecraft\client\1.16.5-20210115.111550\client-1.16.5-20210115.111550-srg.jar'
    'net\minecraftforge\eventbus\4.0.0\eventbus-4.0.0.jar'
    'net\minecraftforge\forgespi\3.2.0\forgespi-3.2.0.jar'
    'org\spongepowered\mixin\0.8.4\mixin-0.8.4.jar'
    'com\mojang\brigadier\1.0.17\brigadier-1.0.17.jar'
    'com\mojang\authlib\2.1.28\authlib-2.1.28.jar'
    'it\unimi\dsi\fastutil\8.2.1\fastutil-8.2.1.jar'
    'com\google\code\gson\gson\2.8.0\gson-2.8.0.jar'
    'io\netty\netty-all\4.1.25.Final\netty-all-4.1.25.Final.jar'
    'com\mojang\datafixerupper\4.0.26\datafixerupper-4.0.26.jar'
    'com\google\guava\guava\21.0\guava-21.0.jar'
    'org\apache\commons\commons-lang3\3.8.1\commons-lang3-3.8.1.jar'
    'org\apache\logging\log4j\log4j-api\2.15.0\log4j-api-2.15.0.jar'
) | ForEach-Object { Join-Path $Libraries $_ }
$missing = $paths | Where-Object { !(Test-Path -LiteralPath $_) }
if ($missing) { throw "Missing libraries. Install and start Forge 1.16.5-36.2.42 once, or use -Libraries:`n$($missing -join "`n")" }

Remove-Item build -Recurse -Force -ErrorAction SilentlyContinue
New-Item -ItemType Directory build\classes | Out-Null
$sources = Get-ChildItem src\main\java -Recurse -Filter *.java | ForEach-Object FullName
javac --release 8 -encoding UTF-8 '-Xlint:-options' -proc:none -cp ($paths -join ';') -d build\classes $sources
if ($LASTEXITCODE) { throw 'Compilation failed' }
jar cfm "build\$name" manifest.mf -C build\classes . -C src\main\resources .
if ($LASTEXITCODE) { throw 'Packaging failed' }
Write-Output "Built: build\$name"
