ALTER TABLE users ADD COLUMN kakao_user_id VARCHAR(100) NULL;
ALTER TABLE users ADD UNIQUE KEY uk_users_kakao_user_id (kakao_user_id);
