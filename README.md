# DroidPort

**같은 Tailnet에 연결된 브라우저에서 Android 화면을 보고 조작하세요.** Android에는 DroidPort 하나만 설치하면 됩니다. iPhone에서는 Tailscale을 켜고 카메라로 QR 코드를 스캔하면 Safari에서 접속할 수 있습니다. PC, 루팅, USB 디버깅, Shizuku가 필요하지 않습니다.

[**Android APK 다운로드**](https://github.com/dog-central/DroidPort/releases/download/v0.1.0-alpha.4/DroidPort-v0.1.0-alpha.4-arm64-v8a.apk) · [릴리스 노트와 체크섬](https://github.com/dog-central/DroidPort/releases/tag/v0.1.0-alpha.4) · [문제 해결](#troubleshooting) · [소스에서 빌드](#build)

> **v0.1.0-alpha.4 · 테스트용 프리릴리스**
>
> Android 10 이상, 64비트 ARM 기기용입니다. 상시 접속을 켜도 화면 공유를 새로 시작할 때는 Android에서 직접 승인해야 합니다. 장시간 무인 운용이나 민감한 정보가 표시되는 기기에는 권장하지 않습니다.

## 무엇을 할 수 있나요?

| 기능 | 동작 |
| --- | --- |
| 화면과 소리 | WebRTC로 H.264 영상과 선택한 기기 내부 소리(Opus)를 전송합니다. |
| 터치 | 탭, 길게 누르기, 직선 드래그, 스와이프를 지원합니다. |
| 시스템 버튼 | 전원 메뉴, 미디어 볼륨, 뒤로, 홈, 최근 앱을 조작합니다. 버튼 묶음은 숨겼다가 다시 표시할 수 있습니다. |
| 인증 | 공유할 때마다 비밀번호를 정합니다. 한 번에 한 기기만 접속합니다. |
| 상시 접속 | 화면 공유 전에도 Tailnet에서 대기 페이지를 열 수 있습니다. |
| 연결 복구 | 연결 상태를 점검하고 일시적인 장애가 발생하면 재연결을 시도합니다. |

## 1. 준비와 설치

> [!WARNING]
> **Google Play Protect가 APK 설치를 차단할 수 있습니다.** DroidPort는 원격 터치와 시스템 버튼 조작에 Android 접근성 서비스를 사용합니다. 일부 지역에서는 GitHub처럼 웹에서 직접 내려받은 APK에 이 서비스가 포함되어 있으면 설치가 차단될 수 있습니다. 차단되면 설치를 중단하고 Play Protect를 켜 둔 상태로 [Google의 경고 문구별 안내](https://developers.google.com/android/play-protect/warning-dev-guidance?hl=ko)를 확인하세요.
>
> **설치 후 접근성 설정에서 ‘제한된 설정’이 표시되는 경우**에는 Android가 민감한 권한의 활성화를 제한한 것입니다. 화면과 소리만 공유하려면 접근성 권한을 허용할 필요가 없습니다. **원격 제어**를 끈 채로 공유하세요. [Android의 제한된 설정 안내](https://support.google.com/android/answer/12623953?hl=ko)

| 역할 | 준비물 |
| --- | --- |
| 화면을 공유할 Android | Android 10(API 29) 이상, `arm64-v8a`, IPv4 연결, DroidPort APK |
| 접속할 iPhone | [Tailscale](https://apps.apple.com/app/tailscale/id1470499037)과 Safari |
| 접속할 PC | [Tailscale](https://tailscale.com/download)과 WebRTC·H.264 지원 브라우저 |

1. Android에서 [프리릴리스](https://github.com/dog-central/DroidPort/releases/tag/v0.1.0-alpha.4)의 **Assets**를 열고 `DroidPort-v0.1.0-alpha.4-arm64-v8a.apk`를 받습니다. `Source code` 압축 파일은 개발용입니다.
2. 파일의 SHA-256을 릴리스의 `SHA256SUMS`와 대조합니다. PC에서 확인하는 방법은 [아래](#verify)를 참고하세요.
3. Android에서 APK를 열어 설치합니다. 설치 출처 권한이 필요한 경우 파일을 연 앱에만 허용하고 설치가 끝나면 다시 끕니다. 조직의 관리 정책으로 설치가 차단되면 관리자에게 문의하세요.
4. iPhone 또는 PC에서 Tailscale에 로그인하고 연결을 켭니다. 공유할 Android에는 DroidPort에 내장된 Tailscale 노드가 사용됩니다.

**이전에 직접 빌드한 경우** 개발용 APK와 공개 APK의 패키지 이름은 `org.dogcentral.droidport`로 같지만 서명 키는 다릅니다. 서명 불일치로 업데이트할 수 없다면 기존 앱을 유지하거나, 설정과 기기 등록 정보가 삭제된다는 점을 확인한 뒤 기존 앱을 제거하고 공개 APK를 설치하세요. 새로 설치하면 Tailnet 등록과 권한 설정을 다시 해야 합니다.

## 2. 처음 연결하기

### Android에서

1. DroidPort를 열고 **Tailnet 연결 → Tailscale 로그인**을 누릅니다. 브라우저에서 접속 기기와 같은 Tailnet을 선택하고 `droidport` 노드를 등록합니다. 기기 승인 정책이 있는 경우 관리자 승인이 필요합니다.
2. 앱으로 돌아와 **Tailnet** 옆에 주소가 표시되는지 확인합니다. 이 주소는 내장 노드 전용입니다.
3. **비밀번호 보호**를 켜 둔 상태로 이번 공유에 사용할 10자 이상의 고유한 비밀번호를 입력합니다. 다른 계정의 비밀번호를 재사용하지 마세요.
4. 처음에는 화면만 보며 연결을 확인하는 것을 권장합니다. 소리나 조작이 필요하면 공유 전에 **기기 내부 소리** 또는 **원격 제어**를 켜고 필요한 권한을 승인합니다.
5. **화면 공유 시작**을 누릅니다. Android가 캡처 범위를 묻는 경우 원격 제어에는 전체 화면을 선택하세요. 화면에 표시된 HTTPS 주소와 QR 코드를 확인합니다.
6. 주소를 다른 기기로 보내려면 QR 코드 아래의 **링크 복사**를 누릅니다. 상시 접속 중에는 공유를 시작하기 전에도 대기 주소 아래에서 복사할 수 있습니다. **링크 복사됨**이 표시되면 클립보드에 접속 주소가 저장된 것입니다. 비밀번호와 세션 토큰은 포함되지 않습니다.

### iPhone 또는 PC에서

1. iPhone 카메라로 QR 코드를 스캔하거나 브라우저 주소창에 **앱에 표시된 HTTPS 주소 전체**를 입력합니다. 포트 `:8443`을 포함하세요. QR 코드는 기기에서 생성되며 주소만 담습니다.
2. 인증서 경고가 나타나면 중단하고 [HTTPS 설정](#https)을 확인하세요.
3. **공유 비밀번호**를 입력하고 **연결하기**를 누릅니다. 인증이 끝나면 영상과 제어 채널이 연결됩니다.
4. 처음 연결될 때 DroidPort가 앞에 열려 있으면 Android 홈 화면으로 이동합니다. 상태 표시줄만 보이면 Android에서 **홈으로 이동**을 누르세요. 설정 화면은 보호되어 검게 표시됩니다.
5. 소리를 들으려면 브라우저에서 **소리 켜기**를 누릅니다. 오른쪽 버튼이 화면을 가리면 **사이드바 숨기기**를 누르고, 다시 보려면 **사이드바 표시**를 누릅니다.
6. 하단 메뉴까지 가리려면 **모두 숨기기**를 누릅니다. iPhone에서는 화면을 **두 손가락으로 동시에 탭**하고 PC에서는 **우클릭**하거나 **Esc**를 누르면 메뉴가 돌아옵니다. 메뉴를 숨겨도 원격 제어는 계속됩니다.

**종료**하려면 브라우저의 **종료**, Android의 **공유 중지** 또는 알림의 **공유 중지**를 누릅니다. 홈으로 이동하는 것만으로는 공유가 끝나지 않습니다. 상시 접속도 종료하려면 별도로 **상시 접속**을 끄세요.

## 3. 권한과 개인정보

| 항목 | 필요한 이유 |
| --- | --- |
| 화면 녹화 또는 전송 | Android MediaProjection으로 화면을 캡처합니다. 새 공유마다 승인이 필요합니다. |
| 오디오 녹음 | 내부 소리 공유를 켰을 때 Android 재생 오디오를 캡처합니다. 이 기능은 마이크 입력을 전송하도록 구성하지 않습니다. |
| 접근성 서비스 | 원격 제어를 켰을 때 터치 제스처와 시스템 버튼을 실행합니다. 앱의 접근성 서비스는 창의 텍스트를 읽도록 설정되어 있지 않습니다. |
| 알림 | 공유 중임을 확인하고 바로 중지할 수 있습니다. |
| 네트워크·화면 유지 | Tailnet 통신, 네트워크 변경 감지, 공유 중 CPU 및 화면 유지에 사용합니다. |
| 부팅 완료 수신 | 사용자가 부팅 시 상시 접속 시작을 선택한 경우 대기 서비스를 시작합니다. |

화면 공유에는 알림, 메시지, 인증 코드 등 **화면에 보이는 정보**가 포함될 수 있습니다. 원격 제어를 켜면 상대가 현재 기기에서 실제 조작을 수행할 수 있습니다. 신뢰하는 기기만 연결하고 필요 없을 때는 접근성 권한을 끄세요. [Android의 제한된 설정 안내](https://support.google.com/android/answer/12623953?hl=ko)도 확인하세요.

- Tailscale 등록 상태는 Android 앱 전용 백업 제외 디렉터리에 저장됩니다. **연결 끊기**는 노드를 중지합니다. 등록을 취소하려면 Tailscale 관리자 콘솔에서 해당 노드를 제거하세요.
- 공유 비밀번호는 공유 시작 시 앱 메모리에서 사용합니다. 브라우저는 세션 토큰을 메모리에 보관합니다. 연속 5회 인증에 실패하면 30초 동안 로그인이 제한됩니다.
- 비밀번호 보호를 끄면 Tailnet 정책상 접근 가능한 첫 기기가 인증 입력 없이 연결할 수 있습니다. 특히 원격 제어 또는 무제한 대기를 쓸 때는 보호를 켜 두세요.
- 패키지에는 화면 녹화 파일을 저장하는 기능이 없습니다. 접속 기기의 화면 녹화나 캡처까지 막을 수는 없습니다.

<a id="https"></a>
## 4. Tailnet과 HTTPS 설정

DroidPort는 Tailnet 내부에서만 접속을 받습니다. 공유기 포트 포워딩과 Tailscale Funnel은 사용하지 않습니다. 기기가 서로 다른 Wi-Fi 또는 모바일 네트워크에 있어도 두 기기 모두 같은 Tailnet에 연결돼 있어야 합니다.

| Tailnet 대상 | 용도 |
| --- | --- |
| `droidport`의 TCP 8443 | HTTPS 페이지, 비밀번호 확인, WebRTC 연결 협상 |
| `droidport`의 UDP 8444 | WebRTC 영상·소리·제어 채널 중계 |

Tailnet의 접근 정책에서 신뢰하는 접속 기기만 위 두 포트에 접근하도록 제한하세요. 공용 인터넷에 포트를 열 필요가 없습니다.

- **권장 설정**은 [Tailscale의 MagicDNS와 HTTPS 인증서](https://tailscale.com/docs/how-to/set-up-https-certificates)를 사용하는 것입니다. 관리 콘솔에서 설정을 변경한 뒤에는 노드를 다시 시작하세요. 첫 연결에서는 인증서 발급에 시간이 걸릴 수 있습니다. **MagicDNS 켜짐 · HTTPS 인증서 검증 완료**가 표시되면 `https://droidport.…ts.net:8443` 형태의 전체 주소로 접속하세요. 인증서를 발급하면 해당 DNS 이름이 인증서 투명성 로그에 공개될 수 있습니다.
- MagicDNS가 꺼져 있거나 인증서용 도메인이 없으면 노드를 시작할 때 개발용 자체 서명 인증서를 생성합니다. 이 경우 IP 주소로 연결하며 브라우저에서 경고가 발생할 수 있습니다. 앱과 브라우저의 인증서 SHA-256 지문을 대조할 수 없다면 비밀번호를 입력하지 마세요. 노드를 재시작하면 지문이 변경될 수 있습니다.

## 5. 대기 시간과 백그라운드 동작

| 설정 | 기본값 | 설명 |
| --- | --- | --- |
| 접속 대기 | 5분 | 첫 로그인 또는 브라우저가 백그라운드로 전환된 후 복귀를 기다리는 시간 |
| 세션 | 30분 | 첫 로그인 성공부터 계산하는 최대 사용 시간 |
| 자동 화면 꺼짐 방지 | 켜짐 | 앱을 보는 동안과 백그라운드에서 공유 승인 후 대기·전송 중일 때 화면 유지 |
| 상시 접속 | 꺼짐 | 화면 캡처와 독립적으로 내장 노드와 대기 페이지 유지 |
| 부팅 시 상시 접속 시작 | 꺼짐 | 상시 접속을 켠 상태에서 선택 가능 |

두 시간 설정은 각각 1~1440분으로 지정할 수 있습니다. **0은 해당 항목의 시간 제한을 해제합니다.** 기기 잠금, 권한 회수, 수동 중지 또는 Android의 프로세스 종료까지 막아 주지는 않습니다. 장시간 화면을 켜 두면 배터리 소모와 발열이 늘 수 있습니다.

상시 접속 중 화면 공유가 꺼져 있으면 브라우저는 대기 페이지만 표시하고 15초마다 새로고침합니다. 이때 로그인, 화면, 소리, 조작은 열리지 않습니다. 부팅 후에도 [화면 공유 승인](https://developer.android.com/media/grow/media-projection)은 Android에서 직접 진행해야 합니다.

### iPhone에서 다른 앱을 사용한 뒤 돌아오기

다른 앱이나 탭으로 전환하면 브라우저는 영상·소리·조작 연결을 닫고 Android는 공유 승인을 유지합니다. 브라우저의 상태 확인이 15초간 없으면 **복귀 대기**로 바뀝니다. **접속 대기** 시간 안에 원래 탭으로 돌아오면 같은 인증으로 영상과 소리를 다시 연결합니다. 세션 만료 시각은 그대로입니다. 예를 들어 접속 대기가 5분이어도 세션이 2분 남았다면 최대 2분만 기다립니다.

탭을 새로고침하거나 닫거나 iOS가 탭을 메모리에서 제거하면 인증 정보가 사라져 자동 복귀할 수 없습니다. 이때는 Android에서 공유를 중지하고 다시 시작하세요. 두 제한을 모두 0으로 설정하면 탭을 닫아도 공유가 계속 대기할 수 있습니다. 사용을 마치면 **종료** 또는 **공유 중지**를 누르세요.

Galaxy의 네트워크 점검 주기는 인증된 세션 5초, 공유 승인 후 대기 15초, 상시 접속 유휴 상태 60초입니다. 장애가 반복되면 노드 복구 간격을 30초, 60초, 120초로 늘립니다. 브라우저가 화면에 열린 상태에서 연결이 끊기면 ICE 재협상을 시도하고 약 2분간 회복되지 않으면 종료합니다.

<a id="troubleshooting"></a>
## 6. 문제 해결

| 증상 | 확인할 내용 |
| --- | --- |
| Tailnet 주소가 안 나옴 | Android의 IPv4 연결, Tailscale 로그인과 노드 승인 여부를 확인합니다. IPv6 전용 환경은 지원하지 않습니다. |
| 대기 페이지만 보임 | Android에서 화면 공유를 승인합니다. 상시 접속만 켜면 대기 페이지가 정상입니다. |
| QR을 연 뒤 보안 연결 오류 | Android 앱을 v0.1.0-alpha.3 이상으로 업데이트하고 인증서 검증이 끝나면 새 QR을 스캔하세요. 오류가 계속되면 [HTTPS 설정](#https)을 확인하세요. 인증서 경고가 표시되면 비밀번호를 입력하지 마세요. |
| 흰 화면 또는 시간 초과 | 접속 기기의 Tailscale 연결과 TCP 8443 허용 여부를 확인합니다. 앱이 표시한 최신 주소로 다시 접속하세요. |
| 로그인 실패 | 비밀번호와 기존 세션을 확인합니다. 5회 실패했다면 30초 후 다시 시도합니다. |
| 인증 후 영상이 안 나옴 | UDP 8444 접근을 확인합니다. Wi-Fi와 모바일 데이터 사이를 전환했다면 노드를 다시 연결하고 최신 주소로 접속합니다. |
| 상태 표시줄만 보이고 화면이 검음 | Galaxy에서 홈 화면이나 일반 앱으로 이동합니다. DroidPort 설정, 금융 앱, DRM 콘텐츠 등 보호 화면은 캡처되지 않을 수 있습니다. |
| 소리가 안 남 | 공유 시작 전 내부 소리와 권한을 켰는지, 브라우저에서 소리 켜기를 눌렀는지 확인합니다. [재생 앱의 캡처 정책](https://developer.android.com/media/platform/av-capture)에 따라 소리가 제외될 수 있습니다. |
| 화면은 보이나 조작이 안 됨 | 원격 조작이 필요한 경우에만 DroidPort 접근성 서비스와 원격 제어가 켜져 있는지 확인하세요. ‘제한된 설정’이 표시되면 [설치 주의사항](#1-준비와-설치)을 확인하세요. |
| 잠그면 공유가 종료됨 | 잠금을 풀고 화면 공유를 다시 승인합니다. 전원 버튼은 전원 메뉴를 열며, 잠금 해제나 화면 깨우기는 지원하지 않습니다. |

[이슈를 작성](https://github.com/dog-central/DroidPort/issues)할 때는 Android 모델·버전, 브라우저 버전, 실패한 단계와 오류 문구를 포함해 주세요. 로그인 링크, QR 코드, 인증 정보, 실제 Tailnet 주소와 개인 화면은 가려 주세요.

## 구현과 검증 범위

```text
iPhone / PC 브라우저
    │  Tailnet
    ├─ HTTPS 8443 ─ 로그인 · 연결 협상
    └─ UDP   8444 ─ WebRTC
          │
Android · DroidPort
    ├─ tsnet · Go                 기기 등록과 내부 네트워크
    ├─ MediaProjection · H.264    화면 전송
    ├─ AudioPlaybackCapture       내부 소리
    └─ AccessibilityService       선택한 원격 입력
```

Galaxy Quantum6(SM-A566S)에서 내장 노드 연결과 복구, QR 판독, ICE 재협상, 제어 데이터 및 합성 영상·무음 전송을 검사했습니다. 같은 캡처 소스로 두 번 연속 연결하는 실기기 테스트와 브라우저 복귀 모의 테스트를 통과했습니다. 실제 iPhone에서 앱 전환 후 복귀와 장시간 전송은 아직 검증하지 못했습니다. 다른 제조사의 동작과 부팅 후 복구도 추가 검증이 필요합니다. 멀티터치, 키보드 입력, 무인 화면 잠금 해제는 지원하지 않습니다.

<a id="verify"></a>
## 다운로드 확인

APK와 `SHA256SUMS`를 같은 폴더에 받은 뒤 아래 명령으로 확인합니다. Windows에서는 출력된 해시와 `SHA256SUMS`의 값을 대조합니다.

```powershell
Get-FileHash .\DroidPort-v0.1.0-alpha.4-arm64-v8a.apk -Algorithm SHA256
Get-Content .\SHA256SUMS
```

```sh
# macOS
shasum -a 256 -c SHA256SUMS
# Linux
sha256sum -c SHA256SUMS
```

<a id="build"></a>
## 소스에서 빌드

JDK 17 이상, Android SDK Platform 37.0, Build Tools 36.0.0, Go 1.27.5가 필요합니다. `JAVA_HOME`과 `ANDROID_HOME`을 설정하고 `go`를 PATH에 추가합니다. Gradle Wrapper가 Go 모듈을 Android arm64로 교차 컴파일해 APK에 포함합니다.

```sh
git clone https://github.com/dog-central/DroidPort.git
cd DroidPort
go -C tailnode mod verify
go -C tailnode test ./...
./gradlew :app:assembleDebug :app:testDebugUnitTest :app:lintDebug
```

Windows에서는 `./gradlew` 대신 `.\gradlew.bat`를 사용할 수 있습니다.

| 작업 | 명령 또는 경로 |
| --- | --- |
| 디버그 APK | `app/build/outputs/apk/debug/app-debug.apk` |
| 서명 전 배포용 APK | `./gradlew :app:assembleRelease` → `app/build/outputs/apk/release/app-release-unsigned.apk` |
| 브라우저 복귀 모의 테스트 (Node.js) | `node --test tests/browser-resume.cjs` |
| 실기기 테스트 | `./gradlew :app:connectedDebugAndroidTest` |

실기기 테스트는 전용 테스트 기기에서 진행하세요. 로그인 URL 수신 또는 등록된 노드 연결을 확인하고, 일시적으로 상시 접속을 켜서 노드 재시작을 검사합니다. 자체 빌드를 배포하려면 별도 서명이 필요합니다. 프로젝트 배포 키는 저장소에 포함하지 않습니다.

## 라이선스

DroidPort의 소스 코드는 [Apache License 2.0](LICENSE)을 따릅니다. [Tailscale tsnet](https://github.com/tailscale/tailscale), [WebRTC Android SDK](https://github.com/webrtc-sdk/android), [ZXing](https://github.com/zxing/zxing) 등 외부 구성 요소에는 각각의 라이선스가 적용됩니다. [외부 구성 요소 고지](app/src/main/assets/THIRD_PARTY_NOTICES.txt)는 APK에도 포함됩니다.
