-- 사진 인식에서 자주 나오는 이름을 기준 재료의 별칭으로 추가한다.
-- 서버는 AI가 읽은 이름이 기준 재료 이름·별칭과 정확히 같을 때만 자동 매칭한다.
-- 이미 있는 별칭은 건너뛴다.
INSERT INTO ingredient_aliases (alias, ingredient_id)
SELECT v.alias, i.id
FROM (
  SELECT '삼겹살' AS alias, '돼지고기' AS name
  UNION ALL SELECT '목살', '돼지고기'
  UNION ALL SELECT '앞다리살', '돼지고기'
  UNION ALL SELECT '한우', '쇠고기'
  UNION ALL SELECT '특란', '계란'
  UNION ALL SELECT '대란', '계란'
  UNION ALL SELECT '왕란', '계란'
) v
JOIN ingredients i ON i.name = v.name
WHERE NOT EXISTS (SELECT 1 FROM ingredient_aliases a WHERE a.alias = v.alias)
  AND NOT EXISTS (SELECT 1 FROM ingredients x WHERE x.name = v.alias);
