[Setup]
AppId={{9F2FB22D-AD0B-4F02-B9D4-482B27EB0E7E}
AppName=静阅
AppVersion={#AppVersion}
VersionInfoVersion={#AppVersion}
VersionInfoProductVersion={#AppVersion}
DefaultDirName={localappdata}\Programs\JingYue
DisableDirPage=no
UsePreviousAppDir=yes
AlwaysShowDirOnReadyPage=yes
DefaultGroupName=静阅
UninstallDisplayIcon={app}\JingYue.exe
ArchitecturesAllowed=x64os
ArchitecturesInstallIn64BitMode=x64os
MinVersion=10.0
PrivilegesRequired=lowest
DisableProgramGroupPage=yes
SetupIconFile=jingyue.ico
OutputDir={#OutputDir}
OutputBaseFilename=JingYue-{#AppVersion}-x64
Compression=lzma2/fast
SolidCompression=yes
WizardStyle=modern
CloseApplications=yes
CloseApplicationsFilter=*.exe,*.dll,*.jar

[Languages]
#ifdef ChineseTranslation
Name: "chinesesimplified"; MessagesFile: "{#ChineseTranslation}"
#endif
Name: "english"; MessagesFile: "compiler:Default.isl"

[Files]
Source: "{#ImageDir}\*"; DestDir: "{app}"; Flags: ignoreversion recursesubdirs createallsubdirs

[Icons]
Name: "{autoprograms}\静阅"; Filename: "{app}\JingYue.exe"

[Run]
Filename: "{app}\JingYue.exe"; Description: "{cm:LaunchProgram,静阅}"; Flags: nowait postinstall skipifsilent
