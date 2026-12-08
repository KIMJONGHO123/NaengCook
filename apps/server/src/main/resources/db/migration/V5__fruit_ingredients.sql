-- 과일별 예외값이 없으면 과일류의 기본 보관일을 사용한다.
-- 직접 등록한 동명 재료는 기존 ID를 유지하고 비어 있는 분류와 단위만 채운다.
INSERT INTO ingredients (name, category, default_unit) VALUES
  ('귤', '과일류', '개'),
  ('한라봉', '과일류', '개'),
  ('천혜향', '과일류', '개'),
  ('레드향', '과일류', '개'),
  ('수박', '과일류', '개'),
  ('참외', '과일류', '개'),
  ('멜론', '과일류', '개'),
  ('복숭아', '과일류', '개'),
  ('천도복숭아', '과일류', '개'),
  ('자두', '과일류', '개'),
  ('살구', '과일류', '개'),
  ('단감', '과일류', '개'),
  ('홍시', '과일류', '개'),
  ('석류', '과일류', '개'),
  ('무화과', '과일류', '개'),
  ('망고', '과일류', '개'),
  ('블루베리', '과일류', 'g'),
  ('라즈베리', '과일류', 'g'),
  ('용과', '과일류', '개')
ON DUPLICATE KEY UPDATE
  category = COALESCE(category, '과일류'),
  default_unit = COALESCE(default_unit, VALUES(default_unit));

-- 기존 냉장고 기록이 참조하는 동명 기준 재료가 있으면 별칭보다 그 재료가 우선한다.
UPDATE ingredients SET category = COALESCE(category, '과일류'), default_unit = COALESCE(default_unit, '개')
WHERE name IN ('감귤', '밀감', '메론');

INSERT INTO ingredient_aliases (alias, ingredient_id)
SELECT v.alias, i.id
FROM (
  SELECT '감귤' AS alias, '귤' AS name
  UNION ALL SELECT '밀감', '귤'
  UNION ALL SELECT '메론', '멜론'
) v
JOIN ingredients i ON i.name = v.name
WHERE NOT EXISTS (SELECT 1 FROM ingredients x WHERE x.name = v.alias)
  AND NOT EXISTS (SELECT 1 FROM ingredient_aliases a WHERE a.alias = v.alias);
