package com.lois.management.domain.reservation.dto;

import lombok.Data;

//@Data == @Getter, @Setter, @RequiredArgsConstructor, @ToString, @EqualsAndHashCode
@Data
public class GeminiReservation {
    private Integer month;
    private Integer day;
    private String resTime;
    private String cakeFlavor;
    private Integer cakeSize;
    private String contact;
    private String note;
    private Boolean isPaid;
}
