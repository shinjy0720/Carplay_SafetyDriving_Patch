# MINI 카플레이 안심주행 패치 (CarPlay 안내음 패처)

BMW NBT EVO ID6 헤드유닛에서 **목적지 없이 CarPlay 내비를 쓸 때(안심주행) 안내음이 나오지 않는 문제**를, `Connectivity` 실행 파일의 명령어 하나(4바이트)를 바꿔 해결하는 Android 앱입니다. 휴대폰에서 헤드유닛에 SSH로 접속해 진단 → 백업 → 패치 → 검증 → 교체 → 재부팅까지 진행하고, 원본 복원도 할 수 있습니다.

연결 방식은 세 가지입니다.

| 방식 | 준비물 |
| --- | --- |
| 유선 | USB-이더넷 어댑터 + OBD-ENET 케이블 |
| **무선** | **Wi-Fi OBD(ENET) 어댑터** |
| 기본 네트워크 | 헤드유닛 IP를 직접 입력 |

> ⚠️ **위험 고지**: 헤드유닛 실행 파일을 바꾸는 작업이라 잘못되면 부팅되지 않을 수 있습니다. 모든 작업의 책임은 본인에게 있으며 차량 보증에 영향을 줄 수 있습니다. 원문의 방법은 BMW F33 LCI **1대에서 유선으로만** 검증되었고, **Wi-Fi OBD 어댑터 경로는 실차 검증 기록이 없습니다.** SSH를 여는 방법은 다루지 않습니다.

## 출처와 라이선스

