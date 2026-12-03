# 초기 개발 환경 검증 기록

## 2026-12-04: 모바일 앱 서버 연동(`fridgeApi.ts`)

팀원이 올린 앱은 서버 주소와 경로가 비어 있어 예시 데이터 모드로만 동작했고, 서버 API와 형태도 달랐다.
서버는 그대로 두고 앱의 `fridgeApi.ts`가 서버 명세(`api-spec.md`)에 맞게 요청·응답을 바꾸도록 고쳤다.

- 서버 주소는 `EXPO_PUBLIC_API_URL`이다. 값이 없으면 기존처럼 예시 데이터 모드다. 실제 기기에서는 PC의 LAN IP를 넣는다.
- 서버에는 인증이 없어 로그인·회원가입은 앱 안에서 세션만 만든다(입력한 아이디가 그대로 통과한다). 냉장고는 1개를 함께 쓴다.
- 서버가 보관 위치와 구매일을 저장하지 않아 목록에서는 보관 위치가 모두 `냉장`, 구매일은 등록일로 보인다.
- 일괄 등록은 서버에 API가 없어 `POST /ingredients`를 한 건씩 호출한다. 일부가 실패하면 실패한 항목만 화면에 남긴다.
- 추천은 `GET /recommendations`와 `GET /recipes/{id}`를 함께 불러 단계·재료를 채운다(상위 10개).
- 사진 인식은 multipart(`image`, `type`)로 보내고, 원문(`rawText`)과 제안(`suggestion`)을 확인 화면에 보여 준다. 목록에 없는 재료는 소비기한을 직접 입력해야 한다.
- `expo-image-picker`를 `npx expo install`로 설치했다(`~57.0.22`).

검증(실제 MySQL 서버 + 앱의 `fridgeApi.ts`를 Node로 호출): 목록 매핑, 생성 시 만료일 유지, `PUT` 수정,
일괄 등록 부분 실패 처리, 추천+상세(단계·재료), 오류 메시지(404) 모두 통과하고 테스트 데이터는 삭제했다.
`.\mobile.cmd run typecheck`, `.\mobile.cmd run lint` 통과.
**검증하지 못한 것**: 실제 폰(Expo Go) 화면 조작, 사진 촬영·multipart 업로드(React Native 파일 파트)는 기기에서 확인하지 않았다.

## 2026-12-04: 사진 인식 매칭 방식 변경(이름 일치 + 제안)과 재측정

앞선 호출 검증에서 두 문제가 나왔다. (1) 모델이 기준 재료 목록에서 가장 비슷한 것을 억지로 골라 `두유→우유`, `트러플오일→올리브오일/기름`처럼 핵심 재료도 잘못 붙었다. (2) `소시지`, `두유`가 4회 중 3회 결과에서 빠졌다(프롬프트의 "음료·과자 제외"를 모델이 잘못 적용한 것으로 추정). `feature/recognition-name-matching`에서 아래를 바꿨다.

- 모델이 읽은 이름(`name`)과 기준 재료 후보(`suggestion`)를 따로 받는다. 서버는 `name`이 기준 재료의 이름·별칭과 **정확히 같을 때만**(공백 무시) 자동 매칭하고, 아니면 `matched=false`로 두며 서버가 기준 재료에 실제로 있는지 확인한 `suggestion`만 내려 준다. 앱이 사용자 확인 후 적용한다.
- 프롬프트: 소시지·두유·치즈·요거트·오일·양념류를 식재료로 명시하고 빠뜨리지 않게 했다. 제외는 비식재료, 과자, 라면, 탄산음료, 주스, 술로 좁혔다.
- AI 서버가 혼잡하면(429, 503) 한 번 재시도한다.
- `V4__recognition_aliases.sql`로 별칭 7개를 추가했다(삼겹살, 목살, 앞다리살 → 돼지고기 / 한우 → 쇠고기 / 특란, 대란, 왕란 → 계란). 로컬 MySQL에 V4가 적용됐다.
- H2: `gradlew.bat clean build` 성공, 테스트 26개 통과(실패 0).

**재측정(실제 Gemini `gemini-3.5-flash-lite`, 로컬 MySQL, 합성 영수증 2장 × 6회, 총 12회 호출)**

