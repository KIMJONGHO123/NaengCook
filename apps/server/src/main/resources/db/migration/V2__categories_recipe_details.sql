-- 식재료 카테고리와 카테고리별 기본 보관일(냉장 기준, 일 단위).
-- 기준: capstone 카테고리별 기본 보관일 정책. '기타'는 기본 보관일이 없어 사용자가 날짜를 입력한다.
CREATE TABLE ingredient_categories (
  id                   BIGINT      NOT NULL AUTO_INCREMENT,
  name                 VARCHAR(50) NOT NULL,
  default_storage_days INT         NULL,
  default_storage_type VARCHAR(20) NULL,
  sort_order           INT         NOT NULL,
  PRIMARY KEY (id),
  UNIQUE KEY uk_ingredient_categories_name (name)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

INSERT INTO ingredient_categories (name, default_storage_days, default_storage_type, sort_order) VALUES
  ('육류',       3,    'REFRIGERATED', 1),
  ('가금류',     2,    'REFRIGERATED', 2),
  ('수산물',     2,    'REFRIGERATED', 3),
  ('채소류',     5,    'REFRIGERATED', 4),
  ('과일류',     5,    'REFRIGERATED', 5),
  ('버섯류',     3,    'REFRIGERATED', 6),
  ('유제품',     5,    'REFRIGERATED', 7),
  ('두부·콩류',  2,    'REFRIGERATED', 8),
  ('달걀류',     21,   'REFRIGERATED', 9),
  ('가공식품',   3,    'REFRIGERATED', 10),
  ('조리식품',   3,    'REFRIGERATED', 11),
  ('기타',       NULL, NULL,           12);

-- category 문자열은 위 목록의 name만 허용한다.
ALTER TABLE ingredients
  ADD CONSTRAINT fk_ingredients_category
  FOREIGN KEY (category) REFERENCES ingredient_categories (name);

ALTER TABLE user_ingredients
  ADD CONSTRAINT fk_user_ingredients_category
  FOREIGN KEY (category) REFERENCES ingredient_categories (name);

-- 레시피 기본정보 API(Grid_20150827000000000226_1)의 나머지 항목.
ALTER TABLE recipes ADD COLUMN summary VARCHAR(500) NULL;
ALTER TABLE recipes ADD COLUMN nation_code VARCHAR(20) NULL;
ALTER TABLE recipes ADD COLUMN nation_name VARCHAR(50) NULL;
ALTER TABLE recipes ADD COLUMN type_code VARCHAR(20) NULL;
ALTER TABLE recipes ADD COLUMN type_name VARCHAR(50) NULL;
ALTER TABLE recipes ADD COLUMN cooking_time VARCHAR(20) NULL;
ALTER TABLE recipes ADD COLUMN calorie VARCHAR(20) NULL;
ALTER TABLE recipes ADD COLUMN serving VARCHAR(20) NULL;
ALTER TABLE recipes ADD COLUMN level_name VARCHAR(20) NULL;
ALTER TABLE recipes ADD COLUMN main_ingredient_type VARCHAR(50) NULL;
ALTER TABLE recipes ADD COLUMN price VARCHAR(20) NULL;

-- 재료정보 API의 원문 용량(예: '1/2모', '약간')과 표시 순서.
ALTER TABLE recipe_ingredients ADD COLUMN amount VARCHAR(50) NULL;
ALTER TABLE recipe_ingredients ADD COLUMN sort_order INT NOT NULL DEFAULT 0;

-- 인증 도입 전까지 사용하는 기본 사용자.
INSERT INTO users (id, email, nickname) VALUES (1, NULL, '기본 사용자');
