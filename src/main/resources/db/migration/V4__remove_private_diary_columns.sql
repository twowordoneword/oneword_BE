-- 기분·날씨·한마디는 기기에만 저장하는 정책이다. 서버의 기록에는 곡만 남긴다.
-- 이 마이그레이션은 되돌릴 수 없다. 컬럼의 값은 지워지면 복구되지 않는다.

-- 1) CHECK 제약을 먼저 지운다.
-- 제약이 참조하는 컬럼을 먼저 지우면 실패하기 때문이다.
-- 초기에 ddl-auto로 만들어진 DB에는 이 제약이 없을 수 있어 있는지 확인한 뒤 지운다.
SET @drop_chk_mood = IF(
    EXISTS(
        SELECT 1
        FROM information_schema.table_constraints
        WHERE constraint_schema = DATABASE()
          AND table_name = 'diaries'
          AND constraint_name = 'chk_diaries_mood'
    ),
    'ALTER TABLE diaries DROP CONSTRAINT chk_diaries_mood',
    'SELECT 1'
);
PREPARE stmt FROM @drop_chk_mood;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

SET @drop_chk_weather = IF(
    EXISTS(
        SELECT 1
        FROM information_schema.table_constraints
        WHERE constraint_schema = DATABASE()
          AND table_name = 'diaries'
          AND constraint_name = 'chk_diaries_weather'
    ),
    'ALTER TABLE diaries DROP CONSTRAINT chk_diaries_weather',
    'SELECT 1'
);
PREPARE stmt FROM @drop_chk_weather;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

-- 2) 컬럼을 지운다.
ALTER TABLE diaries
    DROP COLUMN title,
    DROP COLUMN body,
    DROP COLUMN mood,
    DROP COLUMN weather;
