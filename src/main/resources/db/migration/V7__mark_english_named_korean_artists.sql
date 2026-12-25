-- 이름에 한글이 없어 해외 곡으로 저장된 한국 가수의 곡을 바로잡는다.
-- 그대로 두면 해외 곡을 고른 사람에게 한국 곡이 추천되고, 그 반대도 막힌다.
-- 앞으로 모으는 곡은 수집 배치가 가수 목록(docs/catalog_artists.json)의 값으로 표시한다.
UPDATE tracks
SET is_korean = TRUE
WHERE artist IN (
    'BLACKPINK', 'E SENS', 'INFINITE', 'Loopy', 'Luci Gang', 'NCT WISH', 'NMIXX', 'PLAVE', 'San E',
    'Slom', 'Slom & Mike Gao', 'Valo & Slom', 'SUMIN', 'SUMIN & Slom', 'SUMIN, Slom & Devin Morrison',
    'TOIL', 'jisokuryClub', 'uwallnamu'
);
