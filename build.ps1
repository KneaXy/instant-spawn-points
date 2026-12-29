# Builds both files without Gradle, using the libraries of an existing game installation.
# Needs a JDK 21 to 25 in PATH, and Minecraft 1.20.1 started once with its loader.
param([string]$Install = "$env:USERPROFILE\curseforge\minecraft\Install", [string[]]$Only)
$ErrorActionPreference = 'Stop'
Set-Location -LiteralPath $PSScriptRoot

$version = '1.2.0'
$games = @(
    @{ minecraft = '1.20.1'; id = '1.20.1-20230612.114412'; java = 17; loaders = @('forge', 'fabric'); forge = '1.20.1-47.4.10'; pack = 15 }
)
$libraries = "$Install\libraries"
$tools = @("$libraries\net\fabricmc\tiny-remapper\0.8.2\tiny-remapper-0.8.2.jar")
$tools += 'asm', 'asm-commons', 'asm-tree', 'asm-util', 'asm-analysis' | ForEach-Object { "$libraries\org\ow2\asm\$_\9.7.1\$_-9.7.1.jar" }
$mixin = "$libraries\net\fabricmc\sponge-mixin\0.15.4+mixin.0.8.7\sponge-mixin-0.15.4+mixin.0.8.7.jar"

function Invoke-Tool([string]$Program, [string[]]$Arguments) {
    & $Program @Arguments
    if ($LASTEXITCODE) { throw "$Program failed" }
}
function Get-Sources([string]$Directory) { Get-ChildItem $Directory -Recurse -Filter *.java | ForEach-Object FullName }

Remove-Item build\work, build\tools -Recurse -Force -ErrorAction SilentlyContinue
New-Item -ItemType Directory build\tools -Force | Out-Null
Set-Content build\empty.txt '' -NoNewline
Invoke-Tool javac @('--release', '17', '-cp', ($tools -join ';'), '-d', 'build\tools', 'tools\Remap.java')
$remap = @('-cp', ($tools + 'build\tools' -join ';'), 'Remap')

foreach ($game in $games | Where-Object { !$Only -or $_.minecraft -in $Only }) {
    $minecraft = $game.minecraft
    $original = "$Install\versions\$minecraft\$minecraft.jar"
    $official = "$libraries\net\minecraft\client\$($game.id)\client-$($game.id)-mappings.txt"
    $srg = "$libraries\de\oceanlabs\mcp\mcp_config\$($game.id)\mcp_config-$($game.id)-mappings.txt"
    $intermediary = "$libraries\net\fabricmc\intermediary\$minecraft\intermediary-$minecraft.jar"
    $needed = @($original, $official, $mixin) + $tools
    if ('forge' -in $game.loaders) { $needed += $srg }
    if ('fabric' -in $game.loaders) { $needed += $intermediary }
    $missing = $needed | Where-Object { !(Test-Path -LiteralPath $_) }
    if ($missing) { throw "Missing files. Start Minecraft $minecraft once with $($game.loaders -join ' and '), or use -Install:`n$($missing -join "`n")" }

    # The game with Mojang's official names, kept between builds. Never share this file.
    $cache = Join-Path $PSScriptRoot "build\game\$minecraft"
    $named = "$cache\named.jar"
    if (!(Test-Path $named)) {
        New-Item -ItemType Directory $cache -Force | Out-Null
        $fabricNames = 'build\empty.txt'
        if ('fabric' -in $game.loaders) {
            Push-Location $cache
            try { Invoke-Tool jar @('xf', $intermediary, 'mappings/mappings.tiny') } finally { Pop-Location }
            $fabricNames = "$cache\mappings\mappings.tiny"
        }
        $forgeNames = if ('forge' -in $game.loaders) { $srg } else { 'build\empty.txt' }
        Invoke-Tool java ($remap + @('mappings', $official, $fabricNames, $forgeNames, $cache))
        Invoke-Tool java ($remap + @('jar', "$cache\named.tiny", 'official', 'named', $original, "$cache\partial.jar"))
        Move-Item "$cache\partial.jar" $named
    }

    $work = Join-Path $PSScriptRoot "build\work\$minecraft"
    New-Item -ItemType Directory "$work\common", "$work\forge" -Force | Out-Null
    $classpath = @($named, $mixin)
    foreach ($library in (Get-Content "$Install\versions\$minecraft\$minecraft.json" -Raw | ConvertFrom-Json).libraries) {
        $path = "$libraries\$($library.downloads.artifact.path)"
        if (Test-Path -LiteralPath $path -PathType Leaf) { $classpath += $path }
    }
    $options = @('--release', $game.java, '-encoding', 'UTF-8', '-proc:none')
    Invoke-Tool javac ($options + @('-cp', ($classpath -join ';'), '-d', "$work\common") + (Get-Sources common\java))
    Invoke-Tool jar @('cf', "$work\common.jar", '-C', "$work\common", '.')
    if ($game.forge) {
        $forge = 'javafmllanguage', 'fmlcore' | ForEach-Object { "$libraries\net\minecraftforge\$_\$($game.forge)\$_-$($game.forge).jar" }
        Invoke-Tool javac ($options + @('-cp', ($forge -join ';'), '-d', "$work\forge") + (Get-Sources forge\java))
    }

    foreach ($loader in $game.loaders) {
        $names = if ($loader -eq 'forge') { 'srg' } else { 'intermediary' }
        $output = "build\InstantSpawnPoints-$version-$loader-$minecraft.jar"
        $code = "$work\$loader-files"
        Remove-Item $output -ErrorAction SilentlyContinue
        Invoke-Tool java ($remap + @('jar', "$cache\$loader.tiny", 'named', $names, "$work\common.jar", "$code.jar", $named))
        New-Item -ItemType Directory $code | Out-Null
        Push-Location $code
        try { Invoke-Tool jar @('xf', "$code.jar") } finally { Pop-Location }
        Remove-Item "$code\META-INF" -Recurse -Force -ErrorAction SilentlyContinue
        Copy-Item common\resources\*, "$loader\resources\*" $code -Recurse
        foreach ($file in "$code\META-INF\mods.toml", "$code\pack.mcmeta", "$code\fabric.mod.json" | Where-Object { Test-Path $_ }) {
            $text = [IO.File]::ReadAllText($file).Replace('${version}', $version).Replace('${minecraft}', $minecraft).Replace('${java}', $game.java)
            if ($game.forge) { $text = $text.Replace('${forge}', $game.forge.Split('-')[1].Split('.')[0]).Replace('${pack}', $game.pack) }
            [IO.File]::WriteAllText($file, $text)
        }
        if ($loader -eq 'forge') {
            Set-Content "$work\forge.mf" 'MixinConfigs: kneaxyapparition.mixins.json'
            Invoke-Tool jar @('cfm', $output, "$work\forge.mf", '-C', $code, '.', '-C', "$work\forge", '.')
        } else { Invoke-Tool jar @('cf', $output, '-C', $code, '.') }
        Write-Output "Built: $output"
    }
}
