-- 추천 후보 곡과 감정값(valence·energy 등)을 다른 DB로 옮길 INSERT 문을 만든다.
-- 감정값이 아직 없는 곡도 함께 옮긴다. 운영 서버가 매일 새벽에 이어서 채운다.
--
-- 감정값은 배치가 FreqBlog에서 받아 tracks 표에 저장한 것이라, 새 운영 DB에는 한 곡도 없다.
-- 다시 받으면 외부 호출 한도를 쓰므로 이미 모아 둔 값을 옮긴다.
-- (추천 공식의 가중치는 application.yaml에 있어 서버와 함께 배포된다.)
--
--   mysql --default-character-set=utf8mb4 -N -r -h 127.0.0.1 -u musing -p musing < deploy/export-tracks.sql > tracks-seed.sql
--
-- 사용자가 직접 고른 곡(origin = USER)은 넣지 않는다.
-- id는 옮기지 않는다. 운영 DB에 이미 있는 곡은 빈 값만 채우므로 여러 번 넣어도 된다.
SELECT 'SET NAMES utf8mb4;';
SELECT CONCAT(
    'INSERT INTO tracks (name, artist, isrc, album, artwork_url, preview_url, valence, energy, acousticness, tempo,',
    ' features_source, features_fetched_at, origin, genre, is_korean,',
    ' english_name, english_artist, features_retry_after) VALUES (',
    CONCAT_WS(',',
        QUOTE(name), QUOTE(artist), QUOTE(isrc), QUOTE(album), QUOTE(artwork_url), QUOTE(preview_url),
        QUOTE(valence), QUOTE(energy), QUOTE(acousticness), QUOTE(tempo),
        QUOTE(features_source), QUOTE(features_fetched_at), QUOTE(origin), QUOTE(genre),
        COALESCE(is_korean + 0, 'NULL'),
        QUOTE(english_name), QUOTE(english_artist), QUOTE(features_retry_after)),
    ') ON DUPLICATE KEY UPDATE',
    ' album = COALESCE(tracks.album, VALUES(album)),',
    ' artwork_url = COALESCE(tracks.artwork_url, VALUES(artwork_url)),',
    ' preview_url = COALESCE(tracks.preview_url, VALUES(preview_url)),',
    ' valence = COALESCE(tracks.valence, VALUES(valence)),',
    ' energy = COALESCE(tracks.energy, VALUES(energy)),',
    ' acousticness = COALESCE(tracks.acousticness, VALUES(acousticness)),',
    ' tempo = COALESCE(tracks.tempo, VALUES(tempo)),',
    ' features_source = COALESCE(tracks.features_source, VALUES(features_source)),',
    ' features_fetched_at = COALESCE(tracks.features_fetched_at, VALUES(features_fetched_at)),',
    ' genre = COALESCE(tracks.genre, VALUES(genre)),',
    ' is_korean = COALESCE(tracks.is_korean, VALUES(is_korean)),',
    ' english_name = COALESCE(tracks.english_name, VALUES(english_name)),',
    ' english_artist = COALESCE(tracks.english_artist, VALUES(english_artist));')
FROM tracks
WHERE origin IN ('CHART', 'SURVEY')
  AND preview_url IS NOT NULL
ORDER BY id;
