; makensis -DVERSION=<1.5.0> -DBIN=<folder with eco.exe and WebView2Loader.dll> -DOUT=<Eco-Setup.exe> eco.nsi
; Eco updates itself by opening this with /S /UPDATE as it closes: nothing is shown and the shortcuts stay as they are.
Unicode true
!include MUI2.nsh
!include LogicLib.nsh
!include FileFunc.nsh
Name "Eco"
OutFile "${OUT}"
; Only for the person installing it, so no administrator rights are needed.
RequestExecutionLevel user
InstallDir "$LOCALAPPDATA\Programs\Eco"
SetCompressor /SOLID lzma
VIProductVersion "${VERSION}.0"
VIAddVersionKey "ProductName" "Eco"
VIAddVersionKey "FileDescription" "Instalador de Eco"
VIAddVersionKey "FileVersion" "${VERSION}"
VIAddVersionKey "LegalCopyright" ""
; Not "Eco.exe": Discord takes it for a game that is also called Eco.
!define EXE "EcoSonidos.exe"
!define KEY "Software\Microsoft\Windows\CurrentVersion\Uninstall\Eco"
!define WEBVIEW "Microsoft\EdgeUpdate\Clients\{F3017226-FE2A-4295-8BDF-00C3A9A7E4C5}"
!define MUI_ICON "..\app\icons\icon.ico"
!define MUI_UNICON "..\app\icons\icon.ico"
!define MUI_FINISHPAGE_RUN "$INSTDIR\${EXE}"
!define MUI_FINISHPAGE_RUN_TEXT "$(OPEN_ECO)"
!insertmacro MUI_PAGE_INSTFILES
!insertmacro MUI_PAGE_FINISH
!insertmacro MUI_UNPAGE_CONFIRM
!insertmacro MUI_UNPAGE_INSTFILES
; The first one is used when Windows speaks none of them.
!insertmacro MUI_LANGUAGE "English"
!insertmacro MUI_LANGUAGE "Spanish"
!insertmacro MUI_LANGUAGE "SpanishInternational"
!insertmacro MUI_LANGUAGE "PortugueseBR"
!insertmacro MUI_LANGUAGE "Portuguese"
!insertmacro MUI_LANGUAGE "French"
!insertmacro MUI_LANGUAGE "Italian"
!insertmacro MUI_LANGUAGE "German"
!macro Say NAME EN ES PT FR IT DE
  LangString ${NAME} ${LANG_ENGLISH} "${EN}"
  LangString ${NAME} ${LANG_SPANISH} "${ES}"
  LangString ${NAME} ${LANG_SPANISHINTERNATIONAL} "${ES}"
  LangString ${NAME} ${LANG_PORTUGUESEBR} "${PT}"
  LangString ${NAME} ${LANG_PORTUGUESE} "${PT}"
  LangString ${NAME} ${LANG_FRENCH} "${FR}"
  LangString ${NAME} ${LANG_ITALIAN} "${IT}"
  LangString ${NAME} ${LANG_GERMAN} "${DE}"
!macroend
!insertmacro Say OPEN_ECO "Open Eco" "Abrir Eco" "Abrir o Eco" "Ouvrir Eco" "Apri Eco" "Eco öffnen"
!insertmacro Say IS_OPEN "Eco is open. Close it and press Retry." "Eco está abierto. Ciérralo y pulsa Reintentar." "O Eco está aberto. Feche-o e clique em Repetir." "Eco est ouvert. Ferme-le et clique sur Réessayer." "Eco è aperto. Chiudilo e premi Riprova." "Eco ist geöffnet. Schließe es und klicke auf Wiederholen."
!insertmacro Say NO_WEBVIEW "This Windows lacks WebView2, a free Microsoft component that Eco needs.$\n$\nOpen its download page?" "A este Windows le falta WebView2, un componente gratuito de Microsoft que Eco necesita.$\n$\n¿Abrir su página de descarga?" "Falta neste Windows o WebView2, um componente gratuito da Microsoft de que o Eco precisa.$\n$\nAbrir a página de download?" "Il manque à ce Windows WebView2, un composant gratuit de Microsoft dont Eco a besoin.$\n$\nOuvrir sa page de téléchargement ?" "A questo Windows manca WebView2, un componente gratuito di Microsoft necessario a Eco.$\n$\nAprire la pagina di download?" "Diesem Windows fehlt WebView2, eine kostenlose Microsoft-Komponente, die Eco benötigt.$\n$\nDownloadseite öffnen?"
!insertmacro Say DELETE_ALL "Also delete the sounds copied to this computer?$\n$\nThose on the phone are not touched." "¿Borrar también los sonidos copiados en este ordenador?$\n$\nLos del móvil no se tocan." "Apagar também os sons copiados para este computador?$\n$\nOs do celular não são alterados." "Supprimer aussi les sons copiés sur cet ordinateur ?$\n$\nCeux du téléphone ne sont pas touchés." "Eliminare anche i suoni copiati su questo computer?$\n$\nQuelli sul telefono non si toccano." "Auch die auf diesen Computer kopierten Sounds löschen?$\n$\nDie auf dem Handy bleiben unberührt."

