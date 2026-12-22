package com.lois.management.domain.reservation.service.limiter;

import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.time.LocalDate;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.ReentrantReadWriteLock;

public abstract class AbstractInMemoryReservationLimiter extends AbstractReservationLimiter implements InMemoryReservationLimiter {

    // 예약 접수는 읽기 잠금(서로 막지 않음), 재동기화는 쓰기 잠금(진행 중인 접수가 모두 끝나야 잡힘)
    private final ReentrantReadWriteLock resyncLock = new ReentrantReadWriteLock();

    protected abstract Map<String, ?> getDailyReservationCounter();

    protected abstract Map<String, ?> getHourlyReservationCounter();

    public final void initCounters(String dailyKey, String hourlyKey, int count) {
        doInitCounters(dailyKey, hourlyKey, count);
    }
    protected abstract void doInitCounters(String dailyKey, String hourlyKey, int count);

    public final void deletePastCounters(LocalDate today) {
        getDailyReservationCounter().keySet().removeIf(key -> {
            try {
                return LocalDate.parse(key).isBefore(today);
            } catch (Exception e) {
                return false;
            }
        });

        getHourlyReservationCounter().keySet().removeIf(key -> {
            try {
                String datePart = key.split(":")[0];
                return LocalDate.parse(datePart).isBefore(today);
            } catch (Exception e) {
                return false;
            }
        });
    }

    @Override
    protected final void beforeAcceptReservation() {
        resyncLock.readLock().lock();
    }

    // 트랜잭션 안이면 커밋·롤백이 끝난 뒤 읽기 잠금을 푼다. 커밋 전 접수 건이 재동기화에 지워지지 않게 하기 위함이다.
    // 트랜잭션 밖이면 바로 푼다.
    @Override
    protected final void afterAcceptReservation() {
        if (!TransactionSynchronizationManager.isSynchronizationActive()) {
            resyncLock.readLock().unlock();
            return;
        }
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override
            public void afterCompletion(int status) {
                resyncLock.readLock().unlock();
            }
        });
    }

    @Override
    protected final void abortAcceptReservation() {
        resyncLock.readLock().unlock();
    }

    @Override
    public final boolean tryLockForResync(long waitMs) throws InterruptedException {
        return resyncLock.writeLock().tryLock(waitMs, TimeUnit.MILLISECONDS);
    }

    @Override
    public final void unlockForResync() {
        resyncLock.writeLock().unlock();
    }
}
