package com.lois.management.domain.reservation.service.limiter;

import java.time.LocalDate;
import java.time.LocalTime;

// 인터페이스 = 역할
public interface ReservationLimiter {
    boolean tryAcceptReservation(LocalDate resDate, LocalTime resTime);

}