- 패치 방법 원문: **PirouetteFlip**, [bmw-evo-id6-carplay-no-destination-voice](https://github.com/PirouetteFlip/bmw-evo-id6-carplay-no-destination-voice) — CC BY-NC-SA 4.0
- 화면 흐름 참고: CarPlay 안심주행 안내음 패처 v1.2.2 (CopyLeft)
- 이 프로젝트: [CC BY-NC-SA 4.0](https://creativecommons.org/licenses/by-nc-sa/4.0/). 비상업적 용도로만 쓸 수 있고, 출처를 표기해야 하며, 고친 버전도 같은 조건으로 공유해야 합니다.
- SSH 라이브러리: [mwiede/jsch](https://github.com/mwiede/jsch) (BSD 계열 라이선스)

## GitHub로 APK 만들기 (PC에 개발 도구 필요 없음)

저장소에 소스를 올리면 GitHub Actions가 APK를 자동으로 빌드합니다.

1. GitHub에서 **New repository**로 새 저장소를 만듭니다(Public/Private 모두 가능).
2. 이 폴더의 파일을 **전부** 올립니다. 웹에서 올릴 때는 저장소 화면의 **Add file → Upload files**에 폴더 안 내용을 끌어다 놓고 **Commit changes**.
   - `.github` 폴더는 숨김 폴더라 빠지기 쉽습니다. 업로드 후 저장소에 `.github/workflows/build.yml`이 보이는지 확인하세요. 없으면 **Actions** 탭 → **set up a workflow yourself** → 파일 이름을 `build.yml`로 하고 이 폴더의 `.github/workflows/build.yml` 내용을 붙여넣어 커밋하면 됩니다.
   - Git을 쓴다면: `git init && git add . && git commit -m init && git branch -M main && git remote add origin <저장소 주소> && git push -u origin main`
3. **Actions** 탭에서 *Build APK*가 실행됩니다(3~6분). 초록 체크가 뜨면 그 실행을 눌러 맨 아래 **Artifacts**의 `CarPlayVoicePatcher-apk`를 받습니다. zip 안에 APK와 SHA-256 파일이 있습니다(Artifacts는 90일 뒤 지워짐).
4. 휴대폰에서 APK를 열어 설치합니다. 처음이면 "출처를 알 수 없는 앱 설치"를 허용해야 합니다.
5. **다른 분들께 배포하려면** 저장소의 **Releases → Draft a new release**에서 태그를 `v1.0.0`처럼 `v`로 시작하게 만들어 게시하세요. 빌드가 끝나면 APK가 릴리스에 자동으로 첨부되어 고정 링크로 받을 수 있습니다.

빌드가 실패하면 Actions 실행 화면의 빨간 단계를 눌러 오류 전문을 확인하세요.

### 서명 키 설정 (배포한다면 권장)

키를 설정하지 않으면 빌드마다 임시 디버그 키로 서명됩니다. 이 경우 새 버전을 설치할 때 기존 앱을 지워야 하고(앱 폴더 백업도 함께 지워짐), 사용자가 누가 만든 APK인지 구분할 수 없습니다. 한 번 만들어 두면 계속 같은 키로 서명됩니다.

```bash
keytool -genkeypair -v -keystore release.jks -alias carplay -keyalg RSA -keysize 2048 -validity 10000
base64 -w0 release.jks > release.jks.b64     # macOS: base64 -i release.jks -o release.jks.b64
```

저장소 **Settings → Secrets and variables → Actions → New repository secret**에 네 개를 넣습니다.

| 이름 | 값 |
| --- | --- |
| `SIGNING_KEYSTORE_BASE64` | `release.jks.b64` 파일 내용 |
| `SIGNING_STORE_PASSWORD` | 키스토어 비밀번호 |
| `SIGNING_KEY_ALIAS` | `carplay` (위에서 정한 별칭) |
| `SIGNING_KEY_PASSWORD` | 키 비밀번호 |

`release.jks`는 저장소에 올리지 말고 안전한 곳에 보관하세요. 잃어버리면 같은 앱으로 업데이트할 수 없습니다.

## 사용법

1. **1 연결**: 시작 전 확인 두 항목을 체크하고 연결 방식을 고릅니다. 계정·비밀번호를 넣고 **연결**(IP를 비우면 자동 검색).
2. **2 진단**: Connectivity(약 7.5MB)를 휴대폰으로 받아 SHA-256과 패치 위치를 확인합니다. 원본이면 앱 폴더에 백업으로 저장됩니다. **백업 내보내기**로 다운로드 폴더 등에도 따로 저장해 두세요.
3. **3 패치**: USB 백업 여부를 고르고 **패치 적용**.
4. **4 마무리**: **패치 상태 확인** 후, 정차 상태에서 재부팅합니다(기존 도구의 재부팅 명령을 넣거나 볼륨 버튼 길게 누르기). 목적지 없이 CarPlay 내비를 띄워 안내음을 확인하고, 음악·전화·순정 내비도 확인하세요.
5. 문제가 있으면 **복원·도구**에서 차량 내부 백업(`Connectivity.orig`), 앱 백업, 또는 파일을 골라 복원합니다.

### 무선(Wi-Fi OBD 어댑터)으로 쓸 때

- 어댑터를 OBD 포트에 꽂고 시동(ACC)을 켠 뒤, 휴대폰을 **어댑터의 Wi-Fi에 먼저 연결**합니다. "인터넷 없음" 알림이 뜨면 **연결 유지**를 고르세요.
- 앱은 접속 소켓을 Wi-Fi 네트워크에 직접 묶습니다. 모바일 데이터가 켜져 있어도 접속이 LTE/5G로 빠지지 않습니다.
- 자동 검색은 휴대폰이 받은 Wi-Fi 대역과 `169.254.199.0/24`를 함께 찾습니다. 어댑터 설명서에 차량 쪽 주소 대역이 있으면 **추가 검색 대역**에 넣으세요(예: `192.168.16.`).
- **어댑터마다 헤드유닛 SSH(22번 포트)를 그대로 전달하는지 다릅니다.** 자동 검색에서 SSH 응답 호스트가 하나도 안 나오면 그 어댑터로는 어렵고, 유선을 써야 합니다.
- 작업 중에는 화면 켜짐 유지, Wi-Fi 절전 방지(Wi-Fi Lock), 포그라운드 서비스로 연결이 끊기는 것을 줄입니다. 휴대폰은 차 안에 두세요.

## 안전장치

- 원문에서 검증된 원본(SHA-256 `17a31d3c…6641d5f`)이 아니면 경고하고 한 번 더 묻습니다. 패턴이 두 곳 이상이거나 없으면 패치하지 않습니다.
- 실제 파일은 건드리지 않고 RAM(`/dev/shmem`)의 사본을 먼저 패치한 뒤, **사본 전체를 휴대폰으로 받아 SHA-256을 비교**합니다. 다르면 휴대폰에서 만든 패치본을 직접 보내고 다시 검증합니다.
- 이미 있는 `Connectivity.orig`가 현재 원본과 다르면(이전 펌웨어 백업일 수 있음) 덮어쓰지 않고 멈춥니다.
- 교체는 **스크립트 한 번**으로 실행합니다. `trap '' HUP`으로 연결이 끊겨도 헤드유닛에서 끝까지 실행되고, 결과 코드를 `/dev/shmem/t_swap_rc`에 남깁니다. 끊기면 재연결 후 **패치 상태 확인**으로 결과를 볼 수 있습니다.
- 교체 후 새 파일 전체 해시를 확인하고, 다르면 `Connectivity.orig`로 자동으로 되돌립니다.
- 재부팅 전에 라이브 파일이 온전한 원본 또는 패치본인지 확인하고, 아니면 재부팅을 막습니다.

## 검증 범위

- 패치 원리와 바이트·오프셋은 원문 그대로입니다.
- 앱의 진단·패치·교체·복원 로직은 가짜 헤드유닛 파일 구조(같은 경로, 같은 크기, 같은 패턴)에서 자동 테스트로 확인했습니다: 패치 시 정확히 4바이트만 바뀜, `.orig`/USB 백업 일치, `print` 미지원 시 직접 전송 경로, 다른 `.orig`가 있을 때 중단, 이미 패치된 파일 거부, `.orig`·휴대폰 파일 복원.
- **실제 헤드유닛, 실제 Wi-Fi OBD 어댑터에서는 테스트하지 않았습니다.** 실제 SSH 서버의 암호 방식이나 셸 차이로 접속·명령이 실패할 수 있습니다. 그때는 **로그 복사**로 로그를 남겨 확인하세요.

## 프로젝트 구조

```
app/src/main/java/com/evo6/carplayvoice/
  core/Patch.java      패치 상수, 파일 분석, sed -n l 출력 해석 (Android 의존성 없음)
  core/HuShell.java    SSH 명령 실행, 파일 받기/보내기
  core/Engine.java     진단·패치·교체·복원 절차
  NetTools.java        유선/Wi-Fi 네트워크 선택, 호스트 검색
  MainActivity.java    화면
  KeepAliveService.java 작업 중 절전 방지
.github/workflows/build.yml  APK 자동 빌드
```

## 앱 자동 업데이트

main 에 올릴 때마다 워크플로가 공개 릴리스로 발행합니다 — Android `app-android-v1.0.<번호>`(APK, 고정 서명 키일 때만), PC `app-pc-v1.0.<번호>`(Windows zip). 각각 최신 3개만 남깁니다. 공개 릴리스라 **로그인 없이** 받습니다.

- **Android**: 앱을 열면 새 버전을 확인해 맨 위에 "지금 업데이트"가 뜹니다. 누르면 APK 를 받아 SHA-256 으로 검증하고, 이 앱의 더 높은 버전인지(패키지 이름·버전 코드) 확인한 뒤 안드로이드 설치 화면으로 넘깁니다. 처음 한 번은 이 앱의 "출처를 알 수 없는 앱 설치" 허용이 필요합니다. "↺ 복원·도구" 탭에서 직접 확인할 수도 있습니다.
- **PC**: 프로그램을 열면 확인해 "지금 업데이트"가 뜹니다. 누르면 zip 을 받아 검증·압축 해제하고, 프로그램이 닫히면 배치 파일이 새 파일로 덮어쓴 뒤 다시 실행합니다. 설치된 exe 로 실행할 때만 동작합니다(쓰기 가능한 폴더에 풀어 두세요).
- 이 기능은 이 기능이 들어간 버전부터 동작합니다(그 전 버전은 한 번 직접 받아 설치).