| 항목 | 이전 | 이후 |
|---|---|---|
| 품목 누락 | 소시지·두유가 4회 중 3회 빠짐 | **성공한 11회 모두 모든 품목이 나옴**(누락 0) |
| 두유 | 나온 1회 모두 `우유`로 잘못 매칭 | 6회 모두 미매칭 `두유`(우유로 붙지 않음) |
| 트러플오일 | 6회 중 6회 `기름`/`올리브오일`로 잘못 매칭 | 5회 중 4회 `트러플오일`, 1회 `오일`, 모두 미매칭 |
| 오리고기 | 닭고기로 붙지는 않았으나 이름이 `고기`로 뭉뚱그려짐 | 6회 모두 `오리고기`(미매칭) |
| 한우 등심 | `쇠고기`로 자동 매칭 | `등심`(미매칭, 제안 `쇠고기`) 6회 — 사용자가 한 번 눌러야 함 |
| 목살·삼겹살·특란 | 자동 매칭 | 자동 매칭(별칭 추가 덕분)으로 유지 |
| 호출 실패(503) | 14회 중 4회(재시도 없음) | 12회 중 1회(재시도 후에도 실패) |

- 수량·단위(삼겹살 500g, 두부 600g, 요거트 800g, 닭가슴살 1kg 등)는 계속 일관되게 나왔다.
- **남은 문제**: (a) `훈제 연어 슬라이스`를 6회 중 3회 `연어`로 읽어 신선 연어로 자동 매칭됐다(보관일이 다름). 프롬프트가 수식을 빼라고 해서 `훈제`까지 빠진 것으로 추정한다. (b) `쥬키니호박`을 `호박`/`애호박`으로 읽어 자동 매칭된 경우가 있다. (c) 응답이 영수증 2에서 9~23초로 느렸다(재시도 포함 여부는 확인하지 못했다). 앱은 로딩을 충분히 보여 줘야 한다.
- 표본이 작고(6회씩) 합성 이미지라 실제 사진보다 쉬운 조건이다. 실제 영수증과 장본 물건 사진은 아직 검증하지 못했다.

## 2026-12-03: Gemini 클라이언트 추가와 실제 호출 검증

`feature/gemini-vision-client`에서 `GeminiVisionClient`를 추가하고 제공자를 `AI_PROVIDER`(기본 `gemini`, `openai` 선택 가능)로 고르게 했다. 프롬프트·스키마·결과 해석은 `VisionSupport`로 공용화했다.

- H2(`MODE=MySQL`): `gradlew.bat clean build` 성공, 테스트 24개 통과(실패 0). `GeminiVisionClientTests` 3개는 로컬 가짜 서버로 요청 형식(헤더 키, `inline_data`, `responseMimeType`, `responseJsonSchema`), 응답 해석(thought 조각 무시, 차단·잘림·빈 응답), 단위 정리, 오류 매핑(혼잡 503/429 → 503, 그 밖 → 502), 키가 오류 메시지에 새지 않음을 검사한다.
- **실제 Gemini 호출 검증(로컬 MySQL, `bootRun`)**: 개인정보가 없는 합성 영수증 이미지(PNG, 품목 9줄)를 `POST /api/ingredients/recognize`(`type=receipt`)로 보냈다.
  - 요청 형식이 실제 API에서 그대로 통과했다(키는 `x-goog-api-key` 헤더, `inline_data`, `responseJsonSchema`). 응답은 2~3초, HTTP 200.
  - 종량제봉투와 새우깡은 비식재료로 걸러졌다. 삼겹살→돼지고기, 특란→계란은 올바르게 매칭됐다.
  - 수량·단위는 프롬프트 보강 뒤 3회 반복에서 같았다(돼지고기 500g, 계란 30개, 두부 600g, 대파 1단, 양파 3개, 우유 1L). 보강 전에는 `unit`에 `500g`처럼 숫자가 섞여 나온 적이 있어 서버가 이를 버리도록 했다.
  - **한계**: 기준 재료에 없는 `트러플오일`은 3회 중 1회만 `matched=false`였고 나머지는 `올리브오일`, `기름` 등 다른 재료로 잘못 연결됐다. 프롬프트로는 막지 못했다. 앱이 `rawText`(영수증 원문)를 함께 보여 줘 사용자가 확인하게 한다.
  - 잘못된 `type`과 이미지가 아닌 파일은 400, 인식은 아무것도 저장하지 않아 냉장고 재료 수가 그대로였다(14개).
