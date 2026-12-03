# NaengCook API 명세 (MVP v1.1)

작성일 2026-11-04, 수정일 2026-11-23. 프론트/백엔드 공통 계약 문서. v1.1부터 서버에 구현되어 있다(`feature/recipe-recommendation`).
팀 리뷰를 거쳐 `main`에 머지되면 확정한다. 확정 후 계약 변경은 이 문서를 고치는 PR로 한다.

## 전제
- **단일 사용자** 가정: 인증/회원가입은 MVP에서 제외(후속 단계). 냉장고는 1개로 본다.
- 레시피 추천은 **DB/규칙 기반**(AI 아님). 추천 계산 방식은 [`recommendation-design.md`](./recommendation-design.md) 참고.
- 아래 요청/응답 형태는 프론트가 목(mock) 데이터로 선개발할 수 있도록 고정한 **계약**이다.

## 공통 규약
- Base URL: `{EXPO_PUBLIC_API_URL}/api`. 앱은 `apps/mobile/.env`의 값을 쓰며, 값이 없으면 `http://localhost:8080`을 쓴다. 실제 기기에서는 PC의 LAN IP를 넣는다(예: `http://192.168.0.10:8080`).
- 요청·응답 모두 JSON (`Content-Type: application/json`)
- 필드명 camelCase, 날짜는 `YYYY-MM-DD`
- 기존 헬스체크 `GET /api/status` 는 이미 존재(`{"status":"UP"}`).
- `category` 값은 아래 12개 중 하나다. 목록에 없는 값은 `400`으로 거절한다. 괄호는 기본 보관일(냉장 기준)이다.
  - `육류`(3일), `가금류`(2일), `수산물`(2일), `채소류`(5일), `과일류`(5일), `버섯류`(3일), `유제품`(5일),
    `두부·콩류`(2일), `달걀류`(21일), `가공식품`(3일), `조리식품`(3일), `기타`(없음)
  - 목록과 일수는 DB `ingredient_categories`에 있다. 양념·곡류·건어물처럼 날짜가 급하지 않은 재료는 `기타`다.

## 기능 / 범위

| 기능 | MVP | 비고 |
|---|---|---|
| 냉장고 재료 CRUD | O | 핵심 |
| 유통기한 표시/정렬 | O | 앱 내 표시 수준. 푸시 알림은 제외 |
| 레시피 추천 (DB/규칙 기반) | O | 설계는 별도 문서 |
| 사진 AI 재료 인식 | X (후속) | MVP의 재료 등록은 직접 입력(자동완성)으로 한다 |
| 사용자 인증 | X (후속) | 단일 사용자 가정으로 시작 |
| 유통기한 푸시 알림 | X (후속) | 인증 도입 이후가 자연스러움 |

---

## 1. 재료 (Ingredients)

### `GET /ingredients` — 재료 목록
쿼리: `?sort=expiry`(유통기한 임박순, 기본값) / `?sort=created`(등록순)

```json
[
  {
    "id": 1,
    "name": "계란",
    "quantity": 10,
    "unit": "개",
    "category": "달걀류",
    "expirationDate": "2026-11-25",
    "daysLeft": 21,
    "createdAt": "2026-11-04"
  }
]
```
- `daysLeft`는 서버가 계산해 내려준다(음수면 유통기한 지남). 프론트는 이 값으로 색/정렬 표시.
- `quantity`는 소수를 허용한다(예: `1.5`).
- `category`는 `null`일 수 있다. 분류 없이 직접 추가한 재료가 이 경우에 해당한다.

### `POST /ingredients` — 재료 추가
```json
// 요청
{ "name": "돼지고기", "quantity": 300, "unit": "g" }
// 날짜를 직접 정할 때
{ "name": "우유", "quantity": 1, "unit": "L", "category": "유제품", "expirationDate": "2026-11-30" }
```
- 응답 `201` + 생성된 객체(GET 항목과 동일 형태).
- `name`, `quantity`는 필수다. `quantity`는 0보다 커야 한다.
- `unit`은 선택이다. 없으면 기준 재료의 기본 단위를 쓰고, 그것도 없으면 `400`이다.
- `category`는 선택이다. 없으면 기준 재료의 카테고리를 쓴다(응답의 `category`).
- `expirationDate`는 선택이다. 없으면 **서버가 `오늘 + 기본 보관일`로 정한다.**
  기본 보관일은 재료별 예외값이 우선이고, 없으면 카테고리(요청 값 → 기준 재료 순) 기본 보관일이다.
  기본 보관일을 알 수 없으면(`기타`, 분류 없는 직접 추가) `400`이므로 앱이 날짜를 받아 보낸다.
