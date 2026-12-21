package com.lois.management.domain.reservation.service.limiter;

import java.time.LocalDate;

public interface ReservationCacheLimiter {

    void initCounters(String dailyKey, String hourlyKey, int count);

    void updatePolicy(int dailyMaxLimit, int hourlyMaxLimit);
    void clearCounters();

    void decreaseCounters(String dailyKey, String hourlyKey);
    void deletePastCounters(LocalDate today);
    void clearPastClosedFlags(LocalDate today);

    void openSlot(String key);

}
