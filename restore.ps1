# RESTAURACAO: reativa todo pacote que estava ativo em QUALQUER backup (ou que foi congelado por
# scripts\03-freeze.ps1) e esta desativado agora; traz de volta apps removidos pelo 07-limpar-espaco.ps1;
# devolve o botao Home ao launcher original.
# Uso: .\restore.ps1                      (usa o IP salvo em tv.txt)
#      .\restore.ps1 -RemoveLauncher      (tambem desinstala o Lumen)
param([string]$Tv, [switch]$RemoveLauncher)
. "$PSScriptRoot\scripts\common.ps1"
Connect-Tv $Tv

$dirs = @(Get-BackupDirs)
if ($dirs.Count -eq 0) { throw 'Nenhum backup encontrado em .\backups' }

$wasEnabled = New-Object 'System.Collections.Generic.HashSet[string]'
foreach ($d in $dirs) {
    foreach ($f in @('packages-enabled.txt', 'frozen.txt')) {
        $p = Join-Path $d.FullName $f
        if (Test-Path $p) {
            Get-Content $p | ForEach-Object { ($_ -replace '^package:', '').Trim() } | Where-Object { $_ } |
                ForEach-Object { [void]$wasEnabled.Add($_) }
        }
    }
}

$disabledNow = @(Get-TvPackages '-d')
$toEnable = @($disabledNow | Where-Object { $wasEnabled.Contains($_) })
if ($toEnable.Count -eq 0) {
    Write-Host 'Nenhum pacote para reativar.'
} else {
    foreach ($p in $toEnable) {
        Write-Host "Reativando $p"
        Invoke-Tv pm enable --user 0 $p | Out-Host
    }
}

# Apps removidos por scripts\07-limpar-espaco.ps1
$installedNow = @(Get-TvPackages)
$allKnown = @(Get-TvPackages '-u')
foreach ($p in $wasEnabled) {
    if (($allKnown -contains $p) -and -not ($installedNow -contains $p)) {
        Write-Host "Trazendo de volta (de fabrica) $p"
        Invoke-Tv cmd package install-existing --user 0 $p | Out-Host
    }
}
$apkRoot = Join-Path $Script:Backups 'apks'
foreach ($d in (Get-ChildItem $apkRoot -Directory -ErrorAction SilentlyContinue)) {
    if ($installedNow -contains $d.Name) { continue }
    $apks = @(Get-ChildItem $d.FullName -Filter *.apk | ForEach-Object { $_.FullName })
    if ($apks.Count -eq 0) { continue }
    Write-Host "Reinstalando $($d.Name) a partir da copia no PC"
    & $Adb -s $Serial install-multiple -r @apks | Out-Host
}

# Launcher original = o registrado no backup mais antigo que tenha um Home valido
$origHome = ''
foreach ($d in $dirs) {
    $hf = Join-Path $d.FullName 'home-activity.txt'
    if (-not (Test-Path $hf)) { continue }
    $h = (Get-Content $hf -Raw).Trim()
    if ($h -match '/' -and $h -notmatch [regex]::Escape($Pkg)) { $origHome = $h; break }
}
if ($origHome -match '/' -and $origHome -notmatch [regex]::Escape($Pkg)) {
    Write-Host "Devolvendo o Home para $origHome"
    Invoke-Tv cmd package set-home-activity --user 0 $origHome | Out-Host
}

# Animacoes e busca de Wi-Fi (alteradas por scripts\04-turbo.ps1 e 05-fluidez.ps1): volta aos valores do backup mais antigo.
foreach ($d in $dirs) {
    $sf = Join-Path $d.FullName 'settings-global.txt'
    if (-not (Test-Path $sf)) { continue }
    foreach ($k in @('window_animation_scale', 'transition_animation_scale', 'animator_duration_scale', 'wifi_scan_always_enabled')) {
        $line = Get-Content $sf | Where-Object { $_ -match "^$k=" } | Select-Object -First 1
        if ($line) {
            $v = ($line -split '=', 2)[1].Trim()
            Write-Host "Animacao: $k = $v"
            Invoke-Tv settings put global $k $v | Out-Null
        }
    }
    break
}

if ($RemoveLauncher) {
    Write-Host 'Desinstalando o Lumen...'
    & $Adb -s $Serial uninstall $Pkg | Out-Host
}

Invoke-Tv am start -a android.intent.action.MAIN -c android.intent.category.HOME | Out-Null
Write-Host ''
Write-Host 'Restauracao concluida. Se algo ainda parecer estranho, reinicie a TV: adb reboot' -ForegroundColor Green
