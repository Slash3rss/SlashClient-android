# Tworzy stały klucz podpisu aplikacji. Uruchamia właściciel, w swoim terminalu; hasła nie widzi nikt inny.
param(
    [string]$Folder = 'D:\Klucze',
    [string]$GradleHome = "$env:USERPROFILE\.gradle",
    [securestring]$Password
)
$ErrorActionPreference = 'Stop'
$key = Join-Path $Folder 'slashclient-upload.jks'
$props = Join-Path $GradleHome 'gradle.properties'
$keytool = 'C:\Program Files\Eclipse Adoptium\jdk-21.0.6.7-hotspot\bin\keytool.exe'

# drugi klucz oznaczałby, że telefony nie przyjmą kolejnych aktualizacji
if (Test-Path $key) { Write-Host "Klucz już istnieje: $key. Nic nie zmieniam." -ForegroundColor Yellow; exit 1 }
if ((Test-Path $props) -and (Select-String -Path $props -Pattern '^\s*slashclientKey' -Quiet)) {
    Write-Host "W $props jest już wpis o kluczu. Nic nie zmieniam." -ForegroundColor Yellow; exit 1
}

function ConvertTo-Text([securestring]$s) { (New-Object System.Net.NetworkCredential('', $s)).Password }
$pass = $null
if ($Password) { $pass = ConvertTo-Text $Password }
while (-not $pass) {
    $a = ConvertTo-Text (Read-Host 'Wymyśl hasło (min. 12 znaków, bez spacji i polskich liter)' -AsSecureString)
    if ($a -cnotmatch '^[\x21-\x5B\x5D-\x7E]{12,}$') { Write-Host 'Za krótkie albo ma spację, polską literę lub ukośnik \. Jeszcze raz.' -ForegroundColor Yellow; continue }
    $b = ConvertTo-Text (Read-Host 'Powtórz hasło' -AsSecureString)
    if ($a -cne $b) { Write-Host 'Hasła się różnią. Jeszcze raz.' -ForegroundColor Yellow; continue }
    $pass = $a
}

New-Item -ItemType Directory -Force $Folder, $GradleHome | Out-Null
try {
    $env:SLASHCLIENT_KEY_PASSWORD = $pass
    $ErrorActionPreference = 'Continue'
    & $keytool -genkeypair -keystore $key -storetype PKCS12 -alias upload -keyalg RSA -keysize 4096 -validity 10950 -dname 'CN=SlashClient' '-storepass:env' SLASHCLIENT_KEY_PASSWORD
    $code = $LASTEXITCODE
    $ErrorActionPreference = 'Stop'
} finally { Remove-Item Env:SLASHCLIENT_KEY_PASSWORD -ErrorAction SilentlyContinue }
if ($code -ne 0 -or -not (Test-Path $key)) { Write-Host 'Nie udało się utworzyć klucza.' -ForegroundColor Red; exit 1 }

$lines = "`r`nslashclientKey=$($key.Replace('\', '/'))`r`nslashclientKeyPassword=$pass`r`n"
[IO.File]::AppendAllText($props, $lines, (New-Object System.Text.UTF8Encoding($false)))

Write-Host "`nGotowe: $key" -ForegroundColor Green
Write-Host '1. Skopiuj ten plik na pendrive albo w inne bezpieczne miejsce.'
Write-Host '2. Zapisz hasło w menedżerze haseł. Bez pliku i hasła nie zrobimy aktualizacji.'
Write-Host '3. Napisz Claude: podpisz'
