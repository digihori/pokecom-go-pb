param(
    [Parameter(Mandatory)][string]$JavaHome,
    [Parameter(Mandatory)][string]$WixDirectory
)

$ErrorActionPreference = 'Stop'
$work = (New-Item -ItemType Directory -Path (Join-Path $env:RUNNER_TEMP ([guid]::NewGuid().ToString()))).FullName
$originalPath = $env:PATH
$originalJavaOptions = $env:JAVA_TOOL_OPTIONS

function Invoke-Jdk([string]$tool, [string[]]$arguments) {
    & (Join-Path $JavaHome "bin/$tool.exe") @arguments
    if ($LASTEXITCODE -ne 0) { throw "$tool failed (exit $LASTEXITCODE)." }
}

function Test-Install([string]$language, [string]$transformArgument) {
    $log = Join-Path $work "install-$language.log"
    $install = Start-Process msiexec.exe -PassThru -Wait -ArgumentList (
        "/i `"$msi`" $transformArgument /qn /norestart /l*v `"$log`""
    )
    if ($install.ExitCode -ne 0 -or
        !(Select-String -LiteralPath $log -Quiet -Pattern "ProductLanguage\s*=\s*$language\b")) {
        Get-Content -LiteralPath $log -Tail 80
        throw "Installer language $language verification failed (exit $($install.ExitCode))."
    }
    Write-Host "Installed with ProductLanguage=$language"
    $remove = Start-Process msiexec.exe -PassThru -Wait -ArgumentList "/x `"$msi`" /qn /norestart"
    if ($remove.ExitCode -ne 0) { throw "Fixture uninstall failed (exit $($remove.ExitCode))." }
}

try {
    $env:PATH = "$WixDirectory;$originalPath"
    $env:JAVA_TOOL_OPTIONS = '-Duser.language=en -Duser.country=US'
    $source = Join-Path $work 'AtelierMsiFixture.java'
    Set-Content -LiteralPath $source -Encoding ASCII -Value 'public class AtelierMsiFixture { public static void main(String[] args) {} }'
    $inputDir = (New-Item -ItemType Directory -Path (Join-Path $work 'input')).FullName
    $imageDir = Join-Path $work 'image'
    $runtime = Join-Path $work 'runtime'
    $outputDir = Join-Path $work 'msi'
    $resources = (New-Item -ItemType Directory -Path (Join-Path $work 'resources')).FullName
    Invoke-Jdk 'javac' @('-d', $work, $source)
    Invoke-Jdk 'jar' @('--create', '--file', (Join-Path $inputDir 'fixture.jar'), '-C', $work, 'AtelierMsiFixture.class')
    Invoke-Jdk 'jlink' @('--add-modules', 'java.base', '--output', $runtime)
    Invoke-Jdk 'jpackage' @(
        '--type', 'app-image', '--name', 'AtelierMsiFixture', '--input', $inputDir,
        '--main-jar', 'fixture.jar', '--main-class', 'AtelierMsiFixture', '--runtime-image', $runtime, '--dest', $imageDir
    )
    $argumentFile = Join-Path $work 'msi.args'
    [string[]]$packageArguments = @(
        '--type', 'msi', '--name', 'AtelierMsiFixture', '--app-version', '1.0.0',
        '--app-image', ('"' + (Join-Path $imageDir 'AtelierMsiFixture').Replace('\', '/') + '"'),
        '--resource-dir', ('"' + $resources.Replace('\', '/') + '"'),
        '--dest', ('"' + $outputDir.Replace('\', '/') + '"'),
        '--win-dir-chooser'
    )
    [IO.File]::WriteAllLines($argumentFile, $packageArguments, [Text.UTF8Encoding]::new($false))
    Invoke-Jdk 'jpackage' @("@$argumentFile")
    & "$PSScriptRoot/localize-msi.ps1" -ArgumentsFile $argumentFile -OutputDirectory $outputDir -JavaHome $JavaHome -WixDirectory $WixDirectory
    $msi = Join-Path $outputDir 'AtelierMsiFixture-1.0.0.msi'
    Test-Install '1033' ''
    Test-Install '1041' 'TRANSFORMS=:1041'
} finally {
    $env:PATH = $originalPath
    $env:JAVA_TOOL_OPTIONS = $originalJavaOptions
    Remove-Item -LiteralPath $work -Recurse -Force
}
