-- FreqBlog에는 한국 곡이 영어 제목으로만 등록된 경우가 많다(야생화 → Wild Flower).
-- 한글 제목으로 못 찾은 곡을 다시 물어볼 때 쓰는, 애플 미국 스토어의 표기다. 앱에는 내보내지 않는다.
ALTER TABLE tracks
    ADD COLUMN english_name   VARCHAR(255) NULL,
    ADD COLUMN english_artist VARCHAR(255) NULL;
