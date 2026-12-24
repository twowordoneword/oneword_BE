-- 통합 테스트 전용 DB.
-- 테스트는 users 테이블을 통째로 비우므로 개발용(musing)과 반드시 분리한다.
CREATE DATABASE IF NOT EXISTS musing_test
    CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci;

GRANT ALL PRIVILEGES ON musing_test.* TO 'musing'@'%';
FLUSH PRIVILEGES;
