# NaengCook DB 설계 (MVP v0.4)

작성일 2026-11-05, 수정일 2026-12-08. 아래 DDL은 `V1__init.sql`로 적용했다. v0.3의 변경은 `V2__categories_recipe_details.sql`(구조, 카테고리, 기본 사용자)과
`V3__recipe_seed_data.sql`(레시피·재료 데이터)로 적용했다. 모두 `apps/server/src/main/resources/db/migration`에 있다.
초기 설계안의 5개 테이블을 기준으로, [`api-spec.md`](./api-spec.md)와 [`recommendation-design.md`](./recommendation-design.md)를 구현하는 데 필요한 내용을 보완했다.
추천 정책은 초기 설계안이 아니라 `recommendation-design.md`를 기준으로 한다.

## 테이블 관계

```
users (1) ──< user_ingredients >── (1) ingredients (1) ──< recipe_ingredients >── (1) recipes
                     │                   │
                     │                   ├──< ingredient_aliases
                     └──────── category ─┴──> ingredient_categories (name)
```

| 테이블 | 역할 |
|---|---|
| `users` | 사용자. 아이디 계정(`login_id`, `password_hash`, V8)과 카카오 계정(`kakao_user_id`, V9). id 1은 V2의 기본 사용자로, 인증 도입 전 데이터를 보존한다. |
| `ingredient_categories` | 카테고리 12개와 카테고리별 기본 보관일. V2에서 냉장 기준으로 추가했고, V10에서 냉동·실온 기준을 더했다. |
| `ingredients` | 식재료 기준 정보(마스터). 추천 매칭의 기준이다. |
| `ingredient_aliases` | 별칭 사전. 입력된 재료명을 기준 재료로 정규화한다. |
| `user_ingredients` | 사용자가 보유한 식재료. API의 `/ingredients`가 다루는 데이터다. |
| `recipes` | 레시피. |
| `recipe_ingredients` | 레시피별 필요 재료. |

## 원본 설계안에서 보완한 내용

| 대상 | 변경 | 이유 |
|---|---|---|
| `ingredient_aliases` | 테이블 추가 | 별칭 사전을 코드가 아닌 데이터로 관리하기로 했다. |
| `user_ingredients.unit` | 컬럼 추가 | API가 재료별 `unit`을 주고받으며, 기본 단위와 다를 수 있다. |
| `user_ingredients.category` | 컬럼 추가 | 사용자가 분류를 바꿔도 공용 마스터가 바뀌면 안 된다. |
| `user_ingredients.created_at` | 컬럼 추가 | API 응답의 `createdAt`, `?sort=created`에 필요하다. |
| `recipe_ingredients.quantity`, `unit` | 컬럼 추가 | 레시피 API가 재료별 수량과 단위를 응답한다. |
| `user_ingredients.status` | 컬럼 제거 | 삭제는 행을 바로 지우고 임박 여부는 계산하므로 MVP에서 쓸 곳이 없다. |

## V2 변경 (v0.3)

```sql
CREATE TABLE ingredient_categories (
  id                   BIGINT      NOT NULL AUTO_INCREMENT,
  name                 VARCHAR(50) NOT NULL,   -- UNIQUE
  default_storage_days INT         NULL,       -- 냉장 기준 기본 보관일. '기타'는 NULL
  default_storage_type VARCHAR(20) NULL,       -- 'REFRIGERATED'
  frozen_storage_days  INT         NULL,       -- V10. 냉동 기본 보관일. NULL이면 사용자가 날짜 입력
  room_storage_days    INT         NULL,       -- V10. 실온 기본 보관일. NULL이면 사용자가 날짜 입력
  sort_order           INT         NOT NULL,
  PRIMARY KEY (id)
);
-- ingredients.category, user_ingredients.category -> ingredient_categories.name (FK)
-- recipes: summary, nation_code, nation_name, type_code, type_name, cooking_time, calorie,
--          serving, level_name, main_ingredient_type, price 추가 (레시피 기본정보 API 항목)
-- recipe_ingredients: amount(원본 용량 문자열), sort_order(표시 순서) 추가
-- users: 기본 사용자 (1, NULL, '기본 사용자')
```

