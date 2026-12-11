param(
    [Parameter(Mandatory)][string]$ArgumentsFile,
    [Parameter(Mandatory)][string]$OutputDirectory,
    [Parameter(Mandatory)][string]$JavaHome,
    [Parameter(Mandatory)][string]$WixDirectory
)

$ErrorActionPreference = 'Stop'
$installer = New-Object -ComObject WindowsInstaller.Installer

function Read-MsiColumn($database, [string]$query) {
    $view = $database.OpenView($query)
    try {
        [void]$view.Execute()
        while ($null -ne ($record = $view.Fetch())) {
            try { $record.StringData(1) }
            finally { [void][Runtime.InteropServices.Marshal]::FinalReleaseComObject($record) }
        }
    } finally {
        [void]$view.Close()
        [void][Runtime.InteropServices.Marshal]::FinalReleaseComObject($view)
    }
}

function Test-MsiLanguage($database, [string]$language) {
    $productLanguages = @(Read-MsiColumn $database 'SELECT `Value` FROM `Property` WHERE `Property` = ''ProductLanguage''')
    $controls = @(Read-MsiColumn $database 'SELECT `Text` FROM `Control`')
    Write-Host "MSI ProductLanguage=$($productLanguages -join ','); expected $language; control text rows: $($controls.Count)"
    if ($productLanguages.Count -ne 1 -or $productLanguages[0] -ne $language) { return $false }
    if ($language -eq '1041') { return [bool]($controls -match '[\u3041-\u30FE]') }
    return [bool]($controls -match '^[&]?Cancel$')
}