- `.env`의 `GEMINI_MODEL=gemini-3.1-flash-lite`는 이 키로 모델 목록에는 보이지만 호출하면 503(`This model is currently experiencing high demand`)이 6회 연속 나와 검증에 쓰지 못했다. 같은 키로 `gemini-3.5-flash-lite`는 정상(200)이라 실제 호출 검증은 환경변수로 그 모델을 덮어써서 했다. `.env`는 바꾸지 않았다. `gemini-2.5-flash`, `gemini-2.5-flash-lite`는 목록에 있으나 호출 시 404였다.
- 미검증: 실제 영수증 사진(흐림·구김·기울어짐), 장본 물건 사진(`type=groceries`), 한 영수증에 품목이 많은 경우, OpenAI 제공자의 실제 호출.

## 2026-12-03: 사진 AI 재료 인식 API (OpenAI)

`feature/ai-ingredient-recognition`에서 `POST /api/ingredients/recognize`를 추가했다. 장본 물건 사진이나 영수증을 OpenAI Responses API(`POST /v1/responses`)로 보내 재료 후보를 받고, 기준 재료의 이름·별칭과 맞춰 `matched`를 표시한다. 저장은 하지 않는다.

- H2(`MODE=MySQL`): `gradlew.bat clean build` 성공, 테스트 21개 통과(실패 0). 새 `RecognitionTests` 7개는 서비스를 가짜 `VisionClient`로, `OpenAiVisionClient`를 로컬 가짜 HTTP 서버로 검사한다.
  - 이름·별칭 매칭, 기준 재료에 없는 이름의 `matched=false`, 아무것도 저장하지 않음, 잘못된 `type`·빈 파일·이미지가 아닌 내용(Content-Type을 속여도 거절)·파일 누락 → 400.
  - 클라이언트 요청 형식(`Authorization: Bearer`, `input_text`/`input_image` data URL, `text.format` json_schema strict, `store:false`), 응답 해석, 키·모델 없음 → 503, 거절 → 422, 미완성·잘못된 JSON·401·500 → 502, 오류 메시지에 키가 새지 않음.
- **실제 OpenAI 호출은 검증하지 않았다.** API 키와 모델이 없었고, 요청 형식은 OpenAI 공식 문서(이미지 입력, 구조화 출력)를 읽고 맞췄다. 실제 호출 성공 여부, 모델 ID의 유효성, 한국어 영수증 인식 정확도는 키를 넣어 확인해야 한다. 공식 문서에 "한국어 같은 비라틴 문자 이미지는 성능이 최적이 아닐 수 있다"고 적혀 있다.
- 키가 없을 때는 이 API만 503이고 서버의 나머지 기능은 정상이다.

## 2026-12-03: 추천에서 유통기한 지난 재료 제외

추천 품질 점검(H2 시드, 시나리오 6개)에서 유통기한이 지난 재료가 "임박 재료"로 계산되어 상위에 추천되는 것을 확인했다. `feature/exclude-expired-recommendation`에서 `management_date`가 오늘 이전인 재료를 보유로 치지 않도록 고쳤다.

- H2(`MODE=MySQL`): `gradlew.bat clean build` 성공, 테스트 14개 통과(실패 0). `FridgeFlowTests`에 지난 재료 제외 테스트를 추가했다(지난 재료 제외, 오늘까지인 재료는 임박 사용, 같은 재료 지난 것·안 지난 것 보유 시 안 지난 것 기준, 전부 지나면 `[]`).
- 실제 MySQL 8.0.46: PR #7 머지 후 `dev`(`d86c8c4`)로 `bootRun`해 시연용 냉장고(14개) 위에서 확인했다. 추천 응답은 47건.
  - 지난 재료 2건 추가(고등어 -3일, 이미 있는 두부와 중복 -2일) → 추천 응답이 추가 전과 완전히 동일했고 `고등어`는 나오지 않았다. 같은 재료를 지난 것과 안 지난 것으로 이중 보유해도 안 지난 것 기준으로 판단한다.
  - 오늘까지인 시금치(D-0) 추가 → `계란찜`, `시금치나물` 등 5개 레시피에서 임박 재료로 쓰였다.
  - 테스트로 넣은 3건은 `DELETE`로 지웠고(204) 추천 응답은 처음과 같았다.
  - 확인하지 않은 것: 지난 재료가 `GET /ingredients` 목록에 계속 보이는지(이번 집계 스크립트가 부정확해 결과를 쓰지 않았다).
