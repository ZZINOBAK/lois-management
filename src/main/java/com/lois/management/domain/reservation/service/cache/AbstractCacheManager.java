package com.lois.management.domain.reservation.service.cache;

import com.lois.management.domain.reservation.ReservationPolicy;
import com.lois.management.domain.reservation.service.limiter.InMemoryReservationLimiter;
import com.lois.management.domain.reservation.dto.ReservationCountDto;
import com.lois.management.domain.reservation.mapper.ReservationMapper;
import com.lois.management.domain.reservation.mapper.ReservationPolicyMapper;
import jakarta.annotation.PostConstruct;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;

import java.time.LocalDate;
import java.time.LocalTime;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;

@RequiredArgsConstructor
@Slf4j
public abstract class AbstractCacheManager implements ReservationCacheManager {
    protected final ReservationPolicyMapper reservationPolicyMapper;
    protected final ReservationMapper reservationMapper;
    protected final InMemoryReservationLimiter guard;

    protected final Map<String, Integer> policyCache = new ConcurrentHashMap<>();

    // 재동기화 시 쓰기 잠금을 기다리는 시간(ms)과 시도 횟수
    @Value("${reservation.cache.resync-lock-wait-ms:3000}")
    private long resyncLockWaitMs;

    @Value("${reservation.cache.resync-max-attempts:3}")
    private int resyncMaxAttempts;

    @PostConstruct
    @Override
    public void initCache() {
        // 1. 정책 확인 후 초기화 캐싱
        // db에서 정책 가져오기
        ReservationPolicy policy = reservationPolicyMapper.selectLatestPolicy();
        if (policy != null) {
            // 하루당 정책 캐싱
            policyCache.put("dailyMax", policy.getDailyMaxLimit());
            // 시간당 정책 캐싱
            policyCache.put("hourlyMax", policy.getHourlyMaxLimit());
            // 락킹 리미터 변수에 정책 넣어주기(dailyMaxLimit, hourlyMaxLimit)
            guard.updatePolicy(policy.getDailyMaxLimit(), policy.getHourlyMaxLimit());
        }

        // 2~3. 카운트 비우고 DB에서 오늘부터 60일치 채우기 (Warm-up)
        reloadCountersFromDb();

        log.info("🔥 [인메모리 캐시] 서버 기동 즉시 전체 예약 수량 동기화 완료!");
    }

    // 30분마다 카운트를 DB 기준으로 다시 맞춘다.
    // 커밋 전 예약 접수가 있으면 쓰기 잠금을 resyncLockWaitMs까지 기다리고, resyncMaxAttempts번 모두 못 잡으면 이번 회차는 건너뛴다.
    @Scheduled(initialDelay = 30, fixedDelay = 30, timeUnit = TimeUnit.MINUTES)
    @Override
    public void resyncCache() {
        for (int attempt = 1; attempt <= resyncMaxAttempts; attempt++) {
            boolean locked;
            try {
                locked = guard.tryLockForResync(resyncLockWaitMs);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                log.info("⚠️ [카운트 재동기화] 대기 중 중단되어 이번 회차를 건너뜁니다.");
                return;
            }

            if (!locked) {
                log.info("⏳ [카운트 재동기화] 진행 중인 예약이 있어 대기 시간 초과 (" + attempt + "/" + resyncMaxAttempts + ")");
                continue;
            }

            try {
                reloadCountersFromDb();
                guard.clearClosedFlags();
            } finally {
                guard.unlockForResync();
            }
            log.info("🔄 [카운트 재동기화] DB 기준으로 예약 수량 재동기화 완료");
            return;
        }
        log.info("⚠️ [카운트 재동기화] 잠금을 얻지 못해 이번 회차를 건너뜁니다. 다음 주기에 다시 시도합니다.");

    }

    // 카운트를 비우고 DB에서 오늘부터 60일간 예약 수량을 다시 채운다.
    private void reloadCountersFromDb() {
        guard.clearCounters();

        // 3. DB에서 오늘 이후 데이터 가져와서 락킹 리미터 내 맵 채우기 (Warm-up)
        LocalDate startDate = LocalDate.now();
        LocalDate endDate = startDate.plusDays(60);

        // db에서 오늘부터 60일간 예약 데이터 가져오기
        List<ReservationCountDto> reservationCounts = reservationMapper.countReservationsBetween(startDate, endDate);
//        afterbringdata(reservationCounts);
        for (ReservationCountDto dto : reservationCounts) {
            String dailyKey = dto.resDate().toString(); //"2026-06-10"
            String hourlyKey = dto.resDate().toString() + ":" + dto.resTime().getHour(); //"2026-06-10:15"
            guard.initCounters(dailyKey, hourlyKey, dto.count());
        }

    }
//    protected abstract void afterbringdata(List<ReservationCountDto> reservationCounts);


    @Override   // 예약 취소 시 락킹 리미터 캐시 데이터 수정
    public void evictCache(LocalDate date, LocalTime time) {
        String dailyCacheKey = date.toString(); //"2026-06-10"
        String hourlyCacheKey = date.toString() + ":" + time.getHour(); //"2026-06-10:15"

        forEvictCache(dailyCacheKey, hourlyCacheKey);

        guard.openSlot(dailyCacheKey + ":DAILY");
        guard.openSlot(hourlyCacheKey);
    }

    protected abstract void forEvictCache(String dailyCacheKey, String hourlyCacheKey);

    @Override
    public void clearPastCache(LocalDate date, LocalTime time) {
        LocalDate today = LocalDate.now();

//        guard.getDailyReservationCounter().keySet().removeIf(key -> {
//            try {
//                LocalDate cacheDate = LocalDate.parse(key);
//                return cacheDate.isBefore(today);
//            } catch (Exception e) {
//                return false;
//            }
//        });
//        guard.getHourlyReservationCounter().keySet().removeIf(key -> {
//            try {
//                String datePart = key.split(":")[0];
//                LocalDate cacheDate = LocalDate.parse(datePart);
//                return cacheDate.isBefore(today);
//            } catch (Exception e) {
//                return false;
//            }
//        });

        guard.deletePastCounters(today);
        guard.clearPastClosedFlags(today);

        System.out.println("🧹 [" + this.getClass().getSimpleName() + " 자정 대청소 완료] " + today + " 이전의 모든 과거 캐시 데이터가 삭제되었습니다.");
    }


}
