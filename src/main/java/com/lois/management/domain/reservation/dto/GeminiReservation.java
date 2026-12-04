package com.lois.management.domain.reservation.dto;

import com.fasterxml.jackson.annotation.JsonAlias;
import lombok.Data;

import java.util.List;

//@Data == @Getter, @Setter, @RequiredArgsConstructor, @ToString, @EqualsAndHashCode
@Data
public class GeminiReservation {
    private Integer month;
    private Integer day;
    private String resTime;
    private String cakeFlavor;
    // Gemini 응답 스키마에는 없음. cakeFlavor로 DB 케이크를 찾아 서버에서 채움 (못 찾으면 null)
    private Long cakeId;
    private Integer cakeSize;
    private String contact;
    private String note;
    private Boolean isPaid;
    // 사진 속 예약 위치 [ymin, xmin, ymax, xmax], 사진 전체를 0~1000으로 본 비율. 화면에서 사진 조각을 자를 때 사용
    // Gemini 응답은 box_2d(Gemini 좌표 표준 이름)로 받고, 화면에는 box로 전달
    @JsonAlias("box_2d")
    private List<Integer> box;
}
