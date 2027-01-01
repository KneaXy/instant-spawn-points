# Builds both files without Gradle, using the libraries of existing game installations.
# Needs a JDK 21 to 25 in PATH, Minecraft 1.21.1 started once with Fabric, and an installed NeoForge 21.1 server.
param([string]$Install = "$env:USERPROFILE\curseforge\minecraft\Install", [Parameter(Mandatory)][string]$NeoForgeServer)
$ErrorActionPreference = 'Stop'
$NeoForgeServer = (Resolve-Path -LiteralPath $NeoForgeServer).Path
Set-Location -LiteralPath $PSScriptRoot

$version = '1.4.0'
$minecraft = '1.21.1'
$id = '1.21.1-20240808.144430'
$java = 21
$libraries = "$Install\libraries"
$tools = @("$libraries\net\fabricmc\tiny-remapper\0.8.2\tiny-remapper-0.8.2.jar")
$tools += 'asm', 'asm-commons', 'asm-tree', 'asm-util', 'asm-analysis' | ForEach-Object { "$libraries\org\ow2\asm\$_\9.7.1\$_-9.7.1.jar" }
$mixin = "$libraries\net\fabricmc\sponge-mixin\0.15.4+mixin.0.8.7\sponge-mixin-0.15.4+mixin.0.8.7.jar"
$original = "$Install\versions\$minecraft\$minecraft.jar"
$official = "$libraries\net\minecraft\client\$id\client-$id-mappings.txt"
$intermediary = "$libraries\net\fabricmc\intermediary\$minecraft\intermediary-$minecraft.jar"

function Invoke-Tool([string]$Program, [string[]]$Arguments) {
    & $Program @Arguments
    if ($LASTEXITCODE) { throw "$Program failed" }
}
function Get-Sources([string]$Directory) { Get-ChildItem $Directory -Recurse -Filter *.java | ForEach-Object FullName }
function Write-Jar([string]$Loader, [string]$Code) {
    $output = "build\InstantSpawnPoints-$version-$Loader-$minecraft.jar"
    Remove-Item $output -ErrorAction SilentlyContinue
    Copy-Item common\resources\*, "$Loader\resources\*" $Code -Recurse -Force
    foreach ($file in "$Code\META-INF\neoforge.mods.toml", "$Code\fabric.mod.json" | Where-Object { Test-Path $_ }) {
        [IO.File]::WriteAllText($file, [IO.File]::ReadAllText($file).Replace('${version}', $version).Replace('${minecraft}', $minecraft).Replace('${java}', $java))
    }
    Invoke-Tool jar @('cf', $output, '-C', $Code, '.')
    Write-Output "Built: $output"
}

$missing = @($original, $official, $intermediary, $mixin) + $tools | Where-Object { !(Test-Path -LiteralPath $_) }
if ($missing) { throw "Missing files. Start Minecraft $minecraft once with Fabric, or use -Install:`n$($missing -join "`n")" }
# The NeoForge installer also leaves the original game there, with other names: only its "srg" file is used.
$neoforge = Get-ChildItem -LiteralPath "$NeoForgeServer\libraries" -Recurse -Filter *.jar |
    Where-Object { $_.FullName -notmatch '\\net\\minecraft\\server\\' -or $_.Name -like '*-srg.jar' } | ForEach-Object FullName
if (!($neoforge -match 'neoforge-21\.1\.\d+-server\.jar$')) { throw 'No NeoForge 21.1 server found in -NeoForgeServer' }

Remove-Item build\work, build\tools -Recurse -Force -ErrorAction SilentlyContinue
$work = Join-Path $PSScriptRoot 'build\work'
New-Item -ItemType Directory build\tools, "$work\neoforge", "$work\common", "$work\fabric" -Force | Out-Null
Set-Content build\empty.txt '' -NoNewline
Invoke-Tool javac @('--release', '17', '-cp', ($tools -join ';'), '-d', 'build\tools', 'tools\Remap.java')
$remap = @('-cp', ($tools + 'build\tools' -join ';'), 'Remap')
$options = @('--release', $java, '-encoding', 'UTF-8', '-proc:none')

# NeoForge uses Mojang's official names: nothing to translate.
# The list of libraries is too long for a command line, so it goes in a file.
[IO.File]::WriteAllText("$work\neoforge.args", "-cp `"$(($neoforge -join ';').Replace('\', '/'))`"")
Invoke-Tool javac ($options + @("@$work\neoforge.args", '-d', "$work\neoforge") + (Get-Sources common\java) + (Get-Sources neoforge\java))
Write-Jar neoforge "$work\neoforge"

# The game with Mojang's official names, kept between builds. Never share this file.
$cache = Join-Path $PSScriptRoot "build\game\$minecraft"
$named = "$cache\named.jar"
if (!(Test-Path $named)) {
    New-Item -ItemType Directory $cache -Force | Out-Null
    Push-Location $cache
    try { Invoke-Tool jar @('xf', $intermediary, 'mappings/mappings.tiny') } finally { Pop-Location }
    Invoke-Tool java ($remap + @('mappings', $official, "$cache\mappings\mappings.tiny", 'build\empty.txt', $cache))
    Invoke-Tool java ($remap + @('jar', "$cache\named.tiny", 'official', 'named', $original, "$cache\partial.jar"))
    Move-Item "$cache\partial.jar" $named
}
$classpath = @($named, $mixin)
foreach ($library in (Get-Content "$Install\versions\$minecraft\$minecraft.json" -Raw | ConvertFrom-Json).libraries) {
    $path = "$libraries\$($library.downloads.artifact.path)"
    if (Test-Path -LiteralPath $path -PathType Leaf) { $classpath += $path }
}
Invoke-Tool javac ($options + @('-cp', ($classpath -join ';'), '-d', "$work\common") + (Get-Sources common\java))
Invoke-Tool jar @('cf', "$work\common.jar", '-C', "$work\common", '.')
Invoke-Tool java ($remap + @('jar', "$cache\fabric.tiny", 'named', 'intermediary', "$work\common.jar", "$work\fabric.jar", $named))
Push-Location "$work\fabric"
try { Invoke-Tool jar @('xf', "$work\fabric.jar") } finally { Pop-Location }
Remove-Item "$work\fabric\META-INF" -Recurse -Force -ErrorAction SilentlyContinue
Write-Jar fabric "$work\fabric"