- 시연용 데이터: 로컬 MySQL의 `user_ingredients`에 남아 있던 11-23 행 8개를 지우고 시연용 재료 14개(임박 5, 여유 9)로 바꿨다. 이 데이터는 로컬 DB에만 있고 날짜가 등록일 기준이라 시연 직전에 다시 맞춰야 할 수 있다.
- 점검에서 함께 확인한 점: 동점이 잦고(재료 1~2개일 때 1위 3~5개 동점, id 순), 필수 재료가 없는 레시피 3개는 추천되지 않는다. 가중치(3, 2, 1)는 변경하지 않았다.

## 2026-12-03: dev 머지 후 재검증 (PR #4)

`dev`(`07b1e6b`, `feature/recipe-recommendation` 머지 후)를 받아 다시 검증했다.

- H2(`MODE=MySQL`): `gradlew.bat clean build` 성공. 테스트 13개 통과(실패 0): `FridgeFlowTests` 10, `FridgeRecipeApplicationTests` 2, `SchemaMigrationTests` 1.
- 실제 MySQL 8.0.46: `bootRun`(`local` 프로필)으로 기동 성공. `/api/status`는 `UP`.
  - `flyway_schema_history`: V1, V2, V3 모두 `success=1`. 이미 적용된 상태라 이번 기동에서 새로 적용된 마이그레이션은 없다.
  - `GET /recipes` 537건, `GET /ingredients`·`GET /recommendations` 응답 확인.
  - `GET /ingredient-master?query=` 확인: `두부` → 2건, `달걀` → `계란` 포함(별칭 검색), `계` → 8건(최대 10개 이내), 없는 재료 → `[]`(200), `query`가 비었거나 없으면 400. 명세와 일치한다.
- 재료 쓰기 API를 실제 MySQL에서 호출해 확인했다(13개 요청, 명세와 불일치 0건).
  - `POST` 날짜 생략 → `201`, 서버가 카테고리 기본 보관일로 날짜 설정(돼지고기 +3일). 날짜 지정, 별칭(`달걀`→`계란`)·단위 생략·소수 수량(`1.5`), 목록에 없는 이름의 "직접 추가"(새 기준 재료 생성, `category`는 `null`) 모두 `201`.
  - `PUT` 수량만 변경 → `200`, 날짜와 단위 유지. `GET` `sort=expiry`/`created` → `200`. `DELETE` → `204`.
  - `400`: `quantity=0`, `name` 없음, 날짜 형식 오류, 없는 카테고리, 기본 보관일을 모르는 재료의 날짜 생략, 숫자가 아닌 id. `404`: 없는 id의 `PUT`/`DELETE`.
  - 등록한 4건은 `DELETE`로 지웠고 재료 수는 8개로 돌아왔다. "직접 추가"로 생긴 기준 재료 1건(`검증용재료zz`)은 DB에서 직접 삭제해 기준 재료는 579개다.
- 서버는 오타와 "직접 추가"를 구분하지 않는다. 앱이 자동완성 선택과 확인 화면으로 막는다([`api-spec.md`](./api-spec.md)의 앱 구현 가이드).
- 로컬 DB의 `user_ingredients`에 행이 8개 있다(`createdAt` 2026-11-23, 유통기한 경과). 2026-11-23 기록의 "비어 있다"와 다르다. 원인은 확인하지 않았다. 이 8행은 이후 삭제하고 시연용 재료로 바꿨다(위 항목 참고).
- 미검증: 모바일 화면 연동, compose.yaml의 MySQL 8.4.

## 2026-11-23: 카테고리·레시피 시드·재료/추천 API

`feature/recipe-recommendation`에서 V2(카테고리 12개, 기본 사용자, 레시피 컬럼), V3(공공데이터 레시피 537개),
재료 CRUD·자동완성·레시피·추천 API를 추가했다.