| 카테고리 | 냉장 | 냉동 (V10) | 실온 (V10) |
|---|---|---|---|
| 육류 | 3일 | 90일 | 없음 |
| 가금류 | 2일 | 90일 | 없음 |
| 수산물 | 2일 | 60일 | 없음 |
| 채소류 | 5일 | 30일 | 3일 |
| 과일류 | 5일 | 60일 | 3일 |
| 버섯류 | 3일 | 30일 | 없음 |
| 유제품 | 5일 | 30일 | 없음 |
| 두부·콩류 | 2일 | 30일 | 없음 |
| 달걀류 | 21일 | 없음 | 없음 |
| 가공식품 | 3일 | 30일 | 없음 |
| 조리식품 | 3일 | 30일 | 없음 |
| 기타 | 없음 | 없음 | 없음 |

"없음"은 기본값을 두지 않아 사용자가 날짜를 입력한다는 뜻이다(육류 실온, 달걀 냉동처럼 권장하지 않는 보관 포함).
냉동·실온 일수는 가정용 냉동(-18℃) 기준의 보수적인 초기값이며, 바꿀 때는 새 마이그레이션으로 조정한다.

기본 보관일은 가정용 냉장고(4℃ 이하)와 신선한 재료를 기준으로 한 **권장 관리일 계산값**이다. 제품의 소비기한이나 식품 안전 기한이 아니다.

## DDL 초안 (V1)

```sql
CREATE TABLE users (
  id       BIGINT       NOT NULL AUTO_INCREMENT,
  email    VARCHAR(255) NULL,
  nickname VARCHAR(50)  NOT NULL,
  PRIMARY KEY (id),
  UNIQUE KEY uk_users_email (email)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE ingredients (
  id            BIGINT       NOT NULL AUTO_INCREMENT,
  name          VARCHAR(100) NOT NULL,
  category      VARCHAR(50)  NULL,
  default_days  INT          NULL,
  default_unit  VARCHAR(20)  NULL,
  storage_guide VARCHAR(500) NULL,
  PRIMARY KEY (id),
  UNIQUE KEY uk_ingredients_name (name)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE ingredient_aliases (
  alias         VARCHAR(100) NOT NULL,
  ingredient_id BIGINT       NOT NULL,
  PRIMARY KEY (alias),
  CONSTRAINT fk_aliases_ingredient
    FOREIGN KEY (ingredient_id) REFERENCES ingredients (id) ON DELETE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE user_ingredients (
  id              BIGINT        NOT NULL AUTO_INCREMENT,
  user_id         BIGINT        NOT NULL,
  ingredient_id   BIGINT        NOT NULL,
  quantity        DECIMAL(10,2) NOT NULL,
  unit            VARCHAR(20)   NOT NULL,
  category        VARCHAR(50)   NULL,
  storage_type    VARCHAR(20)   NULL,
  purchase_date   DATE          NULL,
  expiry_date     DATE          NULL,
  management_date DATE          NOT NULL,
  created_at      DATETIME      NOT NULL DEFAULT CURRENT_TIMESTAMP,
  PRIMARY KEY (id),
  KEY idx_user_ingredients_user_date (user_id, management_date),
  CONSTRAINT fk_user_ingredients_user
    FOREIGN KEY (user_id) REFERENCES users (id) ON DELETE CASCADE,
  CONSTRAINT fk_user_ingredients_ingredient
    FOREIGN KEY (ingredient_id) REFERENCES ingredients (id) ON DELETE RESTRICT
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE recipes (
  id           BIGINT       NOT NULL AUTO_INCREMENT,
  name         VARCHAR(200) NOT NULL,
  instructions TEXT         NOT NULL,
  PRIMARY KEY (id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE recipe_ingredients (
  recipe_id     BIGINT        NOT NULL,
  ingredient_id BIGINT        NOT NULL,
  quantity      DECIMAL(10,2) NULL,
  unit          VARCHAR(20)   NULL,
  is_required   BOOLEAN       NOT NULL DEFAULT TRUE,
  PRIMARY KEY (recipe_id, ingredient_id),
  KEY idx_recipe_ingredients_ingredient (ingredient_id),
  CONSTRAINT fk_recipe_ingredients_recipe
    FOREIGN KEY (recipe_id) REFERENCES recipes (id) ON DELETE CASCADE,
  CONSTRAINT fk_recipe_ingredients_ingredient
    FOREIGN KEY (ingredient_id) REFERENCES ingredients (id) ON DELETE RESTRICT
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;
```

