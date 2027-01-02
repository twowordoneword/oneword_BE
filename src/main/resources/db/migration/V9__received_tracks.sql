-- 사용자가 최근에 받은 추천곡. 같은 곡이 금방 또 나오지 않게 하는 데만 쓴다.
--
-- 전에는 저장된 일기의 곡만 보고 뺐다. 그래서 일기를 지우거나 다시 뽑기에서 고르지 않은 곡은
-- 곧바로 또 나올 수 있었다. 일기와 따로 두어, 일기를 지워도 남는다.
-- 제외 기간이 지난 줄은 그 사용자가 다음에 곡을 받을 때 지운다.
CREATE TABLE IF NOT EXISTS received_tracks (
    user_id     BIGINT      NOT NULL,
    track_id    BIGINT      NOT NULL,
    rec_date    DATE        NOT NULL,
    received_at DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    PRIMARY KEY (user_id, track_id),
    KEY idx_received_tracks_track (track_id),
    CONSTRAINT fk_received_tracks_user  FOREIGN KEY (user_id)  REFERENCES users  (id) ON DELETE CASCADE,
    CONSTRAINT fk_received_tracks_track FOREIGN KEY (track_id) REFERENCES tracks (id) ON DELETE CASCADE
) ENGINE=InnoDB;

-- 이미 쓰던 사람도 최근에 받은 곡이 바로 또 나오지 않도록 지금까지의 추천곡을 옮긴다.
INSERT INTO received_tracks (user_id, track_id, rec_date)
SELECT r.user_id, r.track_id, MAX(r.rec_date)
FROM (
    SELECT user_id, first_track_id AS track_id, rec_date
    FROM daily_recommendations WHERE first_track_id IS NOT NULL
    UNION ALL
    SELECT user_id, second_track_id, rec_date
    FROM daily_recommendations WHERE second_track_id IS NOT NULL
    UNION ALL
    SELECT d.user_id, dt.track_id, d.diary_date
    FROM diary_tracks dt JOIN diaries d ON d.id = dt.diary_id
    WHERE dt.role = 'RECOMMENDED'
) r
WHERE r.rec_date >= CURRENT_DATE - INTERVAL 15 DAY
GROUP BY r.user_id, r.track_id;