- 레시피 API 3종: 실제 인증키로 호출 성공(`INFO-000`). 기본정보 537건, 재료정보 6,104건, 과정정보 3,022건.
- H2(`MODE=MySQL`): `gradlew.bat clean build` 성공, 테스트 13개 통과(실패 0). `FridgeFlowTests` 10개가 재료 등록부터 추천까지의 API 흐름을 검사한다.
- 실제 MySQL 8.0.46: `bootRun`에서 V2, V3 적용 성공(`now at version v3`). 앱과 같은 순서로 HTTP 호출해 확인했다.
  - 자동완성 `돼지` → `돼지고기`(육류, 기본 3일) 등.
  - 날짜 없이 8개 등록 → 서버가 카테고리 기본 보관일로 날짜를 정함(두부·고등어 +2일, 돼지고기·표고버섯 +3일, 채소 +5일, 계란 +21일).
  - 추천 1위 `버섯두부찌개` 10.2점(임박 재료 3개 활용, 필수 재료 3/5 보유). 점수는 설계 공식과 일치.
  - 확인 후 등록한 8개는 DELETE API로 삭제(204). 실제 DB의 `user_ingredients`는 비어 있다.
- 미검증: 모바일 화면 연동, compose.yaml의 MySQL 8.4.

## 2026-11-07: Flyway DB 스키마 적용

`feature/db-schema`에서 Flyway와 `V1__init.sql`(테이블 6개)을 추가했다.

- H2(`MODE=MySQL`): `gradlew.bat clean build` 성공. 마이그레이션 후 테이블 6개 생성을 테스트로 확인했다.
- 실제 MySQL 8.0.46: `gradlew.bat bootRun`으로 V1 적용, `flyway_schema_history` 기록과 테이블 6개, 외래키 5개의 삭제 규칙을 확인했다. `/api/status`는 HTTP 200이었다.
- 미검증: compose.yaml의 MySQL 8.4 적용, 시드 데이터, 재료/레시피 API.

## 최신 상태: Docker 보류, 로컬 MySQL 연결 완료

사용자 요청으로 서버 확인 경로와 컨트롤러 이름을 `/api/status`, `StatusController`로 변경했다.
관련 테스트와 문서의 명칭도 갱신했다. 변경 후 테스트 2개 통과, 서버 재시작 및
`/api/status` HTTP 200 / 제거한 이전 경로 HTTP 404를 실제로 확인했다.
아래 초기 기록의 확인 API 경로 표기도 현재 명칭으로 갱신한 것이다.

2026-10-12 사용자 요청에 따라 현재 개발 환경은 직접 설치한 **MySQL 8.0.46 / 3306**으로 변경했다.
Docker 구성은 후속 단계로 미뤘고 기존 compose.yaml은 참고용으로만 보존했다.
아래 초기 구축 기록의 Docker 미검증 내용은 당시 결과이며 현재 로컬 DB 연결 상태와 구분한다.

- 실행 중인 Windows 서비스 `MySQL80`과 MySQL 8.0.46 설치 확인.
- `.env.example`, 실제 로컬 `.env`, 서버 local 프로필의 기본 포트를 3306으로 변경.
- `scripts/setup-local-mysql.ps1` 추가: 로컬 관리자 인증으로 프로젝트 DB 및 전용 계정 초기화.
  관리자 비밀번호는 파일/명령행 인수에 저장하지 않고 mysql 자식 프로세스 환경에만 일시 전달.
- 실제 `naengcook` DB와 `naengcook@localhost` 계정 생성, 해당 DB에만 권한 부여.
  기존 업무 데이터나 기존 계정 비밀번호는 변경하지 않음.
- `gradlew.bat bootRun`: local 프로필에서 MySQL 연결 성공.
  HikariPool의 MySQL ConnectionImpl 연결, DB version 8.0.46,
  EntityManagerFactory 초기화 및 Tomcat 8080 시작 확인.
- `Invoke-WebRequest http://localhost:8080/api/status`: HTTP 200, `{"status":"UP"}` 확인.
- 전용 앱 계정으로 실제 DB 로그인, 버전/포트/DB명/문자셋 및 테이블 개수 검증.
  `utf8mb4`, `utf8mb4_0900_ai_ci`, 프로젝트 테이블 0개 확인.
- 설정 변경 후 `gradlew.bat build`: BUILD SUCCESSFUL, 테스트 2개 통과.
- README와 AGENTS.md를 로컬 MySQL 실행 절차로 수정.

현재 실행 순서는 로컬 MySQL 서비스 → 서버 `gradlew.bat bootRun` → 모바일 `npm start`이다.
각 팀원은 자신의 로컬 MySQL에서 초기화 스크립트를 실행하고 각자 `.env`를 사용한다.

## 초기 구축 당시 기록

검증일: 2026-10-12 (Asia/Seoul). 프로젝트 루트: `C:\NaengCook`.

## 생성 / 변경한 구성

