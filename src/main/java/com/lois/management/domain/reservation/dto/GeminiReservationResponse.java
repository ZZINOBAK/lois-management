package com.lois.management.domain.reservation.dto;

import com.lois.management.domain.reservation.dto.GeminiReservation;
import lombok.Data;

import java.util.List;

//@Data == @Getter, @Setter, @RequiredArgsConstructor, @ToString, @EqualsAndHashCode
@Data
public class GeminiReservationResponse {
    private List<GeminiReservation> response;

}
