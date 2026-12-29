; Added to the installer and uninstaller that electron-builder generates.
!include LogicLib.nsh

LangString dfDataTitle 1036 "Données personnelles"
LangString dfDataTitle 1033 "Personal data"
LangString dfDataText 1036 "Choisissez ce qu’il faut conserver."
LangString dfDataText 1033 "Choose what to keep."
LangString dfDataCheck 1036 "Supprimer aussi mes données DarkFlix (liste, reprise, réglages, jeton)"
LangString dfDataCheck 1033 "Also delete my DarkFlix data (list, progress, settings, token)"

; The app installs for the current user only: no page asking for whom.
!macro customInstallMode
  StrCpy $isForceCurrentInstall "1"
!macroend

!macro customWelcomePage
  !insertmacro skipPageIfUpdated
  !insertmacro MUI_PAGE_WELCOME
!macroend

!macro customUnWelcomePage
  !insertmacro MUI_UNPAGE_WELCOME
  Var dfDeleteData
  Var dfDeleteCheck
  UninstPage custom un.dfDataPage un.dfDataLeave
  Function un.dfDataPage
    ; An update runs the old uninstaller: it asks nothing and keeps everything.
    ${if} ${isUpdated}
      Abort
    ${endif}
    !insertmacro MUI_HEADER_TEXT "$(dfDataTitle)" "$(dfDataText)"
    nsDialogs::Create 1018
    Pop $0
    ${NSD_CreateCheckbox} 0u 10u 100% 24u "$(dfDataCheck)"
    Pop $dfDeleteCheck
    nsDialogs::Show
  FunctionEnd
  Function un.dfDataLeave
    ${NSD_GetState} $dfDeleteCheck $dfDeleteData
  FunctionEnd
!macroend

!macro customUnInstall
  ${ifNot} ${isUpdated}
    ${if} $dfDeleteData == ${BST_CHECKED}
      RMDir /r "$LOCALAPPDATA\DarkFlix"
    ${endif}
  ${endif}
!macroend