- `name`이 기준 재료 목록에 없으면 서버가 기준 재료를 새로 추가한 뒤 저장한다. 앱의 "직접 추가"가 이 경우에 해당한다.
- 서버는 오타와 "직접 추가"를 구분하지 않는다. 오타 방지는 앱의 몫이며, 앱은 자동완성에서 고른 이름이나 "직접 추가"로 확인받은 이름만 보낸다.
- `expirationDate`는 앱이 관리하는 날짜이며, 제품에 표시된 날짜와 다를 수 있다. `daysLeft`와 임박 판정의 기준이다.
- 보관 방법과 구매일은 MVP에서 입력받지 않는다.

### `PUT /ingredients/{id}` — 재료 수정
- 요청 바디는 POST와 같고, 응답은 `200` + 수정된 객체다.
- `expirationDate`를 보내지 않으면 기존 날짜를 유지한다. 카테고리를 바꿔도 날짜를 다시 계산하지 않는다.
- `unit`을 보내지 않으면 기존 단위를 유지한다.

### `DELETE /ingredients/{id}` — 재료 삭제
- 응답 `204` (바디 없음).

### `GET /ingredient-master` — 기준 재료 검색 (자동완성)
쿼리: `?query=계` (필수, 재료명과 별칭의 부분 일치)

```json
[
  { "id": 30, "name": "계란", "category": "달걀류", "defaultUnit": "개", "defaultDays": 21 }
]
```
- 재료 등록 화면의 자동완성에 사용한다. 최대 10개를 반환하고, 일치하는 재료가 없으면 `[]`를 반환한다.
- 별칭도 검색한다. 예: `달걀`로 검색하면 `계란`이 나온다.
- `defaultDays`는 서버가 날짜를 정할 때 쓰는 값과 같다. 앱은 날짜 칸을 `오늘 + defaultDays`로 미리 보여 줄 수 있고, 사용자가 고치지 않으면 `expirationDate`를 빼고 보내도 된다.
- `defaultDays`가 `null`이면(`기타` 재료, 직접 추가 재료) 사용자가 날짜를 입력한다. `defaultUnit`이 `null`이면 단위도 입력한다.
- 앱은 결과가 없을 때 "직접 추가"를 보여주고, 사용자가 누르면 입력한 이름으로 `POST /ingredients`를 호출한다.

---

## 2. 레시피 (Recipes)

### `GET /recipes` — 레시피 목록
```json
[
  {
    "id": 1,
    "name": "나물비빔밥",
    "summary": "육수로 지은 밥에 야채를 듬뿍 넣은 영양만점 나물비빔밥!",
    "nation": "한식",
    "type": "밥",
    "cookingTime": "60분",
    "calorie": "580Kcal",
    "serving": "4인분",
    "level": "보통",
    "mainIngredientType": "곡류",
    "price": "5,000원",
    "ingredients": [
      { "name": "쌀", "quantity": 4, "unit": "컵", "amount": "4컵", "isRequired": true },
      { "name": "청포묵", "quantity": 0.5, "unit": "모", "amount": "1/2모", "isRequired": true },
      { "name": "소금", "quantity": null, "unit": null, "amount": "약간", "isRequired": false }
    ],
    "steps": ["양지머리로 육수를 낸 후 ...", "안심은 불고기 양념하여 ..."]
  }
]
```
- `isRequired`가 `false`면 선택 재료다. 추천 계산의 필수 재료 기준과 같은 값이다.
- `amount`는 원본 용량 문자열이다. 숫자로 읽을 수 있으면 `quantity`, `unit`에도 넣고, "약간"처럼 읽을 수 없으면 둘 다 `null`이다.
- `summary`부터 `price`까지는 원본 데이터에 값이 없으면 `null`이다.
- 레시피 537개를 모두 반환하므로 응답이 크다. 목록 화면은 필요한 필드만 쓴다.

