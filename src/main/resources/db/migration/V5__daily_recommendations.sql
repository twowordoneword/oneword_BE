-- 오늘의 곡 추천 상태. 사용자·날짜마다 한 줄이다.
--
-- 앱을 껐다 켜도 받은 곡이 그대로 보이고, 다시 뽑기를 하루 한 번으로 막기 위해 서버가 기억한다.
-- 기분·날씨는 여기에도 저장하지 않는다. 추천 요청에 실려 와서 곡을 고르는 데만 쓰고 버린다.
--
-- first_* 는 처음 받은 곡, second_* 는 다시 뽑은 곡이다. *_seed_track_id 는 그때 고른 '나의 음악'이다.
-- 기록을 지우면 곡 칸은 비우지만 reroll_used 는 남긴다. 지우고 다시 받아도 다시 뽑기는 늘지 않는다.
CREATE TABLE IF NOT EXISTS daily_recommendations (
    id                   BIGINT   NOT NULL AUTO_INCREMENT,
    user_id              BIGINT   NOT NULL,
    rec_date             DATE     NOT NULL,
    first_track_id       BIGINT   NULL,
    first_seed_track_id  BIGINT   NULL,
    second_track_id      BIGINT   NULL,
    second_seed_track_id BIGINT   NULL,
    reroll_used          BOOLEAN  NOT NULL DEFAULT FALSE,
    created_at           DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at           DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    PRIMARY KEY (id),
    UNIQUE KEY uq_daily_rec_user_date (user_id, rec_date),
    CONSTRAINT fk_daily_rec_user        FOREIGN KEY (user_id)              REFERENCES users  (id) ON DELETE CASCADE,
    CONSTRAINT fk_daily_rec_first       FOREIGN KEY (first_track_id)       REFERENCES tracks (id) ON DELETE SET NULL,
    CONSTRAINT fk_daily_rec_first_seed  FOREIGN KEY (first_seed_track_id)  REFERENCES tracks (id) ON DELETE SET NULL,
    CONSTRAINT fk_daily_rec_second      FOREIGN KEY (second_track_id)      REFERENCES tracks (id) ON DELETE SET NULL,
    CONSTRAINT fk_daily_rec_second_seed FOREIGN KEY (second_seed_track_id) REFERENCES tracks (id) ON DELETE SET NULL
) ENGINE=InnoDB;