## API 매핑

### `/ingredients` ↔ `user_ingredients`

| API 필드 | DB | 비고 |
|---|---|---|
| `id` | `user_ingredients.id` | 보유 기록의 ID다. 마스터 ID가 아니다. |
| `name` | `ingredients.name` | 별칭을 거쳐 정규화한 이름을 응답한다. |
| `quantity`, `unit` | `user_ingredients.quantity`, `unit` | 소수 수량(예: 1.5L)을 허용한다. |
| `category` | `user_ingredients.category` | 값이 없으면 `ingredients.category`를 사용한다. |
| `expirationDate` | `user_ingredients.management_date` | 앱이 관리하는 날짜다. 요청에 없으면 서버가 `오늘 + 기본 보관일`로 정한다. `expiry_date`는 MVP에서 비워 둔다. |
| `daysLeft` | 저장하지 않음 | `management_date - 오늘(Asia/Seoul)`로 계산한다. |
| `createdAt` | `user_ingredients.created_at` | 응답은 `YYYY-MM-DD`로 변환한다. |

### `/recipes` ↔ `recipes`, `recipe_ingredients`

| API 필드 | DB | 비고 |
|---|---|---|
| `ingredients[].name` | `ingredients.name` | `recipe_ingredients`와 조인한다. |
| `ingredients[].quantity`, `unit` | `recipe_ingredients.quantity`, `unit` | "약간"처럼 수량이 없으면 NULL이다. |
| `ingredients[].amount` | `recipe_ingredients.amount` | 원본 용량 문자열(예: `1/2모`). |
| `ingredients[].isRequired` | `recipe_ingredients.is_required` | 필수 재료 여부다. |
| `steps` | `recipes.instructions` | 단계를 줄바꿈으로 저장하고 응답 시 배열로 나눈다. 단계 팁은 `(팁: ...)`으로 같은 줄에 붙인다. |
| `summary`, `nation`, `type`, `cookingTime`, `calorie`, `serving`, `level`, `mainIngredientType`, `price` | `recipes`의 V2 추가 컬럼 | 원본 문자열 그대로(예: `60분`, `580Kcal`). |

## 레시피 데이터 (V3)

- 출처: 농림축산식품부 농식품공공데이터포털 레시피 API. 기본정보(226) 537건, 재료정보(227) 6,104건, 과정정보(228) 3,022건.
- `scripts/generate-recipe-seed.ps1`이 API를 내려받아 `V3__recipe_seed_data.sql`을 만든다. 인증키는 루트 `.env`의 `MAFRA_API_KEY`에서 읽는다.
  서버와 테스트는 커밋된 SQL만 쓰므로 인증키가 없어도 된다.
- 레시피 id는 원본 `RECIPE_ID`를 그대로 쓴다.
- **재료명 정리:** 앞뒤 공백과 `[양념장]` 같은 머리말을 지우고, 표기 차이·오타·손질 방식만 다른 이름을 기준 이름으로 합친다
  (예: `달걀`→`계란`, `다진마늘`→`마늘`, `파`→`대파`). 합친 이름은 `ingredient_aliases`에 남겨 사용자 입력에도 쓴다.
  `무명실`, `꼬치` 같은 조리 도구는 뺐다. 결과: 기준 재료 579개, 별칭 106개, 레시피 재료 5,806행.
- **필수 여부:** 원본 재료 구분이 `주재료`면 필수, `부재료`·`양념`이면 선택이다. 단, 물·소금·설탕·간장·식용유 같은 기본 양념은
  `주재료`로 와도 선택으로 둔다(목록은 스크립트의 `$Pantry`). 이 규칙 때문에 필수 재료가 하나도 없던 레시피 3개(다시마냉국, 두부다시마말이, 다시마볶음)는 V11에서 주재료(다시마, 두부)를 필수로 고쳤다. 스크립트로 V3를 다시 만들 때도 다시마가 필수로 남도록 `$Pantry`를 확인한다.
- **카테고리:** 원본에 없어서 스크립트의 이름 규칙으로 정했다. 양념·곡류·면·건어물·김치는 `기타`다. 잘못 분류된 재료는 스크립트의
  `$CategoryOverride`에 추가하고 다시 생성한다.
