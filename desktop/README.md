# MINI 카플레이 안심주행 패치 — PC(Windows) 버전

안드로이드 앱과 **같은 핵심 로직**(진단 → 백업 → 패치 → 검증 → 재부팅 / 복원)을 쓰는 데스크톱 버전입니다.
Swing UI + 일반 소켓으로 동작하며, 안드로이드 네트워크 코드 대신 `desktop/`의 코드만 다릅니다.

## 받기 / 실행
1. GitHub의 **Actions → Build Windows EXE** 최신 실행에서 `MINI-CarPlay-SafeDrive-Patch-windows` 아티팩트(zip)를 받습니다.
   (태그 `v*` 를 올리면 Releases 에도 올라갑니다.)
2. 압축을 풀고 폴더 안의 **`MINI-CarPlay-SafeDrive-Patch.exe`** 를 실행합니다.
   - Java 설치 불필요 — 전용 런타임이 함께 들어 있습니다(app-image 방식).
   - 최초 실행 시 Windows SmartScreen 경고가 뜨면 "추가 정보 → 실행"을 누르세요(서명되지 않은 빌드).

## 쓰는 법 (앱과 동일)
- **1 연결**: SSH는 다른 도구로 미리 열어 둔 상태여야 합니다. IP를 비우면 자동 검색합니다.
- **2 진단 → 3 패치 → 4 마무리(재부팅)**, 문제 시 **복원·도구**.
- 설정(IP/계정/비밀번호)은 사용자 폴더(`~/.mini-carplay-patch`)와 Windows 사용자 환경설정에 저장됩니다.

## 소스 구성
- `app/src/main/java/com/evo6/carplayvoice/core/*` — 공용 핵심(Patch/HuShell/Engine/DiagReset), 안드로이드 의존 없음
- `app/src/main/java/com/evo6/carplayvoice/SshKeys.java` — 공용(키 로그인)
- `desktop/src/main/java/com/evo6/carplayvoice/desktop/DesktopNet.java` — PC용 네트워크(일반 소켓)
- `desktop/src/main/java/com/evo6/carplayvoice/desktop/DesktopMain.java` — Swing UI

빌드는 `.github/workflows/desktop.yml` (windows-latest + `jpackage --type app-image`) 가 담당합니다.

Made by 'I Love Mini' Musthav · 패치 방법 원문: PirouetteFlip (CC BY-NC-SA 4.0)
