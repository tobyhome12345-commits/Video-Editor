; Makes Setup.exe with Inno Setup. The workflow passes the version and the folder with the finished app.
#ifndef Version
  #define Version "1.0.0"
#endif
#ifndef App
  #define App "..\build\compose\binaries\main\app\SkyGrade"
#endif

[Setup]
; Never change this: it's how Windows knows that a new version replaces the old one.
AppId={{6B0E2F0A-6C1D-4B52-9D0B-2F7C3E51A9D4}
AppName=SkyGrade
AppVersion={#Version}
AppVerName=SkyGrade {#Version}
AppPublisher=SkyGrade
AppPublisherURL=https://github.com/tobyhome12345-commits/Video-Editor
VersionInfoVersion={#Version}
; Just for this user, so it needs no administrator password.
PrivilegesRequired=lowest
DefaultDirName={autopf}\SkyGrade
DisableProgramGroupPage=yes
DisableDirPage=auto
LicenseFile=..\..\LICENSE
ArchitecturesAllowed=x64compatible
ArchitecturesInstallIn64BitMode=x64compatible
MinVersion=10.0.17763
OutputDir=..\build\installer
OutputBaseFilename=SkyGrade-Setup
SetupIconFile=SkyGrade.ico
UninstallDisplayIcon={app}\SkyGrade.exe
UninstallDisplayName=SkyGrade
WizardStyle=modern
Compression=lzma2/max
SolidCompression=yes
CloseApplications=yes

[Tasks]
Name: "desktopicon"; Description: "Put SkyGrade on the desktop"; Flags: unchecked

[InstallDelete]
; Files from an older version that the new one doesn't have any more.
Type: filesandordirs; Name: "{app}\app"
Type: filesandordirs; Name: "{app}\runtime"

[Files]
Source: "{#App}\*"; DestDir: "{app}"; Flags: ignoreversion recursesubdirs createallsubdirs

[Icons]
Name: "{autoprograms}\SkyGrade"; Filename: "{app}\SkyGrade.exe"
Name: "{autodesktop}\SkyGrade"; Filename: "{app}\SkyGrade.exe"; Tasks: desktopicon

[Registry]
; Adds SkyGrade to "Open with" for videos, without taking over anything.
Root: HKA; Subkey: "Software\Classes\Applications\SkyGrade.exe"; ValueType: string; ValueName: "FriendlyAppName"; ValueData: "SkyGrade"; Flags: uninsdeletekey
Root: HKA; Subkey: "Software\Classes\Applications\SkyGrade.exe\shell\open\command"; ValueType: string; ValueData: """{app}\SkyGrade.exe"" ""%1"""; Flags: uninsdeletekey
Root: HKA; Subkey: "Software\Classes\Applications\SkyGrade.exe\SupportedTypes"; ValueType: string; ValueName: ".mp4"; ValueData: ""
Root: HKA; Subkey: "Software\Classes\Applications\SkyGrade.exe\SupportedTypes"; ValueType: string; ValueName: ".mov"; ValueData: ""
Root: HKA; Subkey: "Software\Classes\.mp4\OpenWithList\SkyGrade.exe"; Flags: uninsdeletekey
Root: HKA; Subkey: "Software\Classes\.mov\OpenWithList\SkyGrade.exe"; Flags: uninsdeletekey

[Run]
Filename: "{app}\SkyGrade.exe"; Description: "Open SkyGrade"; Flags: nowait postinstall skipifsilent

[Code]
{ LUTs, settings and the log. Exported videos are never touched. }
procedure CurUninstallStepChanged(Step: TUninstallStep);
var
  Data: String;
begin
  Data := ExpandConstant('{localappdata}\SkyGrade\Data');
  if (Step = usPostUninstall) and DirExists(Data) then
    if SuppressibleMsgBox('Also delete your imported LUTs and settings? Your videos stay either way.', mbConfirmation, MB_YESNO or MB_DEFBUTTON2, IDNO) = IDYES then
      DelTree(Data, True, True, True);
end;
