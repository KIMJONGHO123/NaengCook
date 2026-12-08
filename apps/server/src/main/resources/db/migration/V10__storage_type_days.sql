-- 보관 방법별 카테고리 기본 보관일. 기존 default_storage_days는 냉장 기준이다.
-- NULL이면 그 보관 방법의 기본값이 없어 사용자가 날짜를 직접 입력한다(예: 육류 실온 보관은 권장하지 않음).
-- 가정용 냉동(-18℃)·실온 보관의 보수적인 초기값이며, 팀 검토 후 새 마이그레이션으로 조정한다.
ALTER TABLE ingredient_categories ADD COLUMN frozen_storage_days INT NULL;
ALTER TABLE ingredient_categories ADD COLUMN room_storage_days INT NULL;

UPDATE ingredient_categories SET frozen_storage_days = 90, room_storage_days = NULL WHERE name = '육류';
UPDATE ingredient_categories SET frozen_storage_days = 90, room_storage_days = NULL WHERE name = '가금류';
UPDATE ingredient_categories SET frozen_storage_days = 60, room_storage_days = NULL WHERE name = '수산물';
UPDATE ingredient_categories SET frozen_storage_days = 30, room_storage_days = 3    WHERE name = '채소류';
UPDATE ingredient_categories SET frozen_storage_days = 60, room_storage_days = 3    WHERE name = '과일류';
UPDATE ingredient_categories SET frozen_storage_days = 30, room_storage_days = NULL WHERE name = '버섯류';
UPDATE ingredient_categories SET frozen_storage_days = 30, room_storage_days = NULL WHERE name = '유제품';
UPDATE ingredient_categories SET frozen_storage_days = 30, room_storage_days = NULL WHERE name = '두부·콩류';
UPDATE ingredient_categories SET frozen_storage_days = NULL, room_storage_days = NULL WHERE name = '달걀류';
UPDATE ingredient_categories SET frozen_storage_days = 30, room_storage_days = NULL WHERE name = '가공식품';
UPDATE ingredient_categories SET frozen_storage_days = 30, room_storage_days = NULL WHERE name = '조리식품';
