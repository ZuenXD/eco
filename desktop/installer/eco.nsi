; makensis -DBIN=<folder with eco.exe and WebView2Loader.dll> -DOUT=<Eco-Setup.exe> eco.nsi
Unicode true
!include MUI2.nsh
!include LogicLib.nsh
Name "Eco"
OutFile "${OUT}"
; Only for the person installing it, so no administrator rights are needed.
RequestExecutionLevel user
InstallDir "$LOCALAPPDATA\Programs\Eco"
SetCompressor /SOLID lzma
VIProductVersion "1.2.0.0"
VIAddVersionKey "ProductName" "Eco"
VIAddVersionKey "FileDescription" "Instalador de Eco"
VIAddVersionKey "FileVersion" "1.2.0"
VIAddVersionKey "LegalCopyright" ""
!define KEY "Software\Microsoft\Windows\CurrentVersion\Uninstall\Eco"
!define WEBVIEW "Microsoft\EdgeUpdate\Clients\{F3017226-FE2A-4295-8BDF-00C3A9A7E4C5}"
!define MUI_ICON "..\app\icons\icon.ico"
!define MUI_UNICON "..\app\icons\icon.ico"
!define MUI_FINISHPAGE_RUN "$INSTDIR\Eco.exe"
!define MUI_FINISHPAGE_RUN_TEXT "Abrir Eco"
!insertmacro MUI_PAGE_INSTFILES
!insertmacro MUI_PAGE_FINISH
!insertmacro MUI_UNPAGE_CONFIRM
!insertmacro MUI_UNPAGE_INSTFILES
!insertmacro MUI_LANGUAGE "Spanish"

!macro WaitUntilClosed
  ${Do}
    ClearErrors
    ${IfNot} ${FileExists} "$INSTDIR\Eco.exe"
      ${ExitDo}
    ${EndIf}
    Delete "$INSTDIR\Eco.exe"
    ${IfNot} ${Errors}
      ${ExitDo}
    ${EndIf}
    MessageBox MB_RETRYCANCEL|MB_ICONINFORMATION "Eco está abierto. Ciérralo y pulsa Reintentar." /SD IDCANCEL IDRETRY +2
    Abort
  ${Loop}
!macroend

Section
  !insertmacro WaitUntilClosed
  SetOutPath "$INSTDIR"
  File "/oname=Eco.exe" "${BIN}/eco.exe"
  File "${BIN}/WebView2Loader.dll"
  WriteUninstaller "$INSTDIR\Desinstalar.exe"
  CreateShortcut "$SMPROGRAMS\Eco.lnk" "$INSTDIR\Eco.exe"
  CreateShortcut "$DESKTOP\Eco.lnk" "$INSTDIR\Eco.exe"
  WriteRegStr HKCU "${KEY}" "DisplayName" "Eco"
  WriteRegStr HKCU "${KEY}" "DisplayVersion" "1.2.0"
  WriteRegStr HKCU "${KEY}" "DisplayIcon" "$INSTDIR\Eco.exe"
  WriteRegStr HKCU "${KEY}" "UninstallString" '"$INSTDIR\Desinstalar.exe"'
  WriteRegDWORD HKCU "${KEY}" "NoModify" 1
  WriteRegDWORD HKCU "${KEY}" "NoRepair" 1
  ; Windows 10 and 11 normally include WebView2, which draws the window.
  ReadRegStr $0 HKLM "SOFTWARE\WOW6432Node\${WEBVIEW}" "pv"
  ${If} $0 == ""
    ReadRegStr $0 HKCU "Software\${WEBVIEW}" "pv"
  ${EndIf}
  ${If} $0 == ""
    MessageBox MB_YESNO|MB_ICONQUESTION "A este Windows le falta WebView2, un componente gratuito de Microsoft que Eco necesita.$\n$\n¿Abrir su página de descarga?" /SD IDNO IDNO +2
    ExecShell "open" "https://developer.microsoft.com/microsoft-edge/webview2/"
  ${EndIf}
SectionEnd

Section "Uninstall"
  !insertmacro WaitUntilClosed
  Delete "$INSTDIR\WebView2Loader.dll"
  Delete "$INSTDIR\Desinstalar.exe"
  RMDir "$INSTDIR"
  Delete "$SMPROGRAMS\Eco.lnk"
  Delete "$DESKTOP\Eco.lnk"
  DeleteRegKey HKCU "${KEY}"
  MessageBox MB_YESNO|MB_ICONQUESTION|MB_DEFBUTTON2 "¿Borrar también los sonidos copiados en este ordenador?$\n$\nLos del móvil no se tocan." /SD IDNO IDNO +3
  RMDir /r "$APPDATA\app.eco.desktop"
  RMDir /r "$LOCALAPPDATA\app.eco.desktop"
SectionEnd