- `apps/mobile`: create-expo-app 5.0.0의 공식 `default@sdk-57` 템플릿으로 생성.
  TypeScript strict, Expo Router, Android/iOS/Web 설정을 유지.
  Home 화면, `src/config/api.ts`, `.env.example`, ESLint 설정 및 typecheck 스크립트를 추가/변경.
  템플릿의 웹 hydration 훅을 useSyncExternalStore로 수정하고 CSS 타입 선언을 추가해 검사 오류 해결.
- `apps/server`: 공식 Initializr에서 기본 Java 프로젝트 생성. 현재 Initializr의 선택 목록에
  3.5.x가 없어 4.1.1 생성물을 바탕으로 **최종 결과를 3.5.16 의존성과 공식 Gradle 8.14.3 Wrapper로 변경**.
  실제 빌드와 실행에서도 Spring Boot 3.5.16을 확인.
  `com.capstone.fridgerecipe`, 서버 상태 API, local/prod 환경변수 설정, H2 테스트 구성.
- 루트: `.gitignore`, `.env.example`, `.nvmrc`, `compose.yaml`, `AGENTS.md`, README.
- `.env` 두 개와 `.tools`, `.local`은 이 PC의 로컬 파일이며 Git 추적에서 제외.
  루트 `.env`에는 무작위 생성한 로컬 DB 비밀번호를 사용. 실제 값은 보고서에 기록하지 않음.

## 버전

| 도구 / 의존성 | 실제 버전 |
| --- | --- |
| 기존 시스템 Node / npm | 20.20.2 / 10.8.2 |
| 프로젝트 내부 Node / npm | 24.21.0 LTS / 11.19.0 |
| create-expo-app / 템플릿 | 5.0.0 / 57.0.29 |
| Expo / Expo Router | 57.0.27 / 57.0.25 |
| React Native / React | 0.86.3 / 19.2.3 |
| TypeScript | 6.0.3 |
| ESLint / eslint-config-expo | 9.39.5 / 57.0.2 |
| 기존 Java / javac | Oracle JDK 21.0.11 |
| Spring Boot / Gradle | 3.5.16 / 8.14.3 |
| MySQL 설정 이미지 | mysql:8.4.11 (미실행) |
| 기존 Docker Client / Compose | 29.5.3 / 5.1.4 |
| Docker Desktop 로그상 버전 | 4.78.0 |
| 기존 Git | 2.54.0.windows.1 |

Git, JDK, Docker, VS Code, IntelliJ IDEA 2026.1.1과 Postman은 기존 설치를 확인했다.
시스템 전역 설치나 설정 변경은 수행하지 않았다. Node ZIP은 공식 배포 SHASUMS256으로 검증했다.
MySQL 이미지 버전은 Docker 공식 mysql 저장소의 versions.json에서 확인했다.

## 실행 결과

| 작업 / 명령 | 결과 |
| --- | --- |
| `npm install`, 이후 `npm ci` | 정상 설치, 잠금 파일을 통한 재설치 성공 |
| `npm run typecheck` | 최초 템플릿 CSS 타입 오류 수정 후 통과 |
| `npm run lint` | 최초 웹 hydration 훅 규칙 오류 수정 후 통과 |
| `npx expo install --check` | Dependencies are up to date |
| `npx expo-doctor` | 21/21 검사 통과 |
| `npx expo config --type public` | 정상 설정 출력 |
| `npx expo export --platform all` | Android/iOS/Web 번들 및 정적 웹 라우트 생성 성공 |
| `npx expo start --web --port 8081` | Metro 개발 서버 시작 성공 |
| 브라우저 기본 화면 | NaengCook, 한국어 안내와 API 주소 표시를 스크린샷으로 확인 |
| `gradlew.bat --version` | Gradle 8.14.3 / JVM 21.0.11 |
| `gradlew.bat clean build` | BUILD SUCCESSFUL, 테스트 2개, 실패/오류 0 |
| 서버 DB 제외 smoke 실행 | Tomcat 8080 시작 성공 |
| `Invoke-WebRequest http://localhost:8080/api/status` | HTTP 200, `{"status":"UP"}` |
| 일반 local 프로필 `gradlew.bat bootRun` | MySQL 통신 실패 / Connection refused로 시작 실패 |
| `docker compose config --quiet` | 통과 |
| `docker desktop start` | 엔진이 정상적으로 시작되지 않음 |
| `docker info`, `docker compose up -d --wait --wait-timeout 180` | Docker 엔진 named pipe 부재로 실패 |
| `git check-ignore` | 루트/모바일 .env, node_modules, 서버 build, .tools 제외 확인 |
| 예제 .env / 잠금 파일 / Wrapper 확인 | 무시되지 않음, 버전 관리 가능 |
| `git diff --check` | 통과 |
| 로컬 DB 비밀번호와 Git 후보 파일 대조 | 실제 비밀번호 포함 파일 없음 |

