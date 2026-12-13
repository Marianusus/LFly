; LFly's Windows installer: LFly-VERSION-windows-x64-setup.exe. Built on the Windows runner after
; `cargo build --release` and `cargo build --release -p lfly-web`, from desktop/native:
;   makensis /DVERSION=0.2.0 tools\windows-installer.nsi
; It installs for the current user only (no administrator prompt) into %LOCALAPPDATA%\Programs\LFly,
; with lfly-web.exe next to lfly.exe where the app looks for it, a Start menu and a desktop
; shortcut, and an uninstaller listed in Windows' Apps. Installing a newer one over it updates it.

Unicode true
!ifndef VERSION
  !define VERSION "0.0.0"
!endif

Name "LFly"
OutFile "..\target\release\windows\LFly-${VERSION}-windows-x64-setup.exe"
InstallDir "$LOCALAPPDATA\Programs\LFly"
RequestExecutionLevel user
SetCompressor /SOLID lzma
Icon "..\..\app\src-tauri\icons\icon.ico"
UninstallIcon "..\..\app\src-tauri\icons\icon.ico"
BrandingText "LFly ${VERSION}"

!include "MUI2.nsh"
!define MUI_ICON "..\..\app\src-tauri\icons\icon.ico"
!define MUI_UNICON "..\..\app\src-tauri\icons\icon.ico"
!define MUI_FINISHPAGE_RUN "$INSTDIR\lfly.exe"
!insertmacro MUI_PAGE_DIRECTORY
!insertmacro MUI_PAGE_INSTFILES
!insertmacro MUI_PAGE_FINISH
!insertmacro MUI_UNPAGE_CONFIRM
!insertmacro MUI_UNPAGE_INSTFILES
!insertmacro MUI_LANGUAGE "Italian"
!insertmacro MUI_LANGUAGE "English"
!insertmacro MUI_LANGUAGE "Romanian"

!define UNINSTALL_KEY "Software\Microsoft\Windows\CurrentVersion\Uninstall\LFly"

Section "LFly"
  ; A running LFly would keep its files locked.
  nsExec::Exec 'taskkill /IM lfly.exe /F'
  SetOutPath "$INSTDIR"
  File "..\target\release\lfly.exe"
  File "..\target\release\lfly-web.exe"
  File "/oname=lfly.ico" "..\..\app\src-tauri\icons\icon.ico"
  WriteUninstaller "$INSTDIR\Uninstall.exe"
  CreateShortcut "$SMPROGRAMS\LFly.lnk" "$INSTDIR\lfly.exe" "" "$INSTDIR\lfly.ico"
  CreateShortcut "$DESKTOP\LFly.lnk" "$INSTDIR\lfly.exe" "" "$INSTDIR\lfly.ico"
  WriteRegStr HKCU "${UNINSTALL_KEY}" "DisplayName" "LFly"
  WriteRegStr HKCU "${UNINSTALL_KEY}" "DisplayVersion" "${VERSION}"
  WriteRegStr HKCU "${UNINSTALL_KEY}" "Publisher" "LFly"
  WriteRegStr HKCU "${UNINSTALL_KEY}" "DisplayIcon" "$INSTDIR\lfly.ico"
  WriteRegStr HKCU "${UNINSTALL_KEY}" "InstallLocation" "$INSTDIR"
  WriteRegStr HKCU "${UNINSTALL_KEY}" "UninstallString" '"$INSTDIR\Uninstall.exe"'
  WriteRegDWORD HKCU "${UNINSTALL_KEY}" "NoModify" 1
  WriteRegDWORD HKCU "${UNINSTALL_KEY}" "NoRepair" 1
SectionEnd

Section "Uninstall"
  nsExec::Exec 'taskkill /IM lfly.exe /F'
  Delete "$INSTDIR\lfly.exe"
  Delete "$INSTDIR\lfly-web.exe"
  Delete "$INSTDIR\lfly.ico"
  Delete "$INSTDIR\Uninstall.exe"
  RMDir "$INSTDIR"
  Delete "$SMPROGRAMS\LFly.lnk"
  Delete "$DESKTOP\LFly.lnk"
  DeleteRegKey HKCU "${UNINSTALL_KEY}"
SectionEnd