; A program that is open cannot be deleted, so this ends when Eco has closed.
!macro DeleteWhenClosed FILE
  StrCpy $1 0
  ${Do}
    ClearErrors
    ${IfNot} ${FileExists} "${FILE}"
      ${ExitDo}
    ${EndIf}
    Delete "${FILE}"
    ${IfNot} ${Errors}
      ${ExitDo}
    ${EndIf}
    ${If} ${Silent}
    ${AndIf} $1 < 60
      IntOp $1 $1 + 1
      Sleep 500
      ${Continue}
    ${EndIf}
    MessageBox MB_RETRYCANCEL|MB_ICONINFORMATION "$(IS_OPEN)" /SD IDCANCEL IDRETRY +4
    Delete "$INSTDIR\Eco.new"
    SetErrorLevel 2
    Abort
  ${Loop}
!macroend

Section
  SetOutPath "$INSTDIR"
  ; The new one is complete on the disk before the old one goes, so there is always one that works.
  ClearErrors
  File "/oname=Eco.new" "${BIN}/eco.exe"
  ${If} ${Errors}
    SetErrorLevel 2
    Abort
  ${EndIf}
  !insertmacro DeleteWhenClosed "$INSTDIR\Eco.exe"
  !insertmacro DeleteWhenClosed "$INSTDIR\${EXE}"
  Rename "$INSTDIR\Eco.new" "$INSTDIR\${EXE}"
  File "${BIN}/WebView2Loader.dll"
  WriteUninstaller "$INSTDIR\Desinstalar.exe"
  ${GetParameters} $0
  ClearErrors
  ${GetOptions} $0 "/UPDATE" $1
  ${If} ${Errors}
    CreateShortcut "$SMPROGRAMS\Eco.lnk" "$INSTDIR\${EXE}"
    CreateShortcut "$DESKTOP\Eco.lnk" "$INSTDIR\${EXE}"
    ; Up to 1.4 the program had another name, and what was pinned to the taskbar still looks for it.
    StrCpy $0 "$APPDATA\Microsoft\Internet Explorer\Quick Launch\User Pinned\TaskBar\Eco.lnk"
    ${If} ${FileExists} "$0"
      CreateShortcut "$0" "$INSTDIR\${EXE}"
    ${EndIf}
  ${EndIf}
  WriteRegStr HKCU "${KEY}" "DisplayName" "Eco"
  WriteRegStr HKCU "${KEY}" "DisplayVersion" "${VERSION}"
  WriteRegStr HKCU "${KEY}" "DisplayIcon" "$INSTDIR\${EXE}"
  WriteRegStr HKCU "${KEY}" "UninstallString" '"$INSTDIR\Desinstalar.exe"'
  WriteRegDWORD HKCU "${KEY}" "NoModify" 1
  WriteRegDWORD HKCU "${KEY}" "NoRepair" 1
  ; Windows 10 and 11 normally include WebView2, which draws the window.
  ReadRegStr $0 HKLM "SOFTWARE\WOW6432Node\${WEBVIEW}" "pv"
  ${If} $0 == ""
    ReadRegStr $0 HKCU "Software\${WEBVIEW}" "pv"
  ${EndIf}
  ${If} $0 == ""
    MessageBox MB_YESNO|MB_ICONQUESTION "$(NO_WEBVIEW)" /SD IDNO IDNO +2
    ExecShell "open" "https://developer.microsoft.com/microsoft-edge/webview2/"
  ${EndIf}
SectionEnd

Section "Uninstall"
  !insertmacro DeleteWhenClosed "$INSTDIR\${EXE}"
  Delete "$INSTDIR\WebView2Loader.dll"
  Delete "$INSTDIR\Desinstalar.exe"
  RMDir "$INSTDIR"
  Delete "$SMPROGRAMS\Eco.lnk"
  Delete "$DESKTOP\Eco.lnk"
  DeleteRegKey HKCU "${KEY}"
  RMDir /r "$LOCALAPPDATA\app.eco.desktop\update"
  MessageBox MB_YESNO|MB_ICONQUESTION|MB_DEFBUTTON2 "$(DELETE_ALL)" /SD IDNO IDNO +3
  RMDir /r "$APPDATA\app.eco.desktop"
  RMDir /r "$LOCALAPPDATA\app.eco.desktop"
SectionEnd
