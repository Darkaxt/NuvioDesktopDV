param(
    [Parameter(Mandatory)][string]$Msi,
    [Parameter(Mandatory)][string]$UpgradeDll
)

$ErrorActionPreference = 'Stop'
$installer = New-Object -ComObject WindowsInstaller.Installer
$database = $installer.OpenDatabase($Msi, 1)

function Invoke-Query($Sql, $Parameters = $null) {
    $view = $null
    try {
        $view = $database.OpenView($Sql)
        if ($null -eq $Parameters) { [void]$view.Execute() } else { [void]$view.Execute($Parameters) }
        if ($Sql.StartsWith('SELECT')) {
            while ($row = $view.Fetch()) {
                $row.GetType().InvokeMember('StringData', 'GetProperty', $null, $row, @(1))
            }
        }
    } catch {
        throw "MSI query failed for $Sql. $($_.Exception.Message)"
    } finally {
        if ($null -ne $view) { [void]$view.Close() }
    }
}

function Assert-Value($Sql, $Expected) {
    $values = @(Invoke-Query $Sql)
    if ($values.Count -ne 1 -or $values[0] -cne $Expected) {
        throw "Unexpected MSI layout for $Sql. Expected $Expected, got $values"
    }
}

Assert-Value 'SELECT `Value` FROM `Property` WHERE `Property` = ''UpgradeCode''' '{9710D835-A9D6-5E42-A15F-6FF37D179456}'
Assert-Value 'SELECT `Property` FROM `WixRemoveFolderEx`' 'RM_RF48431AECBD69377EA800D62616352F20'
# NuvioDV: WixCA also runs the "Launch NuvioDV" checkbox (packaging/windows/main.wxs), so its binary stays.
Assert-Value 'SELECT `Action` FROM `CustomAction` WHERE `Source` = ''WixCA'' AND `Target` = ''WixRemoveFoldersEx''' 'WixRemoveFoldersEx'
Assert-Value 'SELECT `Target` FROM `CustomAction` WHERE `Action` = ''NuvioDVLaunchApplication''' 'WixShellExec'
Assert-Value 'SELECT `Sequence` FROM `InstallExecuteSequence` WHERE `Action` = ''InstallInitialize''' '1500'
Assert-Value 'SELECT `Sequence` FROM `InstallExecuteSequence` WHERE `Action` = ''ProcessComponents''' '1600'
Assert-Value 'SELECT `Sequence` FROM `InstallExecuteSequence` WHERE `Action` = ''CreateShortcuts''' '4500'

$component = Invoke-Query 'SELECT `Component_` FROM `WixRemoveFolderEx`'
$lookup = Invoke-Query 'SELECT `Signature_` FROM `AppSearch` WHERE `Property` = ''RM_RF48431AECBD69377EA800D62616352F20'''
if (!$component -or !$lookup) { throw 'Missing jpackage cleanup identifiers' }

Invoke-Query 'DELETE FROM `InstallExecuteSequence` WHERE `Action` = ''WixRemoveFoldersEx'''
Invoke-Query 'DELETE FROM `CustomAction` WHERE `Action` = ''WixRemoveFoldersEx'''
Invoke-Query 'DROP TABLE `WixRemoveFolderEx`'
Invoke-Query ('DELETE FROM `AppSearch` WHERE `Signature_` = ''{0}''' -f $lookup)
Invoke-Query ('DELETE FROM `RegLocator` WHERE `Signature_` = ''{0}''' -f $lookup)
Invoke-Query ('DELETE FROM `Registry` WHERE `Component_` = ''{0}''' -f $component)
Invoke-Query ('DELETE FROM `FeatureComponents` WHERE `Component_` = ''{0}''' -f $component)
Invoke-Query ('DELETE FROM `Component` WHERE `Component` = ''{0}''' -f $component)

$binary = $installer.CreateRecord(2)
$binary.GetType().InvokeMember('StringData', 'SetProperty', $null, $binary, @(1, 'UpgradeGuard'))
$binary.SetStream(2, $UpgradeDll)
Invoke-Query 'INSERT INTO `Binary` (`Name`, `Data`) VALUES (?, ?)' $binary
Invoke-Query 'INSERT INTO `CustomAction` (`Action`, `Type`, `Source`, `Target`) VALUES (''DisableLegacyCleanup'', 3073, ''UpgradeGuard'', ''DisableLegacyCleanup'')'
Invoke-Query 'INSERT INTO `InstallExecuteSequence` (`Action`, `Condition`, `Sequence`) VALUES (''DisableLegacyCleanup'', ''NOT Installed'', 1510)'
Invoke-Query 'INSERT INTO `InstallExecuteSequence` (`Action`, `Condition`, `Sequence`) VALUES (''InstallExecute'', ''NOT Installed'', 1520)'
Invoke-Query 'UPDATE `InstallExecuteSequence` SET `Sequence` = 1530, `Condition` = ''NOT Installed'' WHERE `Action` = ''RemoveExistingProducts'''

Invoke-Query 'INSERT INTO `CustomAction` (`Action`, `Type`, `Source`, `Target`) VALUES (''SaveShortcutIcon'', 65, ''UpgradeGuard'', ''SaveShortcutIcon'')'
Invoke-Query 'INSERT INTO `CustomAction` (`Action`, `Type`, `Source`, `Target`) VALUES (''RestoreShortcutIcon'', 3137, ''UpgradeGuard'', ''RestoreShortcutIcon'')'
Invoke-Query 'INSERT INTO `InstallExecuteSequence` (`Action`, `Condition`, `Sequence`) VALUES (''SaveShortcutIcon'', ''NOT Installed'', 1505)'
Invoke-Query 'INSERT INTO `InstallExecuteSequence` (`Action`, `Condition`, `Sequence`) VALUES (''RestoreShortcutIcon'', ''NOT Installed AND RestoreShortcutIcon'', 4510)'

# NuvioDV: the old product is now removed after costing, so a file with a lower version than the installed one
# would be skipped and then deleted. Copy every file whatever its version.
Invoke-Query 'INSERT INTO `Property` (`Property`, `Value`) VALUES (''REINSTALLMODE'', ''amus'')'

Invoke-Query 'INSERT INTO `CustomAction` (`Action`, `Type`, `Target`) VALUES (''RejectSharedFolder'', 19, ''Choose a dedicated folder named NuvioDV, for example C:\Program Files\NuvioDV.'')'
Invoke-Query 'INSERT INTO `InstallExecuteSequence` (`Action`, `Condition`, `Sequence`) VALUES (''RejectSharedFolder'', ''NOT Installed AND NOT (INSTALLDIR ~>> "\NuvioDV\")'', 1390)'

Assert-Value 'SELECT `Sequence` FROM `InstallExecuteSequence` WHERE `Action` = ''RemoveExistingProducts''' '1530'
if ((Invoke-Query 'SELECT `Action` FROM `InstallExecuteSequence`' | Where-Object { $_ -match 'RemoveFoldersEx' }) -or
    (Invoke-Query 'SELECT `Name` FROM `Registry`' | Where-Object { $_ -like 'RM_RF*' }) -or
    (Invoke-Query 'SELECT `FileName` FROM `RemoveFile` WHERE `FileName` IS NOT NULL')) {
    throw 'Unsafe Windows installer cleanup'
}

$database.Commit()
