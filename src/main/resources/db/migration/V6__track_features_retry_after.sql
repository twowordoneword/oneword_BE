-- FreqBlog이 "분석할 음원이 없다"고 답한 곡을 언제 다시 물어볼지 기억한다.
--
-- 이 값이 없으면 못 찾는 곡이 대기열 맨 앞에 남아 매번 다시 조회되고, 뒤의 곡은 차례가 오지 않는다.
-- NULL이면 바로 물어봐도 된다.
ALTER TABLE tracks
    ADD COLUMN features_retry_after DATETIME NULL;
