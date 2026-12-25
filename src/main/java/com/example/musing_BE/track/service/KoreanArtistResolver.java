package com.example.musing_BE.track.service;

import com.example.musing_BE.track.domain.KoreanText;
import com.example.musing_BE.track.repository.TrackRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Limit;
import org.springframework.stereotype.Component;

/**
 * 한국 가수인지 판정한다.
 *
 * <p>이름에 한글이 있는지만 보면 양쪽으로 틀린다. BLACKPINK·PLAVE는 해외 가수가 되고,
 * 한국 스토어가 한글로 적어 주는 요루시카·후지이 카제는 한국 가수가 된다.
 * 그래서 수집 배치가 저장해 둔 값을 먼저 보고, 처음 보는 가수일 때만 한글 여부로 짐작한다.
 */
@Component
@RequiredArgsConstructor
public class KoreanArtistResolver {

    private final TrackRepository trackRepository;

    public boolean isKorean(String artist) {
        if (artist == null || artist.isBlank()) return false;
        return trackRepository.findKnownKorean(artist, Limit.of(1)).stream()
                .findFirst()
                .orElseGet(() -> KoreanText.containsHangul(artist));
    }
}
