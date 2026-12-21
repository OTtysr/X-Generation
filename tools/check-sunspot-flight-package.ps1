[CmdletBinding()]
param(
    [Parameter(Mandatory = $true)][string] $Candidate,
    [string] $Installed,
    [ValidatePattern('^[A-Fa-f0-9]{64}$')][string] $InstalledBaseline,
    [switch] $RequireCleanRelease
)

$ErrorActionPreference = 'Stop'
if ([bool]$Installed -ne [bool]$InstalledBaseline) {
    throw 'Pass Installed and InstalledBaseline together, or omit both.'
}
Add-Type -AssemblyName System.IO.Compression.FileSystem
$candidatePath = (Resolve-Path -LiteralPath $Candidate).ProviderPath
$archive = [System.IO.Compression.ZipFile]::OpenRead($candidatePath)
$failures = [System.Collections.Generic.List[string]]::new()
$warnings = [System.Collections.Generic.List[string]]::new()

function Read-ZipText([string] $name) {
    $entry = $archive.GetEntry($name)
    if ($null -eq $entry) { throw "Missing archive entry: $name" }
    $reader = [System.IO.StreamReader]::new($entry.Open())
    try { return $reader.ReadToEnd() } finally { $reader.Dispose() }
}

try {
    $names = @($archive.Entries | Where-Object { $_.Name } | ForEach-Object FullName)
    foreach ($duplicate in ($names | Group-Object -CaseSensitive | Where-Object Count -gt 1)) {
        $failures.Add("Duplicate member: $($duplicate.Name)")
    }
    $required = @(
        'META-INF/mods.toml',
        'data/xgeneration/palladium/powers/sunspot.json',
        'data/xgeneration/damage_type/solar_fire.json',
        'assets/xgeneration/textures/armor/business_suit/jacket.png',
        'assets/xgeneration/textures/armor/business_suit/jacket_slim.png',
        'assets/xgeneration/textures/armor/business_suit/trousers.png',
        'assets/xgeneration/textures/armor/business_suit/shoes.png',
        'data/xgeneration/recipes/business_suit_jacket.json',
        'data/xgeneration/recipes/business_suit_trousers.json',
        'data/xgeneration/recipes/business_suit_shoes.json'
    )
    foreach ($name in $required) {
        if ($null -eq $archive.GetEntry($name)) { $failures.Add("Missing $name"); continue }
        if ($name.EndsWith('.json')) {
            try { $null = Read-ZipText $name | ConvertFrom-Json }
            catch { $failures.Add("Invalid $name : $_") }
        }
    }
    $mixins = Read-ZipText 'xgeneration.mixins.json' | ConvertFrom-Json
    $prefix = $mixins.package.Replace('.', '/')
    foreach ($mixin in (@($mixins.mixins) + @($mixins.client) + @($mixins.server))) {
        if ([string]::IsNullOrWhiteSpace($mixin)) { continue }
        $name = "$prefix/$($mixin.Replace('.', '/')).class"
        if ($null -eq $archive.GetEntry($name)) { $failures.Add("Declared Mixin missing: $name") }
    }
    if ($mixins.refmap -and $null -eq $archive.GetEntry($mixins.refmap)) {
        $failures.Add("Declared refmap missing: $($mixins.refmap)")
    }
    foreach ($name in $names) {
        if ($name -match '(?i)(BlackSunPunch|black[_/-]sun[_/-]punch|sunspot[_/-](punch|skeleton)|SolarPunch)') {
            $failures.Add("Removed punch/rig resource present: $name")
        }
    }
    $legacy = @($names | Where-Object { $_ -match '(?i)(dragonminez|DragonFlight|SunspotDragonTurn)' })
    $qa = @($names | Where-Object { $_ -match '^dev/xgeneration/sunspot/[^/]*(?:Qa|QA)(?:\$[^/]+)?\.class$' })
    if ($legacy.Count) {
        $warnings.Add("DragonMineZ named members ($($legacy.Count)); review full provenance before distribution.")
        if ($RequireCleanRelease) { $failures.Add('Clean release still contains DragonMineZ named members.') }
    }
    if ($qa.Count) {
        $warnings.Add("QA class members: $($qa -join ', ')")
        if ($RequireCleanRelease) { $failures.Add('Clean release contains Sunspot QA classes.') }
    }
} finally { $archive.Dispose() }

if ($Installed) {
    $installedPath = (Resolve-Path -LiteralPath $Installed).ProviderPath
    if ($installedPath -eq $candidatePath) { $failures.Add('Candidate must not be the formal installed JAR.') }
    $installedHash = (Get-FileHash -LiteralPath $installedPath -Algorithm SHA256).Hash
    Write-Output "Installed SHA-256: $installedHash"
    if ($installedHash -ne $InstalledBaseline) { $failures.Add('The formal installed JAR differs from the preflight baseline.') }
}
Write-Output "Candidate SHA-256: $((Get-FileHash -LiteralPath $candidatePath -Algorithm SHA256).Hash)"
foreach ($warning in $warnings) { Write-Warning $warning }
if ($failures.Count) {
    foreach ($failure in $failures) { Write-Output "FAIL: $failure" }
    throw "$($failures.Count) packaging checks failed."
}
Write-Output 'PASS: archive checks only; no game, input, visual or license acceptance implied.'
