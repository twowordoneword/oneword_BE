package com.example.musing_BE.track.dto;

/**
 * 감정값을 물어볼 곡.
 *
 * @param englishName   미국 스토어의 제목. 모르거나 한국 표기와 같으면 null
 * @param englishArtist 미국 스토어의 가수 이름
 */
public record FeatureTarget(Long id, String name, String artist, String englishName, String englishArtist) {

    public boolean hasEnglish() {
        return englishName != null && englishArtist != null;
    }
}
