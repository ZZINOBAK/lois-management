package com.lois.management.domain.reservation.service.limiter;

import java.time.LocalDate;

public interface InMemoryReservationLimiter {

    void initCounters(String dailyKey, String hourlyKey, int count);

    void updatePolicy(int dailyMaxLimit, int hourlyMaxLimit);
    void clearCounters();

    void decreaseCounters(String dailyKey, String hourlyKey);
    void deletePastCounters(LocalDate today);
    void clearPastClosedFlags(LocalDate today);

    void openSlot(String key);

    void clearClosedFlags();

    /* 재동기화용 쓰기 잠금. 진행 중인 예약 접수가 끝나기를 waitMs까지 기다린다. */
    boolean tryLockForResync(long waitMs) throws InterruptedException;

    void unlockForResync();

}
