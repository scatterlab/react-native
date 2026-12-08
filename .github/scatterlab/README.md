# scatterlab React Native fork — 배포 파이프라인

## 목적

zeta가 **직접 수정한 React Native**를 쓸 수 있는 배포 경로를 확보한다. 첫 사용 사례는 iOS CJK IME composition 수정(상류 이슈 [56463](https://github.com/react/react-native/issues/56463), 수정 PR [56082](https://github.com/react/react-native/pull/56082) — 둘 다 우리가 작성, 미머지)이지만, 목적은 그 수정이 아니라 파이프라인이다. 싣고 있는 수정은 아래 "싣고 있는 IME 수정"과 `allowed-tarball-diff.txt`가 단일 출처다.

Phase 1의 성공 기준은 단 하나: **상류를 왜곡 없이 재생산하는 사설 패키지를 배포하고, 실제 앱에서 빌드된다.**

## 결정 사항

| 항목 | 결정 | 근거 |
| --- | --- | --- |
| 레포 | `scatterlab/react-native` — `react/react-native`의 **public fork** | fork 가시성은 upstream network에 종속돼 private 불가. fork를 포기하면 Sync fork·cross-fork compare·상류 PR 생성이 전부 사라짐 |
| 패키지 | `@scatterlab/react-native`, **npmjs.org(public) + GitHub Packages** 동일 tarball | npmjs가 공개 소비 경로다(GitHub Packages는 public 패키지도 설치에 토큰이 필수). GitHub Packages에도 싣는 이유는 yarn이 레지스트리를 스코프 단위로 매핑해서다 — `@scatterlab`을 이미 `npm.pkg.github.com`에 매핑한 소비자는 npmjs 전용 패키지에 닿지 못한다(`scatterlab-publish.yml` 헤더, `registries` 입력). npmjs의 `scatterlab` 스코프는 실재 확인됨(`/-/org/scatterlab/user` → 200, 미존재 스코프는 404 `Scope not found`) |
| base | 태그 `v0.86.2` (npm `latest`, 2026-07-27) | `v0.86.1`은 GitHub·Maven엔 있으나 **npm 미배포**라 base 불가. `main`은 PR #56082 head보다 937커밋 앞서 비교 기준으로 부적합 |
| 브랜치 | `scatterlab/0.86.2` | 상류 CI의 `push: branches: [main, *-stable]` 패턴에 안 걸림 |
| 버전 | `0.86.2-scatterlab.N` — **대시 1개** | 접미사에 대시가 2개면 fork 관련 greedy 정규식(`/(.+)-(.+)/`)이 오파싱 |
| dist-tag | `0.86-stable`, `latest` | react-native-tvos 관례 |
| 소비 방식 | npm alias — `"react-native": "npm:@scatterlab/react-native@<ver>"` | 디스크 경로가 `node_modules/react-native`로 유지돼야 함 |

### 소비 방식이 alias여야 하는 이유

디렉터리명 `react-native`를 literal로 가정하는 지점들이 alias 하나로 전부 무력화된다.

- `@react-native/gradle-plugin` → `ReactExtension.kt:39` (`root.dir("node_modules/react-native")`), `PathUtils.kt:98` (`.../react-native/cli.js`)
- `@react-native-community/cli-config` → `resolveReactNativePath.js:20` (`resolveNodeModuleDir(root, 'react-native')`)
- zeta → `packages/app/ios/Podfile:13`, `packages/app/ios/z.xcodeproj/project.pbxproj:1205` 외 4곳
- `@react-native/metro-config/dist/index.js:32` (`"/node_modules/react-native/index.js$"`)
- codegen → `generate-artifacts-executor.js`가 `${path.sep}react-native${path.sep}`로 RN 자기 파일을 제외. 이름이 바뀌면 **codegen 산출물이 조용히 달라진다**

실측(이 레포의 yarn 4.12 바이너리, 격리 환경): alias의 on-disk 디렉터리명은 **의존성 키** 이름을 따른다. 레포 내 선례도 존재 — `node_modules/@babel/traverse--for-generate-function-map`.

## 파이프라인 자체에 필요한 fork 변경

아래 3파일이 파이프라인의 최소 집합이다. fork가 현재 싣는 변경 전량은 `.github/scatterlab/allowed-tarball-diff.txt`가 단일 출처다.

```
packages/react-native/package.json
  name           → "@scatterlab/react-native"
  version        → "0.86.2-scatterlab.1"
  publishConfig  → { "access": "public" }
  repository     → scatterlab/react-native

packages/react-native/scripts/cocoapods/rncore.rb        stable_tarball_urls 첫 줄
packages/react-native/scripts/cocoapods/rndependencies.rb  release_tarball_urls 첫 줄
  version = version.sub(/-scatterlab\.\d+\z/, '')
```

### iOS prebuilt를 유지하기 위한 2줄

0.86에서 iOS prebuilt는 **opt-out**이다(`scripts/react_native_pods.rb:93` — env가 `'0'`이 아니면 `'1'`). 그리고 조회 버전은 fork의 package.json `version` 원문이다(`new_architecture.rb:147-153` → `rncore.rb:61`). 따라서 손대지 않으면:

```
react-native-artifacts-0.86.2-scatterlab.1-reactnative-core-debug.tar.gz  → 404 (실측)
react-native-artifacts-0.86.2-reactnative-core-debug.tar.gz               → 200 (실측)
```

404 → `artifacts_exists=false` → **prebuilt를 조용히 잃고 React core를 소스빌드**한다. 그래서 URL 빌더 안에서만 접미사를 벗긴다.

`RCT_TESTONLY_RNCORE_VERSION` env 우회는 **쓸 수 없다.** 다운로드된 로컬 tarball 파일명은 Ruby가 override된 버전으로 짓는데(`rncore.rb:409-412`), 빌드 시 그 파일을 다시 찾는 `replace-rncore-version.js`는 package.json 버전으로 이름을 만든다(`React-Core-prebuilt.podspec:53-76`). 두 이름이 어긋나 Release 빌드마다 `tar extraction failed`로 죽는다. URL 쪽만 고치면 파일명은 fork 버전으로 남아 양쪽이 정합한다.

접미사 정규식은 fork 전용이어야 한다 — 상류의 정상 prerelease(`0.87.0-rc.3`)는 그 전체 버전으로 아티팩트가 실제 존재하므로 벗기면 안 된다. 실측: `0.86.2-scatterlab.1`·`0.86.2-scatterlab.12` → `0.86.2`, `0.87.0-rc.3` → 보존.

`rncore.rb`/`rndependencies.rb`는 공유 코드가 없어 각각 고쳐야 한다. 두 파일 모두 stable URL 빌더는 후보 목록 하나뿐이고(`stable_tarball_urls` / `release_tarball_urls` — `ReactNativePodsUtils.maven_repository_urls`가 주는 RN Maven 미러 → Maven Central 순서로 같은 경로를 만든다), 로컬 파일명은 `download_*_tarball`의 별도 `version` 인자에서 나온다 — 즉 서로 간섭하지 않는다.

### artifact probe는 fail-closed다

`ReactNativePodsUtils.probe_artifact`(`scripts/cocoapods/utils.rb`)가 core·deps 양쪽의 HEAD 조회를 담당한다. 두 파일이 이미 공통으로 require하는 유일한 파일이라 여기 둔다. `--disable`로 러너 `~/.curlrc`를 무시하고, 최대 3회(연결 10초, 요청당 30초, 1초 간격) 시도한 뒤 HTTP 상태와 curl 종료 코드를 함께 돌려준다. 404도 재시도 대상이다 — artifact 게시 직후의 전파 지연을 흡수하기 위해서다. `--max-time`은 전체가 아니라 **시도당**이라 응답이 멈춘 호스트에서는 probe 한 번이 최대 ~92초다. 느린 `pod install`을 hang으로 오판하지 않는다.

`--disable`이 막는 건 `--write-out` 같은 우리 플래그가 아니다 — curl은 config를 먼저, 커맨드라인을 나중에 읽어 커맨드라인이 이긴다. 막히는 건 우리가 지정하지 않는 설정, 특히 `proxy`·`resolve`·`insecure`처럼 **probe가 호스트에 닿는지 자체를 바꾸는** 것들이다. probe의 로그·에러 메시지에는 **호스트만** 남는다 — URL 경로·쿼리와 curl stderr에는 프록시나 엔터프라이즈 미러의 자격증명이 실린다. 이건 probe에 한정된 보장이다: 조회가 성공해 실제 다운로드로 넘어가면 상류 코드(`rndependencies.rb`의 `Using tarball from URL:`)가 전체 URL을 그대로 찍는다.

한쪽만 내려간 조합은 **중단한다**. 어느 쪽으로 굴러도 나쁘기 때문이다.

- **warm `Pods/`**: CocoaPods가 `Pods/Local Podspecs`에 저장된 이전(prebuilt-deps) install의 `React-Core-prebuilt` 스펙을 재사용한다 — `:podspec` external source는 저장본이 있는 한 재평가되지 않는다(`installer/analyzer.rb`의 refetch 조건: 저장본 없음 / `:path` 소스 / pod 디렉터리 없음 / checkout 옵션 변경). 그 스펙은 이번 install이 더는 선언하지 않는 `ReactNativeDependencies` pod을 요구하므로 해석이 깨진다: `Unable to find a specification for 'ReactNativeDependencies' depended upon by 'React-Core-prebuilt'`. 이 경우 로그에는 `React-Core-prebuilt`의 `Fetching podspec for` 줄이 없고 source 모드 third-party pod만 fetch된다.
- **clean `Pods/`**: 반대로 **해석이 성공해버린다**. `s.dependency "ReactNativeDependencies"`는 `rndependencies.rb:49` 한 곳뿐이고 source 분기에서는 glog/boost/…를 대신 선언하기 때문이다. 그러면 prebuilt 바이너리로 컴파일된 core가 source로 빌드된 third-party 심볼과 링크된다 — 에러가 없어서 더 나쁘다.

`--repo-update`·`--clean-install`은 둘 다 복구하지 못한다: 전자는 spec repo만, 후자는 Xcode 프로젝트 캐시만 갱신하고(`installer.rb`의 `clean_install`은 `ProjectCacheAnalyzer`로만 흐른다) 저장된 podspec도 probe 결과도 건드리지 않는다. 저장본을 실제로 무효화하는 건 `pod update <name>`이나 `rm -rf Pods`뿐이다.

검사는 `ReactNativeDependenciesUtils.assert_prebuilt_pair`이고 **`setup_rncore` 끝에서** 불린다. `use_react_native!`가 deps를 먼저(`react_native_pods.rb:145`) core를 나중에(`:148`) 돌리므로 그 시점이 두 모드가 다 확정되는 첫 지점이다. 판정은 **core가 실제로 계산한 결과**로 한다 — `RCT_USE_PREBUILT_RNCORE`를 읽으면 두 방향으로 틀린다: `RCT_TESTONLY_RNCORE_TARBALL_PATH`가 있으면 플래그가 `0`이어도 core는 prebuilt이고(`rncore.rb:76-78`), `FORK_REQUIRES_OWN_PREBUILT = false`인 버전에서 artifact를 못 구하면 플래그가 `1`이어도 core는 source로 내려간다(그건 정합한 쌍이라 막으면 안 된다).

`RCT_USE_RN_DEP=0` + prebuilt core 조합도 같은 문으로 걸린다. `RCT_USE_PREBUILT_RNCORE=0`이고 로컬 tarball도 없으면 둘 다 source로 가는 정합한 조합이라 상류의 폴백을 그대로 둔다.

**core와 deps는 호스트가 다르다** — core는 이 fork의 GitHub 릴리스, deps는 Maven Central이다. 한쪽만 흔들려도 모드가 갈라지는 이 구조가 fork 고유의 위험이라 조용한 폴백을 여기서 막는다. core 쪽은 `FORK_REQUIRES_OWN_PREBUILT`가 이미 abort시키지만, 404(릴리스 미게시)와 전송 실패를 구분해 각각 다른 조치를 안내한다.

회귀 테스트는 `scripts/cocoapods/__tests__/prebuilt_probe-test.rb`이며 실제 로컬 HTTP 서버를 띄워 curl을 그대로 돌린다(리다이렉트·재시도·404·전송 실패·curlrc 오염·모드 혼합 거부). `[scatterlab] Test prebuilt probe` 워크플로가 `scatterlab/**` push와 `scripts/cocoapods/**` PR에서 이 파일과 `rndependencies-test.rb`를 실행한다 — 상류 `test-all`의 Ruby 잡은 `github.repository` 게이트와 선행 prebuild 잡에 막혀 이 fork에서 돌지 않는다.

`run_ruby_tests.sh`를 그대로 쓰지 않는 이유: 이 태그에서 그 전량 집합은 어디서도 통과하지 않는다. `spm-test.rb`가 실제 cocoapods gem을 require하는데 그 gem의 `Pod::UI`·`Pod::Executable`이 `PodMock`과 **어느 로드 순서로도** 충돌하고(`wrong argument type Class (expected Module)`), 단독 실행도 실패한다(`InstallerStub`에 `spm.rb`가 부르는 `aggregate_targets`가 없다). 나머지 몇 파일은 이웃 파일이 먼저 정의하는 상수에 의존한다. 전부 이 fork가 건드리지 않는 상류 파일이라 상류에 남긴다.

### 절대 건드리지 않는 것

| 대상 | 현재 값 | 건드리면 |
| --- | --- | --- |
| `ReactAndroid/gradle.properties` `VERSION_NAME` | `0.86.2` | RNGP가 이 값으로 `resolutionStrategy.force("com.facebook.react:react-android:$v")` → Maven Central에 없는 좌표를 찾다 실패 (`DependencyUtils.kt:143,167,189,213-259`) |
| `react.internal.publishingGroup` | `com.facebook.react` | 위와 동일 경로 |
| `@react-native/*` sibling 7개 | exact `0.86.2` | `@react-native/codegen@0.86.2-scatterlab.1`을 npm에서 찾다 install 실패. 8개 패키지 전부 배포해야 함 |
| `bin` | `{"react-native": "cli.js"}` | zeta `packages/app/scripts/deploy/uploadCodePush.js:36`이 `node_modules/.bin/react-native` 심링크를 복사 → codepush 배포 전멸 |
| `sdks/hermes-engine/version.properties` | `HERMES_VERSION_NAME=0.17.0`, `HERMES_V1_VERSION_NAME=250829098.0.16` | Hermes Maven 좌표 |

### 실행 금지 스크립트

- `scripts/releases/set-version.js` — 모든 워크스페이스 이름을 새 버전으로 치환하며 `dependencies`/`devDependencies`의 sibling 범위까지 재작성 (`scripts/utils/monorepo.js:121-133`)
- `scripts/releases/set-rn-artifacts-version.js` — `VERSION_NAME=`을 재작성 (`:158-160`). 또한 `isStablePrerelease`가 `rc.`/`rc-`/`YYYYMMDD-HHMM`만 허용해 `-scatterlab.1`을 reject

버전은 `packages/react-native/package.json`의 `version` 필드만 바꾼다. `ReactNativeVersion.{kt,js}` / `RCTVersion.m` / `ReactNativeVersion.h`는 순수 보고용이며 pod install·런타임에 게이트가 없다(shipped Ruby의 유일한 `Gem::Version` 비교는 Xcode 버전 대상).

## 배포 파이프라인

### tarball 구성 사실

published tarball은 소스 트리의 부분집합이 아니다. `react-native@0.86.2` tarball(4575 파일) vs git tree(4911 blob) 비교 결과 **tarball에만 있는 파일 = 정확히 251개, 2그룹**.

| 그룹 | 개수 | 생성 주체 |
| --- | --- | --- |
| `types_generated/**` | 237 | 루트 `yarn build-types --skip-snapshot` (구현 위치 `scripts/js-api/build-types`, 출력 상수 `scripts/js-api/config.js:30`) |
| `React/FBReactNativeSpec/**` | 14 | `packages/react-native`의 `prepack` — `npm pack`/`npm publish`에 **자동 부착** |

> 비교 시 `LC_ALL=C sort` + `LC_ALL=C comm` 필수. ko_KR locale로 돌리면 `package.json` 같은 명백한 거짓 항목이 섞여 386개가 나온다.

부수 사실:
- `yarn build`는 react-native tarball에 **기여하지 않는다** (sibling 6개만 빌드 — `scripts/build/config.js`)
- `prepack`이 `../../README.md`를 복사하므로 **monorepo 체크아웃 안에서, cwd=`packages/react-native`로** pack해야 한다
- `sdks/hermesc/`는 0.86에서 tarball·git 양쪽 모두 부재(`files[]`의 dead entry). hermesc는 npm 의존 `hermes-compiler@250829098.0.16`이 공급

### 최소 시퀀스

```bash
git clone <fork> && git switch -c scatterlab/0.86.2 v0.86.2
# packages/react-native/package.json 4필드 수정
yarn install
yarn build-types --skip-snapshot
cd packages/react-native && npm pack        # prepack 자동 실행
# diff 게이트 통과 후
npm publish
```

### 배포 워크플로

`.github/workflows/scatterlab-publish.yml` — `workflow_dispatch(version, dist_tag, dry_run)`.

pack 전에 검사하는 불변식(각각 조용하거나 원인 오판하기 쉬운 실패를 막는다):

- 버전 형태 `^\d+\.\d+\.\d+-scatterlab\.\d+$` — 대시가 2개면 접미사 제거가 오작동
- `ReactAndroid/gradle.properties`의 `VERSION_NAME`이 상류 base와 일치
- `@react-native/*` sibling 핀이 상류 base와 일치
- `bin`이 `{"react-native": "cli.js"}` 유지

`version`·`dist_tag`는 `run:`에 도달하므로 env로 전달하고 문자셋을 제한한다(workflow_dispatch는 write 권한자 전용이지만 셸 인젝션 벡터는 실재).

### 배포 인증: npm Trusted Publishing (OIDC)

토큰을 쓰지 않는다. 업스트림이 이미 이 방식이고(`publish-npm.yml:1-14`), 우리도 동일하게 `permissions: id-token: write`만으로 배포한다.

제약 4개:

- **패키지가 존재하기 전에는 trusted publisher를 등록할 수 없다.** `npm trust` 전제조건: *"Package must exist: The package you're configuring must already exist on the npm registry."* 구조적 제약이다 — 토큰 교환 엔드포인트가 `/-/npm/v1/oidc/token/exchange/package/<name>`으로 패키지 스코프라, 없는 패키지면 교환이 실패하고 무인증으로 폴백한다(npm/cli#8544가 이 갭을 인정하는 오픈 이슈). **첫 배포만 수동**, 이후 OIDC.
- **npm ≥ 11.5.1 / Node ≥ 22.14.0.** `ubuntu-latest`의 기본 npm은 10.9.8로 미달이며 Node 22 최신도 동일하다. 워크플로가 `node-version: 24`를 핀해 npm 11.16.0을 얻는다 — **이 핀을 지우면 인증이 깨진다.**
- **워크플로 파일명이 계약이다.** npm은 OIDC `workflow_ref` 클레임을 **최상위** 워크플로 파일명(basename, 확장자 포함, 대소문자 구분)과 대조하고 패키지당 trusted publisher는 1개만 허용한다. 따라서 `npm publish`는 이 파일 안에서 직접 실행돼야 한다 — 재사용/컴포짓 워크플로로 옮기면 클레임이 바뀌어 인증이 깨진다. 업스트림이 배포 진입점 3개를 하나로 합친 이유가 이것이다. 브랜치 제약은 없고 `environment`는 선택.
- `NODE_AUTH_TOKEN`은 OIDC보다 우선하지 않지만(npm이 무조건 교환을 시도하고 성공 시 토큰을 덮어씀) 두지 않는다 — 교환 실패 시 낡은 토큰으로 폴백해 원인 진단이 꼬인다. `setup-node`의 `registry-url`은 유지한다.

부수 효과로 provenance attestation이 붙는다(`Signed provenance statement with source and build information from GitHub Actions`). 게이트(상류 대비 허용 목록 외 차이 0)와 합쳐지면 fork가 상류에서 무엇을 바꿨는지가 배포물 자체로 검증 가능해진다.

로컬에서 publish·view할 때는 `--@scatterlab:registry=https://registry.npmjs.org`까지 줘야 한다 — **스코프별 레지스트리 설정이 `--registry` 플래그보다 우선**하고, 이 조직 개발 머신은 `@scatterlab`을 GitHub Packages로 매핑해두고 있다. 이걸 빠뜨리면 install이 `npm.pkg.github.com`을 조회해 404가 난다.

### prerelease 버전과 peer 해석 (소비자 주의)

fork 버전이 prerelease이므로 **npm 기반 소비자는 `--legacy-peer-deps`가 필요하다.** 실측: `@react-native/new-app-screen@0.86.2`가 `peer react-native@"0.86.2"`를 걸고, npm의 semver에서 `0.86.2-scatterlab.1`은 그 범위를 만족하지 않는다(`*`·`^0.86.2`·`0.86.2` 전부 false. `includePrerelease`를 켜도 exact·caret은 여전히 false).

이는 fork에 내재된 성질이고 피할 수 없다 — exact peer 핀을 만족시키는 non-prerelease 버전은 문자 그대로 `0.86.2`뿐이며, 그건 npm 버전 불변성 때문에 반복 배포가 불가능하다. react-native-tvos도 같은 성질을 갖는다(`0.86.0-2`).

**zeta는 영향 없다** — Yarn 4는 `satisfiesWithPrereleases`로 검사하며 prerelease 태그를 벗기고 비교한다(실측 확인).

### 레포 운영 위생

fork에는 상류 워크플로 26개가 함께 딸려온다. 트리거를 전수 확인한 결과 전부 `main` / `*-stable` / 태그 `v0.*.*`로 한정돼 `scatterlab/**` push로는 아무것도 발화하지 않는다 — **트리에서 지우지 않는다**(지우면 상류 리베이스마다 충돌).

- ⚠️ `publish-npm.yml`의 태그 글롭 `v0.*.*`는 `v0.86.2-scatterlab.1`도 **매치한다.** fork에 `v*` 태그를 만들지 않는다(필요하면 `sl-` prefix)
- 위험한 상류 워크플로(`publish-npm`, `test-all`, `validate-*`, `create-*release`, `prebuild-ios-*`)는 API로 개별 disable — 트리 무관이라 리베이스 충돌이 없다
- CodeQL default setup은 fork 생성 직후 자동 실행되므로 `not-configured`로 해제
- `workflow_dispatch`는 워크플로 파일이 **기본 브랜치에 있어야** 노출되므로, fork 기본 브랜치를 현재 작업 라인 브랜치(`CLAUDE.md`의 "작업 브랜치")로 둔다. `main`은 상류 동기화용으로 남긴다(main에 push하면 상류 CI가 발화하므로 동기화 시 주의)

## 검증 게이트

1. **tarball 동등성** — 우리 tarball vs 상류 `react-native@0.86.2` tarball을 비교해, 허용 목록(`.github/scatterlab/allowed-tarball-diff.txt`) 밖의 파일이 하나라도 다르거나 추가·누락되면 실패. 소스 수정이 없는 Phase 1에서는 허용 목록이 곧 fork 변경 전량이므로 이 게이트는 완전하다.

   **실측 결과 (통과)**: 4575 / 4575 파일, 추가·누락 0, 바이트 차이 3개 = `package.json`, `scripts/cocoapods/rncore.rb`, `scripts/cocoapods/rndependencies.rb`. `types_generated/` 237개와 `React/FBReactNativeSpec/` 14개가 상류 배포본과 **바이트 동일**하게 재생성됐다 — 로컬 툴체인이 상류의 생성 산출물을 재현한다는 증거.
2. **설치 형태** — `node -p "require('react-native/package.json').name"` → `@scatterlab/react-native`, 디렉터리는 `node_modules/react-native`, `npx react-native --version` 동작
3. **iOS** — `pod install`이 prebuilt 경로를 유지하는지 (`Podfile.lock`에 `React-Core-prebuilt`), 시뮬레이터/기기 빌드 성공
4. **Android** — `./gradlew :app:dependencies | grep react-android` → `0.86.2` (공식 AAR), hermesc가 `node_modules/hermes-compiler/hermesc/%OS-BIN%/`에서 해소
5. **증명 대상** — 신규 생성한 0.86.2 샘플앱(배포 파이프라인) + fork 내 RNTester(Phase 2의 IME 수정 검증·상류 재리뷰 자료)

### Phase 1 실측 결과 (전부 통과)

| 항목 | 결과 |
| --- | --- |
| tarball 동등성 (로컬 + CI) | 4575/4575, 추가·누락 0, 허용 목록 3파일만 차이 |
| 배포 | `0.86.2-scatterlab.1` 수동(부트스트랩), `0.86.2-scatterlab.2` **OIDC 토큰 없이** + provenance 서명 |
| alias 설치 (레지스트리) | `@scatterlab/react-native @ 0.86.2-scatterlab.2`, 디렉터리 `node_modules/react-native`, `.bin/react-native` 심링크 생존 |
| `pod install` | 54s, `React-Core-prebuilt (0.86.2-scatterlab.1)` — **prebuilt 유지**, `hermes-engine/Pre-built` |
| 아티팩트 파일명 | `reactnative-core-0.86.2-scatterlab.1-debug.tar.gz` — URL은 base, 파일명은 fork (설계한 비대칭 확인) |
| iOS 빌드 | `** BUILD SUCCEEDED **` |
| Android 빌드 | `BUILD SUCCESSFUL in 2m 43s`, 91 tasks, 공식 AAR `com.facebook.react:react-android:0.86.2` |

## zeta 배선 (참조 — 적용은 RN 업그레이드 시)

base가 0.86.2이므로 zeta는 RN 0.79.7→0.86.2 업그레이드 완료 전까지 이 패키지를 소비할 수 없다. 업그레이드 프로젝트가 물려받을 배선은 다음과 같다.

- `packages/{app,core,ui,service}/package.json` → `"react-native": "npm:@scatterlab/react-native@<ver>"`. peerDependency(`packages/core/package.json:107`)는 **손대지 않는다** — Yarn이 `satisfiesWithPrereleases`로 검사해 `0.86.2-scatterlab.N`이 exact `0.86.2`를 만족한다(실측). 단 `0.86.3` 류로 가면 YN0060(경고, exit 0)
- root `package.json`의 `resolutions` 키 2개를 **rangeless**로 전환. **범위 한정 키는 scoped alias에서 구조적으로 매칭 불가이며 경고 없이 실패한다** — yarn `resolution.pegjs`의 `description = [^/]+`, 그리고 `/`가 `from/descriptor` 구분자라 `react-native@npm:@scatterlab/react-native@…`가 from=`react-native@npm:@scatterlab`로 오파싱됨. 8종 키 형태 실측 결과 rangeless만 동작
- `.github/workflows/check-main-library-dependency-version.yml:76-77`의 `cut -d: -f2`를 alias/patch 서술자 정규화로 교체. 지금도 `react-native-reanimated`가 `patch:` 서술자라 base/current 둘 다 `patch`로 나와 **사실상 검사되지 않는** 잠복 구멍이 있고, 같은 수정으로 닫힌다
- 무수정: `.yarnrc.yml`, `Podfile`, `project.pbxproj`, `android/**`, metro/babel/vitest/tsconfig/oxlint 전부 (모두 디렉터리명·모듈명 기반)

기존 yarn 패치 2개의 0.86.2 적용 판정(`git apply --check` 실측):

| 패치 | 판정 |
| --- | --- |
| `react-native-npm-0.79.7-1e9f017b38.patch` (NHQA 렌더러 가드) | **경로 개명 필요.** 0.86엔 `ReactNativeRenderer-{dev,prod,profiling}.js`가 없고 `ReactFabric-*.js`만 존재(레거시 아키 렌더러 제거). 대상 코드는 문맥까지 동일해 경로 치환 후 3 hunk 전부 통과(offset만). 애초에 계속 필요한지는 별도 판단 |
| `@react-native-virtualized-lists-npm-0.79.7-54563a3a91.patch` | **무수정 적용.** `_constrainToItemCount` 형태 동일, hunk succeeded at 849 (offset 5). 별도 npm 패키지이므로 fork alias와 무관하게 yarn 패치로 유지 |

### 업그레이드가 반드시 고쳐야 하는 것

`packages/app/android/app/build.gradle.kts:85`
```
hermesCommand.value("../../node_modules/react-native/sdks/hermesc/%OS-BIN%/hermesc")
```
0.86.2에 존재하지 않는 경로다. RNGP의 hermesc 탐색은 `react.hermesCommand`가 설정돼 있으면 **즉시 반환하고 fallthrough 하지 않으므로**(`PathUtils.kt:133-172`) 새 위치로 내려가지 못한다. 단순 삭제도 불가 — `react.root` 기본값이 `packages/app`이고 `packages/app/node_modules`에는 `.cache`/`.generated`뿐이라 상대경로가 빗나간다. 고칠 값: `../../node_modules/hermes-compiler/hermesc/%OS-BIN%/hermesc`

## 싣고 있는 IME 수정

상류 PR [56082](https://github.com/react/react-native/pull/56082)은 7개 root cause를 열거하지만, 그중 채택한 것은 **cause 7a 하나**이고 여기에 **fork 고유의 두 조각**을 더한다. 나머지 6개는 기각했다 — 근거는 커밋 `2c6650baa8c` 본문.

| 조각 | 파일 | 하는 일 |
| --- | --- | --- |
| 7a | `Libraries/Text/TextInput/{Multiline/RCTUITextView,Singleline/RCTUITextField}.mm` | `setDefaultTextAttributes:`에서 EventEmitter 키·no-op NSShadow·투명 NSBackgroundColor를 벗겨 UIKit이 조합 밑줄을 그리게 한다 |
| 7b | `React/Fabric/.../RCTTextInputComponentView.mm` `-_updateTypingAttributes` | 같은 조건으로 재strip |
| 둔감화 | 같은 파일 `-initWithFrame:` / `-updateEventEmitter:` | 벗긴 키를 `_originalTypingAttributes`에 넣어 등가성 비교가 그 부재를 존재와 같게 본다 |

**7b와 둔감화는 한 쌍이고 따로 넣으면 안 된다.** 7b 단독은 등가성을 영구히 깨뜨려 `-_setAttributedString:`의 early return을 무력화하고, 그러면 매 키스트로크마다 `attributedText`가 재설정돼 상류 [#44157](https://github.com/react/react-native/issues/44157) 캐럿 점프가 재발한다. 둔감화가 그 전제를 없앤다 — `RCTIsAttributeEffectivelySame`이 `attributes[key] ?: insensitiveAttributes[key]`로 대체 비교하므로, 벗긴 키를 그 집합에 넣으면 양쪽이 계속 "같다"로 판정된다.

### 왜 7a만으로는 부족한가 (실기기 관측)

iPhone XR / iOS 18.7.9에서 7a만 실은 빌드(`0.86.2-scatterlab.4`):

- **uncontrolled** multiline — 밑줄이 계속 보인다
- **controlled** multiline — **첫 글자에만** 보이고 두 번째부터 사라진다

controlled는 키스트로크마다 JS를 왕복해 `-_setAttributedString:`을 거치고 그 끝이 `-_updateTypingAttributes`인데, 이 메서드가 RN이 만든 `attributedText`에서 속성을 그대로 재샘플링해 벗겨둔 것을 즉시 다시 심는다. uncontrolled는 그 왕복이 없어 살아남았던 것이다. 그래서 7b가 필요하다.

### 무엇을 고치지 못하는가

- **한국어에는 가시적 변화가 없다.** 실기기 계측에서 한글 입력은 `markedTextRange`를 **전혀 설정하지 않는다**(`marked=n`, 음절을 본문에 직접 커밋하며 교체). 마크드 텍스트가 없으므로 밑줄도 없고, `markedTextRange`에 게이트된 수정은 한국어에 구조적으로 무력하다. 효과 범위는 일본어·중국어다.
- **글자수 제한에서 조합이 막히는 것은 iOS 플랫폼 동작이고 결함이 아니다**(다른 앱도 동일). 조합 중인 글자가 `text`의 문자 수를 차지하므로 상한에서 `allowedLength`가 0이 되어 키스트로크가 폐기된다 — 한국어 `ㅇ`+`ㅏ`, 일본어 `n`+`i`, 병음 모두 같은 지점에서 멈춘다.

  **fork에서 고치려 시도했고 폐기했다**(`74462d03f8e` → `1b9cfe7c19c`). 접근은 상한에서 caret 위치 단일 유닛 삽입만 통과시키고 `-textInputDidChange`에서 길이를 정산하는 것이었다 — 한국어에 `markedTextRange`가 없다는 제약을 "지금 조합 중인가" 대신 "정착된 길이가 상한을 넘는가"로 우회하는 유일한 길이었고, `-_updateState` 앞에서 정산해 `onChangeText` 계약도 지켰다. 그런데 실기기에서 다른 버그가 생기고 동작이 애매했다: 상한 부근의 편집 경로(붙여넣기, 중간 삽입, 삭제 후 재입력, 확정 취소)가 많아 부작용을 좁히기 어렵다.

  앱 레벨이 필요하면 네이티브에 `maxLength + 여유`를 주고 실제 제한을 `onChangeText`에서 거는 쪽이 같은 효과를 계약 위반 없이 낸다. fork diff도 늘지 않는다.

검증 절차와 회귀 판정 기준은 [ime-qa.md](ime-qa.md).

## 예측 뒤로가기: back-to-home 애니메이션

Google Play AEP-PB-GAB 대응. 상류 `ReactActivity`는 `OnBackPressedCallback(true)`를 늘 켜 두므로, 루트 화면에서도 시스템이 back-to-home 애니메이션을 재생하지 못한다(켜진 콜백이 하나라도 있으면 시스템은 뒤로가기를 앱에 넘긴다). 설계는 상류 PR [59292](https://github.com/react/react-native/pull/59292)(open)와 같지만 구현은 따로 썼다.

| 파일 | 하는 일 |
| --- | --- |
| `ReactActivity.java` | 콜백을 **꺼진 채** 시작한다. 등록 조건은 API 33+ 이면서 targetSdk ≥ 36(상류 [#59897](https://github.com/react/react-native/pull/59897)). `getBackPressedCallback()`을 공개한다. `invokeDefaultOnBackPressed`는 `true`로 되돌리지 않고 호출 전 상태를 복원한다 |
| `DeviceEventManagerModule.kt` | `setInterceptEnabled(boolean)`: UI 스레드에서 현재 액티비티가 `ReactActivity`이면 그 콜백을 켜고 끈다. 상태는 모듈이 들고 있다가 host resume마다 다시 적용하고(액티비티 재생성 대응), 인스턴스 teardown(JS reload 포함) 때 끈다 |
| `NativeDeviceEventManager.js` | spec에 optional `setInterceptEnabled` 추가. iOS에는 이 모듈이 없어 no-op |
| `BackHandler.android.js` | `addEventListener`가 돌려주는 구독에 `setEnabled(boolean)`(기본 `true`)을 더한다. 꺼진 구독은 dispatch에서 건너뛰고 배열 위치는 그대로 둔다. 켜진 구독이 0→1개가 되면 `setInterceptEnabled(true)`, 1→0개가 되면 `false` |
| `BackHandler.{ios.js,js.flow}`, `types_DEPRECATED/.../BackHandler.d.ts` | 구독 타입에 `setEnabled` 추가. iOS는 no-op |

**앱 계약: 켜진 BackHandler 구독이 하나라도 있다 ⇔ JS가 뒤로가기를 받는다.** 없으면 시스템이 뒤로가기를 처리하고 루트 액티비티에서 back-to-home 애니메이션을 재생한다. 그러므로 루트 화면에서 애니메이션을 원하면 그 화면에서는 구독을 떼거나 `setEnabled(false)`로 꺼야 한다 — 구독이 켜져 있으면 핸들러가 `false`를 반환해도 이미 JS가 이벤트를 가져간 뒤다(그때는 `exitApp` → `invokeDefaultOnBackPressed`로 기본 뒤로가기가 돌지만 애니메이션은 없다).

remove 후 다시 add하면 맨 위(가장 먼저 불리는 자리)로 올라간다. 우선순위를 지켜야 하는 리스너(예: react-navigation `useBackButton`, 컨테이너 마운트 때 한 번 등록돼 맨 아래에 있다)는 등록을 유지한 채 `setEnabled(canGoBack)`으로 토글한다.

- targetSdk < 36이면 콜백을 등록하지 않으므로 상류 이전 동작과 같다.
- 매니페스트 `enableOnBackInvokedCallback`이 false이거나 API < 33이면 시스템이 `onBackPressed()`를 직접 부르므로 콜백 상태와 무관하게 JS가 뒤로가기를 받는다.
- `ReactAndroid/**` 수정이라 앱에는 Android prebuilt 릴리스로만 들어간다.

## Android prebuilt

Android는 fork의 npm tarball에 든 `ReactAndroid/**` 소스를 아예 컴파일하지 않는다 — RNGP가 `com.facebook.react:react-android:<VERSION_NAME>`을 Maven Central에서 force resolve 하기 때문이다. 패치된 AAR을 실어 보내는 경로는 [`android-prebuilt.md`](android-prebuilt.md)에 있다.

## iOS prebuilt core를 우리가 만든다

0.86에서 iOS prebuilt는 **opt-out 기본값**이고, prebuilt가 켜지면 `podspec_sources`가 헤더만 반환해 **모든 React\* pod의 구현이 `React.xcframework`에서 온다**(81개 podspec 중 69개가 이 스위치를 탄다). 실측: `RCTUITextView` / `RCTUITextField` / `RCTTextInputComponentView` 세 클래스 모두 상류 0.86.2 아티팩트의 Mach-O에 심볼로 존재한다(`nm -gU React`). 즉 **iOS 소스 수정은 prebuilt가 켜진 채로는 조용히 무효**다.

측정된 대가 (맨몸 0.86.2 앱, Debug/simulator 클린):

| | pod install | 클린 빌드 | CompileC |
| --- | --- | --- | --- |
| prebuilt | 48s | 52s | 64 |
| source (`RCT_USE_PREBUILT_RNCORE=0`) | 14s | 466s | 1522 |

클린 사이클 100s vs 480s. 개발자 전원이 클린빌드마다 +6분을 내는 것보다 fork 버전당 CI에서 한 번 굽는 편이 싸다.

### 조달 경로

`.github/workflows/scatterlab-prebuild-ios.yml`이 `React.xcframework`를 빌드해 **`prebuilt-ios-<version>` 릴리스**에 붙이고, `scripts/cocoapods/rncore.rb#stable_tarball_url`이 그 에셋을 먼저 조회한다. 없으면 상류 Maven(base 버전)으로 폴백한다.

- **소비자 설정 0.** URL이 fork가 배포하는 Ruby 안에 있어 Podfile·CI에 env를 뿌릴 필요가 없다
- **캐시 파일명은 fork 버전 유지.** `download_rncore_tarball`이 `version`을 별도 인자로 받으므로 URL만 바꿔도 `replace-rncore-version.js`와 정합한다
- **에셋을 교체(clobber)하지 않는다.** 같은 버전으로 에셋만 바꾸면 `~/Library/Caches/ReactNative`가 warm한 개발자는 낡은 xcframework를 영구히 쓴다. 새 `-scatterlab.N`을 올린다
- **`.sha1` 사이드카는 필수.** 없으면 검증이 fail-open으로 스킵된다. 내용은 **순수 40-hex** — `shasum` 기본 출력(`<hash>  <file>`)은 정규식에 걸려 무음 스킵된다

### `FORK_REQUIRES_OWN_PREBUILT`

폴백이 조용하다는 게 이 설계의 가장 위험한 지점이다: 에셋이 없거나 레포가 private이 되면 probe가 404 → 상류 아티팩트로 폴백 → **패치 안 된 프레임워크를 아무 신호 없이 출고**한다.

그래서 `rncore.rb`에 상수를 둔다. 네이티브 변경이 **없는** 버전에서는 `false`이고 상류 폴백이 정확한 동작이다. iOS 네이티브 변경을 넣는 커밋에서 `true`로 바꾸면, 그 버전의 prebuilt 릴리스가 없을 때 pod install이 **abort** 한다.

### 러너와 Xcode 계약

빌드는 org의 self-hosted 러너에서 돈다 — 맥은 `[self-hosted, zeta-app-builder]`, 리눅스 스텝은 `arc-messenger-dev`. **GitHub-hosted 러너로는 릴리스를 만들 수 없다**: org에 IP allow list가 걸려 있어 hosted 러너의 인증된 `api.github.com` 쓰기가 HTTP 403으로 막힌다(아티팩트 업로드는 Actions 서비스라 통과). `publish-prebuilt.sh`가 그 상황용 fallback으로 남아 있다.

**빌드에 쓰인 Xcode 버전은 호환성 계약의 일부다.** prebuilt 프레임워크는 그 Xcode의 Swift module interface를 품고 배포되므로, 소비자 Xcode와 크게 어긋나면 링크·모듈 로딩에서 터질 수 있다. 상류는 `setup-xcode`로 16.4.0을 핀하지만 우리는 러너 기본값을 쓴다. zeta가 Podfile에서 이미 Xcode 26용 fmt 치환을 하고 있어 그쪽에 맞추는 게 맞고, 대신 러너 Xcode가 올라가면 프레임워크 ABI 표면도 같이 움직인다는 뜻이다 — `Toolchain` 스텝이 매 런마다 버전을 찍으므로 릴리스와 대조할 수 있다.

self-hosted 전환에 필요했던 조직 설정 2개: 러너 그룹의 **Allow public repositories** + 이 레포 추가, 그리고 public 레포이므로 **Fork pull request workflows → Require approval for all external contributors**(fork가 워크플로 파일을 수정한 PR로 우리 러너에서 임의 코드를 돌리는 것을 막는다).

### 함정

- **matrix 잡이 같은 호스트에서 병렬로 돈다.** yarn 1의 전역 캐시는 동시성 안전하지 않아 `~/Library/Caches/Yarn` 공유 시 tar 추출이 깨진다(`Extracting tar content of undefined failed`). `YARN_CACHE_FOLDER="$RUNNER_TEMP/yarn-cache"`를 `$GITHUB_ENV`로 export하고(`--cache-folder` 플래그로는 부족 — prebuild setup이 내부적으로 두 번째 yarn을 부른다) `max-parallel: 1`로 직렬화한다. hosted 러너에선 잡마다 머신이 달라 드러나지 않는 종류의 실패다
- **부분 릴리스가 위험하다.** probe는 debug 에셋만 확인하므로 debug만 올라간 릴리스는 probe를 통과시키고 release flavor에서 404가 난다. 한 flavor가 실패하면 릴리스의 에셋을 지우거나 새 `-scatterlab.N`으로 다시 낸다
- **태그에 `v` 접두를 쓰지 않는다.** 상류 `publish-npm.yml`의 `v0.*.*`는 백트래킹 글롭이라 `v0.86.2-prebuilt.1`도 매치하고, 그 워크플로의 `set_hermes_versions` 잡은 repo 게이트가 없어 fork에서 실제로 돈다. 릴리스를 `GITHUB_TOKEN`으로 만들면 GitHub이 `push`/`create`/`release` 이벤트로 워크플로 런을 아예 만들지 않아 이중으로 안전하다
- **`RN_DEP_VERSION=<base>`가 setup 단계에 필요하다.** prebuild는 `ReactNativeDependencies.xcframework`를 버전 붙은 Maven URL에서 받는데, 이건 `scripts/cocoapods` 밖의 JS 경로라 위의 Ruby 패치가 커버하지 않는다. fork 접미사면 nightly 폴백까지 실패해 abort 한다
- **플랫폼 인자를 따옴표로 묶지 않는다.** `-p "ios ios-simulator"`는 잘못된 플랫폼으로 거부되고, 그때 스크립트가 **exit 0으로 조용히 종료**한다 — CI는 green인데 산출물이 없다
- mac-catalyst 슬라이스는 만들지 않는다. 소비 측이 iOS만 선언하고, compose는 존재하는 슬라이스만 모은다
- `RCT_SYMBOLICATE_PREBUILT_FRAMEWORKS=1`(dSYM)은 fork prebuilt에서 지원하지 않는다 — dSYM 에셋을 올리지 않으므로 그 경로는 404가 된다

## 스코프 밖

- **RN 0.79.7→0.86.2 업그레이드**, New Architecture 전환, zeta main 적용

## 함정 요약

| 함정 | 결과 |
| --- | --- |
| `set-version.js` 실행 | sibling 7개가 존재하지 않는 버전을 가리켜 install 실패 |
| `VERSION_NAME` 변경 | Android가 없는 Maven 좌표를 조회해 빌드 실패 (iOS는 정상이라 원인 오판 쉬움) |
| 범위 한정 resolutions 키 유지 | 패치가 **경고 없이** 미적용 |
| 접미사에 대시 2개 | fork 버전 파싱 오류 |
| `LC_ALL` 미설정 tarball 비교 | 거짓 diff (ko_KR locale에서 `comm`이 오조합해 386개 거짓 항목) |
| fork에 `v*` 태그 생성 | 상류 `publish-npm.yml`이 발화 |
| `RCT_TESTONLY_RNCORE_VERSION`으로 prebuilt 버전 우회 | Release 빌드마다 `tar extraction failed` |
| npm publish | 버전은 **되돌릴 수 없다**(unpublish 제약). 배포 전 `npm pack` + 게이트로 검증 |
| 로컬 publish에 `--registry`만 지정 | 스코프별 설정이 우선해 GitHub Packages로 발행됨. `--@scatterlab:registry`까지 필요 |
| npm 소비자에서 fork 설치 | prerelease가 exact peer 핀을 못 만족해 ERESOLVE. `--legacy-peer-deps` 필요 (Yarn은 무영향) |