- **기본 단위:** 레시피에서 가장 많이 쓴 보유 단위(개, g, 모, 마리 등)다. 큰술·컵 같은 계량 단위는 쓰지 않는다.
- **재료별 기본 보관일(`ingredients.default_days`):** 지금은 모두 NULL이라 카테고리 기본 보관일을 쓴다. 다진 고기처럼 예외가 필요하면 이 값을 넣는다.
- V3는 머지 후 수정하지 않는다. 데이터를 바꾸려면 스크립트를 고친 뒤 새 버전 마이그레이션으로 추가한다.

## 동작 규칙

- **사용자 구분:** 로그인 세션(`account_sessions`, V8)의 Bearer 토큰으로 `user_id`를 정한다. 계정마다 냉장고와 추천이 따로이며, 회원 탈퇴 시 세션과 보유 재료는 FK CASCADE로 함께 삭제된다.
- **재료명 저장:** `POST`/`PUT`의 `name`은 별칭 사전과 `ingredients.name`을 거쳐 `ingredient_id`로 변환한다.
- **재료 선택과 직접 추가:** 앱은 자동완성(`GET /ingredient-master`)으로 기준 재료를 고르게 한다. 목록에 없는 재료는 사용자가 "직접 추가"를 누르면 이름만 있는 `ingredients` 행을 만들어 연결한다.
- **추천 매칭:** 재료명 문자열이 아니라 `ingredient_id`의 일치 여부로 판단한다. 대체 재료는 인정하지 않는다.
- **중복 보유:** 같은 재료를 날짜가 다르게 여러 건 보유할 수 있으므로 `(user_id, ingredient_id)`를 UNIQUE로 두지 않는다. 추천에서는 재료 1개로 세고, 임박 판정에는 가장 빠른 `management_date`를 사용한다.
- **관리 날짜:** 최초 등록 시 요청에 날짜가 없으면 서버가 `오늘 + 기본 보관일`로 정한다. 기본 보관일은 보관 방법(`storage_type`)에 따라 다르다.
  냉장은 `ingredients.default_days`(재료별 예외)가 우선이고, 없으면 카테고리(요청 값 → 기준 재료 순)의 `default_storage_days`다.
  냉동·실온은 카테고리의 `frozen_storage_days`·`room_storage_days`다(재료별 예외값은 냉장 기준이라 쓰지 않는다).
  값이 없으면(`기타`, 분류 없는 직접 추가, 육류 실온 등) 사용자가 날짜를 입력한다.
- **관리 날짜 변경:** 분류나 보관 방식을 바꿔도 다시 계산하지 않는다. 사용자가 날짜를 직접 수정할 때만 바뀐다.
- **필수 재료:** 기본 양념과 없어도 되는 재료는 `is_required = FALSE`로 넣는다. 레시피마다 필수 재료를 1개 이상 둔다. 추천 계산 규칙은 `recommendation-design.md`를 따른다.
- **분류 값:** `category`는 문자열로 저장하고 `ingredient_categories.name`을 FK로 참조한다. `storage_type`은 문자열이며 애플리케이션에서 검증한다.
- **보관 방법(`storage_type`):** API의 `storageType`으로 저장한다. 값은 `REFRIGERATED`, `FROZEN`, `ROOM_TEMPERATURE`이고, 등록 시 생략하면 `REFRIGERATED`다. 이 기능 전에 등록된 행은 NULL이며 API는 `REFRIGERATED`로 내려준다.
- **MVP 미사용 컬럼:** `purchase_date`는 MVP API에서 입력받지 않으므로 NULL로 둔다. 후속 기능을 위해 컬럼은 유지한다.
- **테이블 구조:** 카테고리는 기본 보관일을 서버 DB에서 관리하려고 `ingredient_categories`로 분리했다(v0.3). `default_unit`은 컬럼으로 유지한다.
- **냉동·실온:** 카테고리별 냉동·실온 기본 보관일을 V10에서 추가했다(위 표). 재료별 냉동·실온 예외값은 아직 없다.
- **스키마 적용:** `ddl-auto=none`을 유지하고, 구현 시 Flyway 마이그레이션 파일(`V1__init.sql` 등)을 커밋해 팀원의 로컬 DB를 맞춘다. 테스트는 H2 `MODE=MySQL`에서 같은 마이그레이션을 실행한다.
- **재료 삭제:** `ingredients` 행이 보유 기록이나 레시피에서 쓰이는 동안에는 삭제할 수 없다.

