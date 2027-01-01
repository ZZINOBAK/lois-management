package com.lois.management.domain.reservation.config;

import com.lois.management.domain.reservation.mapper.ReservationMapper;
import com.lois.management.domain.reservation.mapper.ReservationPolicyMapper;
import com.lois.management.domain.reservation.service.limiter.*;
import com.lois.management.domain.reservation.service.limiter.impl.AtomicInMemoryReservationLimiter;
import com.lois.management.domain.reservation.service.limiter.impl.DbLockReservationLimiter;
import com.lois.management.domain.reservation.service.limiter.impl.LocalLockInMemoryReservationLimiter;
import com.lois.management.domain.reservation.service.limiter.impl.NoOpInMemoryReservationLimiter;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;

@Configuration
@EnableScheduling   // 예약 카운트 캐시 30분 재동기화(AbstractCacheManager.resyncCache)용
public class ReservationLimiterConfig {

    @Bean
    @ConditionalOnProperty(
            name = "reservation.limiter.type",
            havingValue = "db-lock"
    )
    public ReservationLimiter dbLockConcurrencyGuard(ReservationMapper reservationMapper, ReservationPolicyMapper reservationPolicyMapper) {
        return new DbLockReservationLimiter(reservationMapper, reservationPolicyMapper);
    }

    @Bean
    @ConditionalOnProperty(
            name = "reservation.limiter.type",
            havingValue = "local-lock",
            matchIfMissing = true
    )
    public ReservationLimiter localLockConcurrencyGuard() {
        return new LocalLockInMemoryReservationLimiter();
    }

    @Bean
    @ConditionalOnProperty(
            name = "reservation.limiter.type",
            havingValue = "atomic"
    )
    public ReservationLimiter atomicConcurrencyGuard() {
        return new AtomicInMemoryReservationLimiter();
    }


    @Bean
    @ConditionalOnProperty(
            name = "reservation.limiter.type",
            havingValue = "none"
    )
    public ReservationLimiter noOpConcurrencyGuard(ReservationMapper reservationMapper,  ReservationPolicyMapper reservationPolicyMapper) {
        return new NoOpInMemoryReservationLimiter(reservationPolicyMapper, reservationMapper);
    }


}
