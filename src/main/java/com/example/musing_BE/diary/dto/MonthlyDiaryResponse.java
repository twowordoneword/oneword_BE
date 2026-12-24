package com.example.musing_BE.diary.dto;

import com.example.musing_BE.diary.entity.Diary;
import com.example.musing_BE.track.entity.Track;
import java.time.LocalDate;
import java.util.List;

/** 캘린더용 월별 기록. API_SPEC 2.1. 기록 있는 날만 반환. */
public record MonthlyDiaryResponse(
        String month,
        List<DayItem> days
) {
    public record DayItem(
            LocalDate date,
            boolean hasMusic,
            String coverArtworkUrl
    ) {
        public static DayItem from(Diary d) {
            // hasMusic(음악 등록 여부)은 '나의 음악(MY)' 기준.
            // 커버는 앱 메인의 책 표지와 같게: 추천곡(RECOMMENDED) 우선, 없으면 MY.
            Track cover = d.getTodayTrack() != null ? d.getTodayTrack() : d.getMyTrack();
            String url = cover != null ? cover.getArtworkUrl() : null;
            return new DayItem(d.getDiaryDate(), d.hasMusic(), url);
        }
    }

    public static MonthlyDiaryResponse of(String month, List<Diary> diaries) {
        return new MonthlyDiaryResponse(month, diaries.stream().map(DayItem::from).toList());
    }
}