### `GET /recipes/{id}` — 레시피 상세
- 위 목록의 단일 객체(`200`).

> 레시피 데이터 출처: 농림축산식품부 농식품공공데이터포털 레시피 API(기본정보 226, 재료정보 227, 과정정보 228).
> `scripts/generate-recipe-seed.ps1`로 내려받아 Flyway `V3__recipe_seed_data.sql`로 넣는다. 서버 실행 중에는 외부 API를 호출하지 않는다.

---

## 3. 추천 (Recommendations)

### `GET /recommendations` — 현재 보유 재료로 추천
- 보유 재료는 서버가 이미 알고 있으므로 **입력 없음**.
- 쿼리: `?limit=20`(선택, 기본 20, 1~100). 상위 `limit`개만 반환한다.
- 보유 재료가 없으면 `[]`를 반환한다.
- 추천 점수 내림차순 정렬. 점수·제외·감점 규칙은 [`recommendation-design.md`](./recommendation-design.md).

```json
[
  {
    "recipe": { "id": 1, "name": "계란볶음밥" },
    "score": 5.0,
    "ownedIngredients": ["계란", "밥"],
    "missingIngredients": [],
    "expiringIngredientsUsed": ["계란"],
    "matchedCount": 2,
    "totalCount": 2
  },
  {
    "recipe": { "id": 5, "name": "김치찌개" },
    "score": 4.5,
    "ownedIngredients": ["김치", "대파", "돼지고기"],
    "missingIngredients": ["두부"],
    "expiringIngredientsUsed": ["대파"],
    "matchedCount": 3,
    "totalCount": 4
  }
]
```
설명용 필드(정책: 추천 결과 설명):
- `ownedIngredients` — 레시피의 필수 재료 중 보유한 재료
- `missingIngredients` — 필수 재료 중 부족한 재료. 선택 재료는 포함하지 않는다.
- `expiringIngredientsUsed` — 임박 재료 중 이 레시피가 실제로 쓰는 것(= 임박 활용 여부). 필수·선택 재료를 모두 포함한다.
- `matchedCount` / `totalCount` — 보유한 필수 재료 수 / 전체 필수 재료 수
- 예시의 `score`는 `3 × 임박 재료 수 + 2 × (matchedCount ÷ totalCount)`로 계산한 값이다(5.0 = 3 + 2, 4.5 = 3 + 1.5).

---

## 공통: 에러 응답
전 엔드포인트 공통 형식:
```json
{ "message": "재료를 찾을 수 없습니다", "status": 404 }
```
상태 코드: `200` 성공 / `201` 생성 / `204` 삭제 / `400` 잘못된 요청 / `404` 없음

`400`을 반환하는 경우:
- `GET /ingredients`의 `sort`가 `expiry`, `created`가 아닐 때
- `GET /ingredient-master`의 `query`가 없거나 비어 있을 때
- `POST`/`PUT /ingredients`에서 필수 값이 없거나, `quantity`가 0 이하이거나, 날짜 형식이 틀리거나, `category`가 목록에 없을 때
- `POST /ingredients`에서 `expirationDate`가 없는데 기본 보관일을 알 수 없거나, `unit`이 없는데 기본 단위도 없을 때
- `GET /recommendations`의 `limit`이 1~100이 아닐 때
- 경로의 `id`가 숫자가 아닐 때

`404`는 해당 `id`의 재료나 레시피가 없을 때 반환한다.

---

## 변경 이력 (v1.0 → v1.1)

