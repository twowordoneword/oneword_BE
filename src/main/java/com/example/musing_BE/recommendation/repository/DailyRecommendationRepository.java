package com.example.musing_BE.recommendation.repository;

import com.example.musing_BE.recommendation.entity.DailyRecommendation;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.LocalDate;
import java.util.Optional;

public interface DailyRecommendationRepository extends JpaRepository<DailyRecommendation, Long> {

    /**
     * 그날 행이 없으면 빈 행을 만들고, 있든 없든 그 행에 <b>배타 잠금</b>을 건다. 값은 바꾸지 않는다.
     *
     * <p>"조회해서 없으면 저장"으로 만들면 받기를 두 번 누를 때 둘 다 없다고 보고 둘 다 INSERT해
     * 하나가 유니크 제약에 걸린다. 그 예외는 트랜잭션에 롤백 표시를 남겨 같은 트랜잭션에서
     * 다시 읽을 수도 없다.
     *
     * <p>{@code INSERT IGNORE}도 쓰지 않는다. 중복을 만나면 그 행에 <b>공유</b> 잠금만 남기는데,
     * 동시에 들어온 세션들이 그 상태에서 각자 {@code FOR UPDATE}로 올리려다 서로를 기다려 데드락이 났다
     * (받기 동시 요청 테스트에서 재현). {@code ON DUPLICATE KEY UPDATE}는 처음부터 배타 잠금을 잡아
     * 늦은 쪽이 줄을 서서 기다리게 된다.
     */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query(value = """
            INSERT INTO daily_recommendations (user_id, rec_date, reroll_used)
            VALUES (:userId, :date, FALSE)
            ON DUPLICATE KEY UPDATE user_id = user_id
            """, nativeQuery = true)
    void insertIfAbsent(@Param("userId") Long userId, @Param("date") LocalDate date);

    /**
     * 받기·다시 뽑기·기록 저장이 같은 행을 동시에 고치지 않도록 행을 잠근 채 읽는다.
     *
     * <p>{@code @Lock(PESSIMISTIC_WRITE)}를 쓰지 않는다. MySQL 다이얼렉트가 {@code FOR UPDATE OF 별칭}을
     * 만드는데 MariaDB는 이 문법을 모른다. 네이티브 {@code FOR UPDATE}는 둘 다에서 돈다.
     */
    @Query(value = """
            SELECT * FROM daily_recommendations
            WHERE user_id = :userId AND rec_date = :date
            FOR UPDATE
            """, nativeQuery = true)
    Optional<DailyRecommendation> findForUpdate(@Param("userId") Long userId, @Param("date") LocalDate date);

    Optional<DailyRecommendation> findByUserIdAndRecDate(Long userId, LocalDate recDate);

    void deleteByUserId(Long userId);
}