## 변경 이력 (v0.3 → v0.4)

| 항목 | 기존 | 변경 | 이유 |
|---|---|---|---|
| `user_ingredients.storage_type` | MVP 미사용, NULL | API `storageType`으로 저장·조회 | 냉동·실온으로 고른 재료가 냉장으로 보이던 문제를 고쳤다. |
| `ingredient_categories` | 냉장 기본 보관일만 | `frozen_storage_days`, `room_storage_days` 추가(V10) | 냉동으로 넣은 고기가 냉장 기준(D-3)으로 잡히지 않게 한다. |
| 필수 재료 없는 레시피 | 3개가 추천에 나오지 않음 | 주재료를 필수로 수정(V11) | 다시마가 기본 양념 목록에 걸려 선택 재료가 되었다. |

## 변경 이력 (v0.2 → v0.3)

| 항목 | 기존 | 변경 | 이유 |
|---|---|---|---|
| 카테고리 | `ingredients.category` 문자열, 허용 값 8개 | `ingredient_categories` 테이블 12개 + FK | 카테고리별 기본 보관일을 서버 DB에서 관리한다. |
| 기본 관리 날짜 | 재료마다 `default_days`, 앱이 계산 | 카테고리 기본 보관일, 재료별 `default_days`는 예외값, 서버가 계산 | 재료마다 일수를 정하지 않아도 된다. |
| 레시피 데이터 | 목업 약 30개 예정 | 공공데이터포털 레시피 537개(V3) | 레시피 API 이용 승인을 받았다. |
| `recipes` 컬럼 | `name`, `instructions` | 원본 기본정보 항목 11개 추가 | 원본 항목을 모두 받기로 했다. |
| `recipe_ingredients` 컬럼 | `quantity`, `unit`, `is_required` | `amount`, `sort_order` 추가 | 원본 용량을 잃지 않고 재료를 원래 순서로 보여 준다. |
| 기본 사용자 | 시드 예정 | V2에서 id 1 추가 | 재료 저장의 FK에 필요하다. |

## 변경 이력 (v0.1 → v0.2)

| 항목 | 기존 | 변경 | 이유 |
|---|---|---|---|
| `expirationDate` 연결 | 어떤 날짜인지 미정. 임시로 `management_date`에 저장 | `management_date`로 확정. 날짜 칸을 `오늘 + default_days`로 미리 채우고 사용자가 확인 | 날짜가 인쇄되지 않은 재료도 관리할 수 있다. |
| `status` | `ACTIVE`만 쓰는 컬럼으로 유지 | 컬럼 제거 | MVP에서 쓸 곳이 없다. 소비 이력 기능이 생길 때 추가한다. |
| `is_required` | 시드를 모두 `TRUE`로 입력 | 기본 양념과 없어도 되는 재료는 `FALSE`, 추천은 필수 재료만 계산 | 양념이 없다는 이유로 레시피가 제외되는 문제를 막는다. |
| 스키마 적용 방식 | Flyway 같은 도구 도입을 검토 | Flyway 사용 | 팀원 4명의 로컬 DB를 같은 구조로 맞출 수 있다. |
| 목록에 없는 재료 | 입력하면 `ingredients` 행을 자동 생성 | 자동완성에서 고르고, 없으면 "직접 추가"를 눌러 생성 | 오타가 새 재료로 저장되는 일을 줄인다. |
| 분류/단위 테이블 | 분리 여부 미정 | 분리하지 않고 컬럼으로 유지 | MVP 범위에서는 컬럼으로 충분하다. |
| 추천 제외 기준 | 초기 설계안: 부족 5개 이상 | `recommendation-design.md`의 부족 50% 이상 | 이전 계획이며 추천 설계 문서를 기준으로 삼는다. |
| `storage_type`, `purchase_date` | 사용 범위 미정 | MVP에서는 입력받지 않고 NULL로 유지 | API v1.0 결정에 맞췄다. |
| `category` 검증 | 규칙 없음 | `api-spec.md`의 고정 목록으로 애플리케이션에서 검증 | API v1.0 결정에 맞췄다. |
