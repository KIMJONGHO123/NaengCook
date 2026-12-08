-- 필수 재료가 하나도 없어 추천에 나오지 않던 레시피 3개를 고친다.
-- 주재료 다시마가 V3 생성 스크립트의 기본 양념 목록에 걸려 선택 재료가 되었다.
-- 레시피 이름에 드러나는 주재료만 필수로 둔다(V3는 머지되어 수정하지 않는다).
UPDATE recipe_ingredients SET is_required = TRUE WHERE recipe_id = 17  AND ingredient_id = 104; -- 다시마냉국: 다시마
UPDATE recipe_ingredients SET is_required = TRUE WHERE recipe_id = 41  AND ingredient_id = 104; -- 두부다시마말이: 다시마
UPDATE recipe_ingredients SET is_required = TRUE WHERE recipe_id = 41  AND ingredient_id = 146; -- 두부다시마말이: 두부
UPDATE recipe_ingredients SET is_required = TRUE WHERE recipe_id = 300 AND ingredient_id = 104; -- 다시마볶음: 다시마