모바일 검증은 Node 24.21.0을 터미널의 임시 PATH에 적용하고 수행했다.
웹 화면을 확인했지만 실제 Android/iPhone의 Expo Go 실행은 기기 접근이 없어 수행하지 않았다.
네이티브 번들 생성 성공은 실제 기기 동작 확인과 구분한다.

DB 제외 smoke 실행의 정확한 명령 (서버 디렉터리):

```powershell
.\gradlew.bat bootRun --console=plain '--args=--spring.profiles.active=smoke --spring.autoconfigure.exclude=org.springframework.boot.autoconfigure.jdbc.DataSourceAutoConfiguration,org.springframework.boot.autoconfigure.orm.jpa.HibernateJpaAutoConfiguration'
```

이 명령은 HTTP 서버만 검증하기 위한 임시 실행이다. 평소 개발은 README의 local/MySQL 실행 방법을 사용한다.
테스트는 H2를 사용한다. **MySQL 컨테이너 실행, MySQL healthcheck, Spring Boot와 실제 MySQL 연결은 미검증이다.**
일반 local 프로필에서는 환경변수 구성을 읽고 MySQL 연결을 시도했으나 DB가 없어 Connection refused로 종료했다.
검증용 HTTP 서버, Metro 및 브라우저 탭은 확인 후 종료했다.

## Docker 실행 불가 원인과 후속 조치

Docker Desktop 시작 로그에 다음 오류가 있다:

```text
initializing Inference manager: listening on unix://C:/Users/user/AppData/Local/Docker/run/dockerInference:
The file cannot be accessed by the system.
listener: The filename, directory name, or volume label syntax is incorrect.
```

이후 Docker backend가 종료되어 `dockerDesktopLinuxEngine` named pipe가 생성되지 않았다.
WSL 기본 버전 2와 docker-desktop 배포판은 확인했다.
Docker Desktop 내부 오류이며 프로젝트 Compose 구문 오류와는 별개다.
사용자가 Docker Desktop 시작 오류를 해결한 뒤 루트에서 아래 순서로 남은 검증을 수행해야 한다.
Docker 데이터 삭제나 시스템 설정 변경은 수행하지 않았다.

```powershell
docker version
docker compose up -d --wait --wait-timeout 180
docker compose ps
cd apps/server
.\gradlew.bat bootRun
```

다른 터미널에서 `/api/status`를 확인하고 서버의 HikariPool MySQL 연결 로그를 확인한다.
MySQL의 업무용 테이블은 생성하지 않는다.

## 실제 의존성 경고

`npm audit --json` 결과 총 29건(중간 11, 높음 18, 치명적 0)의 의존성 경고가 있다.
대부분 Expo/Metro 관련 전이 의존성과 연결된 경고다. 자동 수정 제안에는 Expo 44로의 변경이나
Expo Router 58로의 변경이 포함되어 SDK 57 조합을 깨뜨릴 수 있어 강제 적용하지 않았다.
ESLint 9.39.5 지원 종료 경고도 확인했다. Expo 권장 설정의 버전 조합을 유지했다.
초기 환경 검사가 통과했다는 결과가 이 경고의 해결을 의미하지 않는다.
기능 개발/배포 전 팀에서 호환되는 공식 패치와 감사 결과를 재확인해야 한다.

## 팀원별 남은 설정과 다음 단계

4명 모두 JDK 21, Node 24.21.0, Docker Desktop을 준비하고 저장소를 Clone한다.
각자의 `.env`를 생성하고 모바일 API 주소를 자신의 PC LAN IP로 지정한다.
`npm ci`, MySQL healthy 확인, `gradlew build`, `bootRun`, Expo Go 기본 화면 확인을 수행한다.
공통 설정 변경은 README에 반영하고 기능 브랜치에서 PR로 병합한다.
다음 작업은 역할 분담 및 API 계약/데이터 모델 합의이며, 이번 작업에서는 기능을 구현하지 않았다.
