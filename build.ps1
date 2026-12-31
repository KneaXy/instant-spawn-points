# Builds the mod without Gradle, using the files of an existing game installation.
# Needs a JDK 21 to 25 in PATH, and Minecraft 1.12.2 started once with Forge 14.23.5.2860.
param([string]$Install = "$env:APPDATA\.minecraft")
$ErrorActionPreference = 'Stop'
Set-Location -LiteralPath $PSScriptRoot

$version = '1.3.0'
$libraries = "$Install\libraries"
$game = "$Install\versions\1.12.2\1.12.2.jar"
$forge = "$libraries\net\minecraftforge\forge\1.12.2-14.23.5.2860\forge-1.12.2-14.23.5.2860.jar"

function Invoke-Tool([string]$Program, [string[]]$Arguments) {
    & $Program @Arguments
    if ($LASTEXITCODE) { throw "$Program failed" }
}

$others = 'asm-debug-all', 'launchwrapper', 'log4j-api', 'guava', 'commons-lang3', 'authlib', 'fastutil', 'netty-all', 'lzma' | ForEach-Object {
    $name = $_
    $found = @(Get-ChildItem $libraries -Recurse -Filter "$name-*.jar" -ErrorAction SilentlyContinue | Where-Object Name -Match "^$name-\d" | ForEach-Object FullName)
    if (!$found) { throw "Missing library: $name. Start Minecraft 1.12.2 once with Forge, or use -Install" }
    $found
}
$missing = $game, $forge | Where-Object { !(Test-Path -LiteralPath $_) }
if ($missing) { throw "Missing files. Start Minecraft 1.12.2 once with Forge 14.23.5.2860, or use -Install:`n$($missing -join "`n")" }

# The game with the names used while it runs, kept between builds. Never share these files.
$names = 'build\game\1.12.2-srg.jar', 'build\game\forge-1.12.2-14.23.5.2860-srg.jar'
if ($names | Where-Object { !(Test-Path $_) }) {
    New-Item -ItemType Directory build\game, build\tools -Force | Out-Null
    Invoke-Tool javac @('--release', '8', '-Xlint:-options', '-nowarn', '-cp', ($others -join ';'), '-d', 'build\tools', 'tools\Remap.java')
    Invoke-Tool java @('-cp', ($others + 'build\tools' -join ';'), 'Remap', $forge, 'build\game', $game, $forge)
}

Remove-Item build\classes -Recurse -Force -ErrorAction SilentlyContinue
New-Item -ItemType Directory build\classes | Out-Null
$sources = Get-ChildItem src\main\java -Recurse -Filter *.java | ForEach-Object FullName
Invoke-Tool javac (@('--release', '8', '-Xlint:-options', '-encoding', 'UTF-8', '-proc:none', '-cp', ($names + $others -join ';'), '-d', 'build\classes') + $sources)
$output = "build\Instant-Spawn-Points-$version-forge-1.12.2.jar"
Invoke-Tool jar @('cfm', $output, 'manifest.mf', '-C', 'build\classes', '.', '-C', 'src\main\resources', '.')
Write-Output "Built: $output"