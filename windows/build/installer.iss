; IranUnlocked Windows Installer — Inno Setup Script
; Version is injected at build time via /D flag

#ifndef AppVersion
  #define AppVersion "0.0.0"
#endif

[Setup]
AppId={{B7E3F2A1-4D5C-6E8F-9A0B-1C2D3E4F5A6B}
AppName=IranUnlocked
AppVersion={#AppVersion}
AppVerName=IranUnlocked v{#AppVersion}
AppPublisher=IranUnlocked
AppPublisherURL=https://t.me/IranUnlocked
DefaultDirName={autopf}\IranUnlocked
DefaultGroupName=IranUnlocked
OutputBaseFilename=IranUnlocked-Setup-{#AppVersion}
SetupIconFile=windows\icon.ico
UninstallDisplayIcon={app}\IranUnlocked.exe
Compression=lzma2/ultra64
SolidCompression=yes
PrivilegesRequired=admin
ArchitecturesAllowed=x64compatible
ArchitecturesInstallIn64BitMode=x64compatible
WizardStyle=modern
WizardSizePercent=110
DisableProgramGroupPage=yes
LicenseFile=
OutputDir=.
UsePreviousAppDir=yes
CloseApplications=force

[Code]
function InitializeSetup(): Boolean;
var
  OldVersion: String;
begin
  Result := True;
  if RegQueryStringValue(HKLM, 'Software\Microsoft\Windows\CurrentVersion\Uninstall\{B7E3F2A1-4D5C-6E8F-9A0B-1C2D3E4F5A6B}_is1', 'DisplayVersion', OldVersion) then
  begin
    if MsgBox('IranUnlocked v' + OldVersion + ' is already installed.' + #13#10 + #13#10 + 'Do you want to update to v{#AppVersion}?', mbConfirmation, MB_YESNO) = IDNO then
      Result := False;
  end;
end;

procedure CurStepChanged(CurStep: TSetupStep);
var
  ResultCode: Integer;
begin
  if CurStep = ssInstall then
  begin
    Exec('taskkill', '/F /IM IranUnlocked.exe', '', SW_HIDE, ewWaitUntilTerminated, ResultCode);
    Exec('taskkill', '/F /IM openvpn.exe', '', SW_HIDE, ewWaitUntilTerminated, ResultCode);
    Exec('taskkill', '/F /IM tun2socks.exe', '', SW_HIDE, ewWaitUntilTerminated, ResultCode);
  end;
end;

[Languages]
Name: "english"; MessagesFile: "compiler:Default.isl"

[Tasks]
Name: "desktopicon"; Description: "Create a desktop shortcut"; GroupDescription: "Additional icons:"

[Files]
; Main application
Source: "bin\IranUnlocked.exe"; DestDir: "{app}"; Flags: ignoreversion

; V2Ray / xray dependencies
Source: "bin\geoip.dat"; DestDir: "{app}"; Flags: ignoreversion
Source: "bin\geosite.dat"; DestDir: "{app}"; Flags: ignoreversion
Source: "bin\tun2socks.exe"; DestDir: "{app}"; Flags: ignoreversion
Source: "bin\wintun.dll"; DestDir: "{app}"; Flags: ignoreversion

; OpenVPN engine and dependencies
Source: "bin\openvpn.exe"; DestDir: "{app}"; Flags: ignoreversion
Source: "bin\openvpn.msi"; DestDir: "{app}"; Flags: ignoreversion
Source: "bin\tapctl.exe"; DestDir: "{app}"; Flags: ignoreversion skipifsourcedoesntexist

; OpenVPN DLLs (libssl, libcrypto, liblzo2, vcruntime, etc.)
Source: "bin\*.dll"; DestDir: "{app}"; Flags: ignoreversion; Excludes: "wintun.dll"

; Driver files
Source: "bin\drivers\*"; DestDir: "{app}\drivers"; Flags: ignoreversion skipifsourcedoesntexist recursesubdirs

[Icons]
Name: "{group}\IranUnlocked"; Filename: "{app}\IranUnlocked.exe"
Name: "{group}\Uninstall IranUnlocked"; Filename: "{uninstallexe}"
Name: "{autodesktop}\IranUnlocked"; Filename: "{app}\IranUnlocked.exe"; Tasks: desktopicon

[Run]
Filename: "{app}\IranUnlocked.exe"; Description: "Launch IranUnlocked"; Flags: nowait postinstall skipifsilent shellexec runascurrentuser

[UninstallRun]
; Kill running instances before uninstall
Filename: "taskkill"; Parameters: "/F /IM IranUnlocked.exe"; Flags: runhidden; RunOnceId: "KillApp"
Filename: "taskkill"; Parameters: "/F /IM openvpn.exe"; Flags: runhidden; RunOnceId: "KillOvpn"
Filename: "taskkill"; Parameters: "/F /IM tun2socks.exe"; Flags: runhidden; RunOnceId: "KillT2S"

[UninstallDelete]
Type: filesandordirs; Name: "{app}\log.txt"
Type: filesandordirs; Name: "{app}\config"
