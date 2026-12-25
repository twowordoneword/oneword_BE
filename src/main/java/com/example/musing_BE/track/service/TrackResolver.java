package com.example.musing_BE.track.service;

import com.example.musing_BE.diary.dto.TrackDto;
import com.example.musing_BE.track.repository.TrackRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 일기에서 들어온 곡을 곡 마스터(tracks)에 확보한다.
 *
 * <p><b>{@code REQUIRES_NEW}를 쓰지 않는다.</b> 처음에는 곡 저장 경쟁을 재시도로 넘기려고
 * 별도 트랜잭션으로 뒀는데, 그러면 안쪽에서 곡을 커밋한 뒤 바깥(일기) 트랜잭션이 그 행을
 * FK로 참조하게 된다. MariaDB는 이때 자기 읽기 시점보다 나중에 만들어진 부모 행이라며
 * {@code Record has changed since last read in table 'diary_tracks'}로 INSERT를 거절한다.
 * 재현되는 실패라, 드물게 일어나는 경쟁보다 훨씬 나쁘다. 호출부 트랜잭션에 합류시킨다.
 *
 * <p>대신 동시 저장 경쟁은 지금 처리되지 않는다 — 곡 upsert를 단일 문장으로 바꾸는 후속 작업이 필요하다.
 *
 * <p>배치 경로의 {@code TrackUpsertService}와 목적이 같지만, 그쪽은 수집 DTO를 받아
 * 장르·유입경로까지 채우므로 합치지 않았다.
 */
@Service
@RequiredArgsConstructor
public class TrackResolver {

    private final TrackRepository trackRepository;
    private final KoreanArtistResolver koreanArtistResolver;

    /**
     * 이미 있으면 메타(앨범·커버·미리듣기)를 갱신해 재사용하고, 없으면 새로 넣는다.
     *
     * @return 곡 마스터 id
     */
    @Transactional
    public Long resolveId(TrackDto dto) {
        return trackRepository.findByNameAndArtist(dto.name(), dto.artist())
                .map(existing -> {
                    existing.updateMeta(dto.album(), dto.artworkUrl(), dto.previewUrl());
                    return existing.getId();
                })
                // saveAndFlush로 INSERT를 지금 보낸다. 커밋까지 미루면 제약 위반이 호출부가 아니라
                // 트랜잭션 커밋 시점에 터져 재시도 지점을 잡기 어렵다.
                .orElseGet(() -> trackRepository.saveAndFlush(dto.toNewEntity(koreanArtistResolver.isKorean(dto.artist()))).getId());
    }
}
