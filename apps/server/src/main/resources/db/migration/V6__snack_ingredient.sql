-- 포장 과자를 직접 선택할 때 사용할 단위. 보관일은 제품 표시를 입력한다.
INSERT INTO ingredients (name, category, default_unit)
VALUES ('과자', '기타', '봉지')
ON DUPLICATE KEY UPDATE
  category = COALESCE(category, '기타'),
  default_unit = COALESCE(default_unit, '봉지');