function Build-LanguageMsi([string]$language, [string]$country, [string]$resources, [string]$destination) {
    [string[]]$arguments = Get-Content -LiteralPath $ArgumentsFile -Encoding UTF8
    $destIndex = [Array]::IndexOf($arguments, '--dest')
    $resourceIndex = [Array]::IndexOf($arguments, '--resource-dir')
    if ($destIndex -lt 0 -or $resourceIndex -lt 0) { throw 'Missing jpackage destination or resource directory.' }
    $arguments[$destIndex + 1] = '"' + $destination.Replace('\', '/') + '"'
    if ($resources) { $arguments[$resourceIndex + 1] = '"' + $resources.Replace('\', '/') + '"' }
    $argumentPath = Join-Path $work "$language.args"
    [IO.File]::WriteAllLines($argumentPath, $arguments, [Text.UTF8Encoding]::new($false))
    $previousOptions = $env:JAVA_TOOL_OPTIONS
    try {
        $env:JAVA_TOOL_OPTIONS = "$previousOptions -Duser.language=$language -Duser.country=$country".Trim()
        & (Join-Path $JavaHome 'bin/jpackage.exe') "@$argumentPath"
        if ($LASTEXITCODE -ne 0) { throw "jpackage failed for $language-$country (exit $LASTEXITCODE)." }
    } finally {
        $env:JAVA_TOOL_OPTIONS = $previousOptions
    }
}

$msi = @(Get-ChildItem -LiteralPath $OutputDirectory -Filter '*.msi' -File)
if ($msi.Count -ne 1) { throw 'Expected one MSI from jpackage.' }
$work = (New-Item -ItemType Directory -Path (Join-Path $env:TEMP ([guid]::NewGuid().ToString()))).FullName
$previousPath = $env:PATH
try {
    $env:PATH = "$WixDirectory;$previousPath"
    $base = Join-Path $work $msi[0].Name
    Copy-Item -LiteralPath $msi[0].FullName -Destination $base
    $database = $installer.OpenDatabase($base, 0)
    try { $english = Test-MsiLanguage $database '1033' }
    finally { [void][Runtime.InteropServices.Marshal]::FinalReleaseComObject($database) }
    if (!$english) {
        Build-LanguageMsi 'en' 'US' '' $work
    }

    $resources = (New-Item -ItemType Directory -Path (Join-Path $work 'ja-resources')).FullName
    @'
<?xml version="1.0" encoding="utf-8"?>
<Include>
    <?undef JpProductLanguage ?>
    <?define JpProductLanguage=1041 ?>
</Include>
'@ | Set-Content -LiteralPath (Join-Path $resources 'overrides.wxi') -Encoding ASCII
    $japaneseDir = (New-Item -ItemType Directory -Path (Join-Path $work 'ja')).FullName
    Build-LanguageMsi 'ja' 'JP' $resources $japaneseDir
    $japaneseMsi = Join-Path $japaneseDir $msi[0].Name
    $database = $installer.OpenDatabase($japaneseMsi, 0)
    try {
        if (!(Test-MsiLanguage $database '1041')) { throw 'jpackage did not generate Japanese installer text.' }
        $database.Export('_ForceCodepage', $work, 'codepage.idt')
    } finally {
        [void][Runtime.InteropServices.Marshal]::FinalReleaseComObject($database)
    }
    $database = $installer.OpenDatabase($base, 1)
    try {
        # Use the Japanese database encoding in the English base as well, so
        # applying the transform can preserve the Japanese dialog strings.
        $database.Import($work, 'codepage.idt')
        $database.Commit()
    } finally {
        [void][Runtime.InteropServices.Marshal]::FinalReleaseComObject($database)
    }
    $transform = Join-Path $work '1041.mst'
    & (Join-Path $WixDirectory 'torch.exe') -t language $base $japaneseMsi -out $transform
    if ($LASTEXITCODE -ne 0 -or !(Test-Path -LiteralPath $transform)) { throw 'Failed to create the Japanese MSI transform.' }

    # Verify the transform on a copy using Windows Installer before embedding it.
    $checkMsi = Join-Path $work 'verify.msi'
    Copy-Item -LiteralPath $base -Destination $checkMsi
    $database = $installer.OpenDatabase($checkMsi, 1)
    try {
        $database.ApplyTransform($transform, 0)
        if (!(Test-MsiLanguage $database '1041')) { throw 'The Japanese transform did not localize the installer.' }
    } finally {
        [void][Runtime.InteropServices.Marshal]::FinalReleaseComObject($database)
    }

    $database = $installer.OpenDatabase($base, 1)
    try {
        # Windows Installer looks up the embedded storage by decimal language ID.
        $view = $database.OpenView('SELECT `Name`, `Data` FROM `_Storages`')
        $record = $installer.CreateRecord(2)
        try {
            $view.Execute()
            $record.GetType().InvokeMember('StringData', 'SetProperty', $null, $record, @(1, '1041'))
            $record.SetStream(2, $transform)
            $view.Modify(3, $record)
            $database.Commit()
        } finally {
            $view.Close()
            [void][Runtime.InteropServices.Marshal]::FinalReleaseComObject($record)
            [void][Runtime.InteropServices.Marshal]::FinalReleaseComObject($view)
        }
    } finally {
        [void][Runtime.InteropServices.Marshal]::FinalReleaseComObject($database)
    }

    $summary = $installer.GetType().InvokeMember('SummaryInformation', 'GetProperty', $null, $installer, @($base, 1))
    try {
        $template = $summary.GetType().InvokeMember('Property', 'GetProperty', $null, $summary, @(7))
        $platform = ($template -split ';', 2)[0]
        $summary.GetType().InvokeMember('Property', 'SetProperty', $null, $summary, @(7, "$platform;1033,1041"))
        $summary.Persist()
    } finally {
        [void][Runtime.InteropServices.Marshal]::FinalReleaseComObject($summary)
    }
    Move-Item -LiteralPath $base -Destination $msi[0].FullName -Force
} finally {
    $env:PATH = $previousPath
    [void][Runtime.InteropServices.Marshal]::FinalReleaseComObject($installer)
    Remove-Item -LiteralPath $work -Recurse -Force
}
