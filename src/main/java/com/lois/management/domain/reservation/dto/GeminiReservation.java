package com.lois.management.domain.reservation.dto;

import lombok.Data;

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
}
