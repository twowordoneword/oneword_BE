package com.example.musing_BE.stats.service;

import com.example.musing_BE.common.time.RecordDateProvider;
import com.example.musing_BE.diary.repository.DiaryRepository;
import com.example.musing_BE.diary.repository.DiaryTrackRepository;
import com.example.musing_BE.security.CurrentUserProvider;
import com.example.musing_BE.stats.dto.StatsResponse;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;
import java.util.List;

@Service
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class StatsService {

    private final DiaryRepository diaryRepository;
    private final DiaryTrackRepository diaryTrackRepository;
    private final CurrentUserProvider currentUserProvider;
    private final RecordDateProvider recordDateProvider;

    public StatsResponse getStats() {
        Long userId = currentUserProvider.getCurrentUserId();
        long totalDiaries = diaryRepository.countByUserId(userId);
        // 아카이브에 보이는 개수와 같아야 한다. 추천곡도 그날 기록의 일부로 함께 보여주므로
        // MY만 세면 서랍의 숫자와 아카이브 목록이 어긋난다.
        long totalMusic = diaryTrackRepository.countByDiaryUserId(userId);

        LocalDate today = recordDateProvider.today();
        boolean todayWritten = diaryRepository.existsByUserIdAndDiaryDate(userId, today);
        long currentStreak = calculateCurrentStreak(today, diaryRepository.findDiaryDatesByUserIdOrderByDiaryDateDesc(userId));

        return new StatsResponse(totalDiaries, totalMusic, currentStreak, todayWritten);
    }

    private long calculateCurrentStreak(LocalDate today, List<LocalDate> datesDesc) {
        if (datesDesc.isEmpty()) {
            return 0;
        }
        LocalDate latest = datesDesc.getFirst();
        if (latest.isBefore(today.minusDays(1))) {
            return 0;
        }

        long streak = 0;
        LocalDate cursor = latest;
        for (LocalDate date : datesDesc) {
            if (!date.equals(cursor)) {
                break;
            }
            streak++;
            cursor = cursor.minusDays(1);
        }
        return streak;
    }
}
