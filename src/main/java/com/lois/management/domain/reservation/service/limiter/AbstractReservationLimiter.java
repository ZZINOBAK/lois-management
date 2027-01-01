package com.lois.management.domain.reservation.service.limiter;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

import java.time.LocalDate;
import java.time.LocalTime;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;

// 추상클래스 = 코드 재사용
@RequiredArgsConstructor
@Slf4j
public abstract class AbstractReservationLimiter implements ReservationLimiter {

    private final Map<String, AtomicBoolean> isClosedMap = new ConcurrentHashMap<>();

    // 실시간으로 변경 가능하도록 volatile boolean으로 선언
    private volatile boolean enableFastFail = true;

    // 외부에서 켜고 끌 수 있는 리모컨 버튼(메서드)을 제공합니다.
    public final void setEnableFastFail(boolean enableFastFail) {
        this.enableFastFail = enableFastFail;
    }

    // 자식들이 만석을 감지하면 외부에서 이 리모컨을 눌러 팻말을 잠급니다.
    protected final void closeSlot(String cacheKey) {
        AtomicBoolean closed = isClosedMap.computeIfAbsent(
                cacheKey, key -> new AtomicBoolean(false));

        if (!closed.getAndSet(true)) {
            log.info("예약 슬롯 마감 cacheKey={}", cacheKey);
        }
    }

    // 💡 [여기에 추가] 닫혔던 팻말을 다시 활짝 열어주는 오프너 메서드
    public final void openSlot(String cacheKey) {
        isClosedMap.computeIfAbsent(cacheKey, key -> new AtomicBoolean(false))
                .set(false);

        log.info("예약 슬롯 개방 cacheKey={}", cacheKey);
    }

    public final void clearClosedFlags() {
        isClosedMap.clear();
        log.info("모든 예약 슬롯의 마감 플래그 초기화 완료");
    }

    public final void clearPastClosedFlags(LocalDate today) {
        this.isClosedMap.keySet().removeIf(key -> {
            try {
                // 날짜 키와 시간대 키 모두 콜론 앞부분이 날짜입니다.
                String datePart = key.split(":")[0];
                LocalDate cacheDate = LocalDate.parse(datePart);

                return cacheDate.isBefore(today);
            } catch (Exception e) {
                return false;
            }
        });

        log.info("이전 날짜의 예약 슬롯 마감 플래그 정리 완료 today={}", today);
    }

    protected final boolean tryCheckFlag(LocalDate date, LocalTime time) {
        String dailyCacheKey = date.toString() + ":DAILY";
        String hourlyCacheKey = date.toString() + ":" + time.getHour();

        if (enableFastFail
                && isClosedMap.computeIfAbsent(dailyCacheKey, key -> new AtomicBoolean(false)).get()) {
            log.debug("당일 마감으로 예약 요청 차단 cacheKey={}", dailyCacheKey);
            return false;
        }

        if (enableFastFail
                && isClosedMap.computeIfAbsent(hourlyCacheKey, key -> new AtomicBoolean(false)).get()) {
            log.debug("시간대 마감으로 예약 요청 차단 cacheKey={}", hourlyCacheKey);
            return false;
        }

        return true;
    }



    @Override
    public final boolean tryAcceptReservation(LocalDate resDate, LocalTime resTime) {
        beforeAcceptReservation();

        boolean accepted;
        try {
            log.debug("플래그 체크 resDate={} resTime={}", resDate, resTime);
            if (!tryCheckFlag(resDate, resTime)) {
                accepted = false;
            } else {
                accepted = doTryAcceptReservation(resDate, resTime);
            }
        } catch (RuntimeException | Error e) {
            abortAcceptReservation();
            throw e;
        }

        afterAcceptReservation();
        return accepted;
    }

    protected abstract boolean doTryAcceptReservation(LocalDate resDate, LocalTime resTime);

    // 예약 접수 직전에 호출된다. 기본은 아무것도 하지 않는다.
    protected void beforeAcceptReservation() {
    }

    // 예약 접수가 끝난 뒤(성공·실패 모두) 호출된다. 기본은 아무것도 하지 않는다.
    protected void afterAcceptReservation() {
    }

    // 예약 접수 도중 예외가 나면 호출된다. 기본은 아무것도 하지 않는다.
    protected void abortAcceptReservation() {
    }

}