| 항목 | 기존 | 변경 | 이유 |
|---|---|---|---|
| `category` 목록 | 8개(`채소/과일`, `유제품/난류`, `곡류/면`, `양념/소스` 등) | 12개(카테고리별 기본 보관일 정책 11개 + `기타`) | 카테고리마다 기본 보관일을 정하기 위해서다. 양념·곡류는 `기타`로 둔다. |
| 관리 날짜 | 앱이 `오늘 + defaultDays`로 채워서 필수로 전송 | `expirationDate`를 생략하면 서버가 `오늘 + 기본 보관일`로 정함 | 기본 보관일은 서버 DB에서 관리한다. |
| `defaultDays` | 재료마다 직접 입력한 값 | 재료별 예외값 → 없으면 카테고리 기본 보관일 | 재료 579개에 일수를 하나씩 정하지 않아도 된다. |
| `unit` | 필수 | 선택(없으면 기준 재료의 기본 단위) | 자동완성에서 고른 재료는 단위를 다시 받지 않아도 된다. |
| 레시피 데이터 | 목업 약 30개, 출처 미정 | 공공데이터포털 레시피 537개 | 레시피 API 이용 승인을 받았다. |
| 레시피 응답 | 이름, 재료, 단계 | 요약, 분류, 조리시간, 칼로리, 분량, 난이도, 가격, 재료 `amount` 추가 | 원본 API의 항목을 모두 받기로 했다. |
| 추천 개수 | 제한 없음 | `limit`(기본 20) | 후보가 수백 개일 수 있다. |

## 변경 이력 (v0.2 → v1.0)

| 항목 | 기존 | 변경 | 이유 |
|---|---|---|---|
| 사진 AI 재료 인식 | 범위 표에 없음 | MVP 제외(후속)로 명시 | 초기 설계안에는 핵심 기능으로 있어 범위를 분명히 한다. |
| 보관 방법, 구매일 | DB에만 있고 API에 없음 | MVP에서 입력받지 않음 | 입력 항목을 늘리지 않는다. 컬럼은 NULL로 둔다. |
| `category` 값 | 허용 값 없음 | 고정 목록 8개 | 앱의 선택 UI와 저장 값을 맞춘다. |
| 레시피 재료 | 필수 여부 없음 | `isRequired` 추가 | 상세 화면에서 필수와 선택 재료를 구분한다. |
| null 허용 필드 | 일부만 명시 | 레시피 `quantity`·`unit`, `category`, 자동완성의 기본값 명시 | 앱 타입에 null 처리를 반영한다. |
| "직접 추가" 판단 | 서버 동작만 명시 | 오타 방지는 앱에서 처리 | 서버는 둘을 구분할 수 없다. |
| `400` 조건 | 상태 코드만 명시 | 경우별로 명시 | 잘못된 입력 처리를 맞춘다. |
| Base URL | `localhost` 고정 | `EXPO_PUBLIC_API_URL` 기준 | 실제 기기에서는 PC의 LAN IP가 필요하다. |

## 변경 이력 (v0.1 → v0.2)

| 항목 | 기존 | 변경 | 이유 |
|---|---|---|---|
| 추천 예시의 김치찌개 | 보유 2개, 부족 2개(`돼지고기`, `두부`) | 보유 3개, 부족 1개(`두부`) | 부족 50%는 제외 대상이라 추천 결과에 나올 수 없다. |
| 재료 자동완성 | API 없음 | `GET /ingredient-master` 추가 | 재료를 목록에서 골라 오타를 줄인다. |
| 목록에 없는 재료 | 처리 규칙 없음 | "직접 추가" 시 서버가 기준 재료를 추가한 뒤 저장 | 목록에 없는 재료도 등록할 수 있어야 한다. |
| 자동완성 응답 | `defaultDays` 없음 | `defaultDays` 추가 | 앱이 날짜 칸을 미리 채우는 데 필요하다. |
| `expirationDate`의 의미 | 어떤 날짜인지 정의 없음 | 앱이 관리하는 날짜(`management_date`) | `daysLeft`와 임박 판정의 기준을 하나로 정한다. |
| 추천 재료 필드의 기준 | 레시피의 모든 재료 | 부족·일치 수는 필수 재료 기준 | 양념 때문에 레시피가 제외되는 문제를 막는다. |
| 추천 `score` 예시 | 87.5, 52.0 | 5.0, 4.5 | 확정한 점수 계산 방식에 맞췄다. |
