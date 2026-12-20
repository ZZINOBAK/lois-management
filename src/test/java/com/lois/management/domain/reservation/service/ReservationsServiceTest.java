package com.lois.management.domain.reservation.service;

import com.lois.management.domain.reservation.Reservation;
import com.lois.management.domain.cake.CakeMovement;
import com.lois.management.domain.reservation.service.ReservationService;
import com.lois.management.domain.reservation.dto.ReservationCreateReq;
import com.lois.management.domain.reservation.mapper.ReservationMapper;
import com.lois.management.domain.cake.mapper.CakeStockMapper;
import com.lois.management.domain.cake.mapper.CakeMovementMapper;
import org.apache.ibatis.builder.xml.XMLMapperBuilder;
import org.apache.ibatis.session.Configuration;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.http.HttpStatus;
import java.io.InputStream;
import java.util.Map;
import java.util.UUID;
import com.lois.management.domain.reservation.mapper.ReservationPolicyMapper;
import com.lois.management.domain.reservation.service.limiter.ReservationLimiter;
import com.lois.management.domain.reservation.dto.ReservationCountDto;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.aop.framework.ProxyFactory;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.annotation.AnnotationTransactionAttributeSource;
import org.springframework.transaction.interceptor.TransactionInterceptor;
import org.springframework.transaction.support.AbstractPlatformTransactionManager;
import org.springframework.transaction.support.DefaultTransactionStatus;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.time.LocalDate;
import java.time.LocalTime;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.*;
import static org.mockito.Mockito.verify;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)   // Mockito랑 JUnit5 연결
class ReservationsServiceTest {

    @Mock
    ReservationMapper reservationMapper;   // 가짜 Mapper
    @Mock
    ReservationPolicyMapper reservationPolicyMapper;
    @Mock
    ReservationLimiter reservationConcurrencyGuard;

    @Mock
    CakeStockMapper cakeStockMapper;
    @Mock
    CakeMovementMapper cakeMovementMapper;

    @InjectMocks
    ReservationService reservationService; // 위 가짜 mapper를 주입받은 진짜 서비스

    @Test
    void create_요청_DTO를_엔티티로_변환해서_insert까지_호출한다() {
        // given
        ReservationCreateReq req = new ReservationCreateReq(
                1L,                  // cakeId
                "2026-11-20",        // resDate
                "15:30",             // resTime
                "010-1234-5678",     // contact
                true                 // paid
        );

        when(reservationConcurrencyGuard.tryAcquireSlot(any(), any()))
                .thenReturn(true);
        when(reservationMapper.insert(any())).thenReturn(1);

        ArgumentCaptor<Reservation> captor = ArgumentCaptor.forClass(Reservation.class);

        reservationService.create(req);

        verify(reservationMapper, times(1)).insert(captor.capture());

        Reservation saved = captor.getValue();
        assertThat(saved.getCakeId()).isEqualTo(1L);
        assertThat(saved.getResDate()).isEqualTo(LocalDate.parse("2026-11-20"));
        assertThat(saved.getResTime()).isEqualTo(LocalTime.parse("15:30"));
        assertThat(saved.getContact()).isEqualTo("010-1234-5678");
        assertThat(saved.getPaid()).isTrue();

        // 폰 뒷자리 컬럼 로직 체크
        assertThat(saved.getContactSuffix()).isEqualTo("5678");
    }
    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void create_웹과_API는_단일_트랜잭션으로_커밋한다(boolean api) {
        CountingTransactionManager manager = new CountingTransactionManager();
        ReservationService proxy = transactionalService(manager);
        when(reservationConcurrencyGuard.tryAcquireSlot(any(), any())).thenAnswer(invocation -> {
            assertThat(TransactionSynchronizationManager.isActualTransactionActive()).isTrue();
            return true;
        });
        when(reservationMapper.insert(any())).thenAnswer(invocation -> {
            assertThat(TransactionSynchronizationManager.isActualTransactionActive()).isTrue();
            assertThat(manager.begins).isEqualTo(1);
            Reservation saved = invocation.getArgument(0);
            saved.setId(72L);
            return 1;
        });

        invokeCreate(proxy, api);

        verify(reservationMapper).insert(any());
        verify(reservationConcurrencyGuard).tryAcquireSlot(LocalDate.of(2026, 11, 20), LocalTime.of(15, 30));
        assertThat(manager.begins).isEqualTo(1);
        assertThat(manager.commits).isEqualTo(1);
        assertThat(manager.rollbacks).isZero();
        assertThat(TransactionSynchronizationManager.isActualTransactionActive()).isFalse();
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void create_웹과_API는_INSERT_예외를_전달하고_롤백한다(boolean api) {
        CountingTransactionManager manager = new CountingTransactionManager();
        ReservationService proxy = transactionalService(manager);
        RuntimeException failure = new IllegalStateException("simulated INSERT failure");
        when(reservationConcurrencyGuard.tryAcquireSlot(any(), any())).thenReturn(true);
        when(reservationMapper.insert(any())).thenAnswer(invocation -> {
            assertThat(TransactionSynchronizationManager.isActualTransactionActive()).isTrue();
            throw failure;
        });

        assertThatThrownBy(() -> invokeCreate(proxy, api)).isSameAs(failure);

        verify(reservationMapper).insert(any());
        assertThat(manager.begins).isEqualTo(1);
        assertThat(manager.commits).isZero();
        assertThat(manager.rollbacks).isEqualTo(1);
        assertThat(TransactionSynchronizationManager.isActualTransactionActive()).isFalse();
    }

    @Test
    void pickupWithStockCommitsWritesInOrder() {
        CountingTransactionManager manager = new CountingTransactionManager();
        ReservationService proxy = transactionalService(manager);
        when(reservationMapper.findByIdForUpdate(7L)).thenAnswer(invocation -> {
            assertThat(TransactionSynchronizationManager.isActualTransactionActive()).isTrue();
            return pickupReservation("RESERVED");
        });
        when(cakeStockMapper.findQuantityForUpdate(3L, 2)).thenReturn(1);
        when(cakeStockMapper.decreaseStock(3L, 2)).thenReturn(1);
        when(reservationMapper.changeStatus(7L, "RESERVED", "PICKED_UP")).thenReturn(1);
        when(cakeMovementMapper.insertPickupMovement(eq(3L), eq(2), eq("PICKED_UP"), eq(true), eq(7L), anyString(), nullable(String.class)))
                .thenAnswer(invocation -> {
                    assertThat(TransactionSynchronizationManager.isActualTransactionActive()).isTrue();
                    assertThat(UUID.fromString(invocation.getArgument(5, String.class)).toString())
                            .isEqualTo(invocation.getArgument(5, String.class));
                    return 1;
                });

        assertThat(proxy.pickup(7L)).isTrue();

        var order = inOrder(reservationMapper, cakeStockMapper, cakeMovementMapper);
        order.verify(reservationMapper).findByIdForUpdate(7L);
        order.verify(cakeStockMapper).findQuantityForUpdate(3L, 2);
        order.verify(cakeStockMapper).decreaseStock(3L, 2);
        order.verify(reservationMapper).changeStatus(7L, "RESERVED", "PICKED_UP");
        order.verify(cakeMovementMapper).insertPickupMovement(eq(3L), eq(2), eq("PICKED_UP"), eq(true), eq(7L), anyString(), nullable(String.class));
        assertThat(manager.begins).isEqualTo(1);
        assertThat(manager.commits).isEqualTo(1);
        assertThat(manager.rollbacks).isZero();
    }

    @ParameterizedTest
    @org.junit.jupiter.params.provider.NullSource
    @ValueSource(ints = {0})
    void pickupWithoutStockCommitsWithoutDecrement(Integer quantity) {
        CountingTransactionManager manager = new CountingTransactionManager();
        when(reservationMapper.findByIdForUpdate(7L)).thenReturn(pickupReservation("RESERVED"));
        when(cakeStockMapper.findQuantityForUpdate(3L, 2)).thenReturn(quantity);
        when(reservationMapper.changeStatus(7L, "RESERVED", "PICKED_UP")).thenReturn(1);
        when(cakeMovementMapper.insertPickupMovement(eq(3L), eq(2), eq("PICKED_UP"), eq(false), eq(7L), anyString(), nullable(String.class))).thenReturn(1);

        assertThat(transactionalService(manager).pickup(7L)).isTrue();

        verify(cakeStockMapper, never()).decreaseStock(anyLong(), anyInt());
        var order = inOrder(reservationMapper, cakeMovementMapper);
        order.verify(reservationMapper).changeStatus(7L, "RESERVED", "PICKED_UP");
        order.verify(cakeMovementMapper).insertPickupMovement(eq(3L), eq(2), eq("PICKED_UP"), eq(false), eq(7L), anyString(), nullable(String.class));
        assertThat(manager.commits).isEqualTo(1);
    }

    @Test
    void alreadyPickedUpDoesNotChangeAnything() {
        when(reservationMapper.findByIdForUpdate(7L)).thenReturn(pickupReservation("PICKED_UP"));
        assertThat(transactionalService(new CountingTransactionManager()).pickup(7L)).isFalse();
        verify(reservationMapper, never()).changeStatus(anyLong(), anyString(), anyString());
        verifyNoInteractions(cakeStockMapper, cakeMovementMapper);
    }

    @Test
    void repeatedPickupWritesOnlyOnce() {
        var manager = new CountingTransactionManager();
        var proxy = transactionalService(manager);
        when(reservationMapper.findByIdForUpdate(7L))
                .thenReturn(pickupReservation("RESERVED"), pickupReservation("PICKED_UP"));
        when(cakeStockMapper.findQuantityForUpdate(3L, 2)).thenReturn(1);
        when(cakeStockMapper.decreaseStock(3L, 2)).thenReturn(1);
        when(reservationMapper.changeStatus(7L, "RESERVED", "PICKED_UP")).thenReturn(1);
        when(cakeMovementMapper.insertPickupMovement(eq(3L), eq(2), eq("PICKED_UP"), eq(true), eq(7L), anyString(), nullable(String.class))).thenReturn(1);
        assertThat(proxy.pickup(7L)).isTrue();
        assertThat(proxy.pickup(7L)).isFalse();
        verify(cakeStockMapper, times(1)).decreaseStock(3L, 2);
        verify(cakeMovementMapper, times(1)).insertPickupMovement(eq(3L), eq(2), eq("PICKED_UP"), eq(true), eq(7L), anyString(), nullable(String.class));
    }

    @Test
    void missingPickupReservationIsNotFound() {
        var manager = new CountingTransactionManager();
        assertThatThrownBy(() -> transactionalService(manager).pickup(7L))
                .isInstanceOfSatisfying(ResponseStatusException.class,
                        ex -> assertThat(ex.getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND));
        verifyNoInteractions(cakeStockMapper, cakeMovementMapper);
        assertPickupRolledBack(manager);
    }

    @ParameterizedTest
    @ValueSource(strings = {"WAITING", "CANCELLED"})
    void nonReservedPickupIsRejected(String status) {
        var manager = new CountingTransactionManager();
        when(reservationMapper.findByIdForUpdate(7L)).thenReturn(pickupReservation(status));
        assertThatThrownBy(() -> transactionalService(manager).pickup(7L))
                .isInstanceOfSatisfying(ResponseStatusException.class,
                        ex -> assertThat(ex.getStatusCode()).isEqualTo(HttpStatus.CONFLICT));
        verify(reservationMapper, never()).changeStatus(anyLong(), anyString(), anyString());
        verifyNoInteractions(cakeStockMapper, cakeMovementMapper);
        assertPickupRolledBack(manager);
    }

    @Test
    void duplicatePickupStockAbortsBeforeWrites() {
        var manager = new CountingTransactionManager();
        when(reservationMapper.findByIdForUpdate(7L)).thenReturn(pickupReservation("RESERVED"));
        var failure = new org.apache.ibatis.exceptions.TooManyResultsException("duplicate");
        when(cakeStockMapper.findQuantityForUpdate(3L, 2)).thenThrow(failure);
        assertThatThrownBy(() -> transactionalService(manager).pickup(7L)).isSameAs(failure);
        verify(reservationMapper, never()).changeStatus(anyLong(), anyString(), anyString());
        verify(cakeStockMapper, never()).decreaseStock(anyLong(), anyInt());
        verifyNoInteractions(cakeMovementMapper);
        assertPickupRolledBack(manager);
    }

    @ParameterizedTest
    @ValueSource(ints = {0, 2})
    void pickupDecreaseCountFailureRollsBack(int count) {
        var manager = new CountingTransactionManager();
        when(reservationMapper.findByIdForUpdate(7L)).thenReturn(pickupReservation("RESERVED"));
        when(cakeStockMapper.findQuantityForUpdate(3L, 2)).thenReturn(1);
        when(cakeStockMapper.decreaseStock(3L, 2)).thenReturn(count);
        assertThatThrownBy(() -> transactionalService(manager).pickup(7L)).isInstanceOf(IllegalStateException.class);
        verify(reservationMapper, never()).changeStatus(anyLong(), anyString(), anyString());
        verifyNoInteractions(cakeMovementMapper);
        assertPickupRolledBack(manager);
    }

    @ParameterizedTest
    @ValueSource(ints = {0, 2})
    void pickupStatusCountFailureRollsBack(int count) {
        var manager = new CountingTransactionManager();
        when(reservationMapper.findByIdForUpdate(7L)).thenReturn(pickupReservation("RESERVED"));
        when(cakeStockMapper.findQuantityForUpdate(3L, 2)).thenReturn(1);
        when(cakeStockMapper.decreaseStock(3L, 2)).thenReturn(1);
        when(reservationMapper.changeStatus(7L, "RESERVED", "PICKED_UP")).thenReturn(count);
        assertThatThrownBy(() -> transactionalService(manager).pickup(7L)).isInstanceOf(IllegalStateException.class);
        verifyNoInteractions(cakeMovementMapper);
        assertPickupRolledBack(manager);
    }

    @ParameterizedTest
    @ValueSource(ints = {0, 2})
    void pickupMovementCountFailureRollsBack(int count) {
        var manager = new CountingTransactionManager();
        when(reservationMapper.findByIdForUpdate(7L)).thenReturn(pickupReservation("RESERVED"));
        when(reservationMapper.changeStatus(7L, "RESERVED", "PICKED_UP")).thenReturn(1);
        when(cakeMovementMapper.insertPickupMovement(eq(3L), eq(2), eq("PICKED_UP"), eq(false), eq(7L), anyString(), nullable(String.class))).thenReturn(count);
        assertThatThrownBy(() -> transactionalService(manager).pickup(7L)).isInstanceOf(IllegalStateException.class);
        assertPickupRolledBack(manager);
    }

    @ParameterizedTest
    @ValueSource(strings = {"decrease", "status", "movement"})
    void pickupSqlFailuresRollBack(String stage) {
        var manager = new CountingTransactionManager();
        when(reservationMapper.findByIdForUpdate(7L)).thenReturn(pickupReservation("RESERVED"));
        when(cakeStockMapper.findQuantityForUpdate(3L, 2)).thenReturn(1);
        var failure = new IllegalStateException("simulated " + stage);
        if (stage.equals("decrease")) {
            when(cakeStockMapper.decreaseStock(3L, 2)).thenThrow(failure);
        } else {
            when(cakeStockMapper.decreaseStock(3L, 2)).thenReturn(1);
            if (stage.equals("status")) {
                when(reservationMapper.changeStatus(7L, "RESERVED", "PICKED_UP")).thenThrow(failure);
            } else {
                when(reservationMapper.changeStatus(7L, "RESERVED", "PICKED_UP")).thenReturn(1);
                when(cakeMovementMapper.insertPickupMovement(eq(3L), eq(2), eq("PICKED_UP"), eq(true), eq(7L), anyString(), nullable(String.class)))
                        .thenThrow(failure);
            }
        }
        assertThatThrownBy(() -> transactionalService(manager).pickup(7L)).isSameAs(failure);
        assertPickupRolledBack(manager);
    }

    @Test
    void pickupReadSqlLocksReservation() throws Exception {
        var sql = pickupSql("ReservationMapper", "findByIdForUpdate", Map.of("reservationId", 7L));
        assertThat(sql.getSql()).contains("SELECT id, cake_id, cake_size, status", "WHERE id = ?", "FOR UPDATE");
        assertThat(sql.getParameterMappings()).extracting("property").containsExactly("reservationId");
    }

    @ParameterizedTest
    @ValueSource(strings = {"PICKED_UP", "CANCELLED"})
    void changeStatusSqlOnlySetsPickupTimeForPickedUp(String newStatus) throws Exception {
        var sql = pickupSql("ReservationMapper", "changeStatus",
                Map.of("reservationId", 7L, "expectedStatus", "RESERVED", "newStatus", newStatus));
        assertThat(sql.getSql()).contains("status = ?", "updated_at = NOW()", "WHERE id = ?", "AND status = ?");
        if ("PICKED_UP".equals(newStatus)) {
            assertThat(sql.getSql()).contains("picked_up_at = NOW()");
        } else {
            assertThat(sql.getSql()).doesNotContain("picked_up_at");
        }
        assertThat(sql.getParameterMappings()).extracting("property")
                .containsExactly("newStatus", "reservationId", "expectedStatus");
    }

    @Test
    void pickupMovementSqlBindsReservationAndStockFlag() throws Exception {
        var sql = pickupSql("CakeMovementMapper", "insertPickupMovement",
                Map.of("cakeId", 3L, "cakeSize", 2, "moveType", "PICKED_UP",
                        "stockChanged", false, "reservationId", 7L, "requestId", "test"));
        assertThat(sql.getSql()).contains("(cake_id, cake_size, move_type, stock_changed, reservation_id, request_id, memo)")
                .doesNotContain("delta", "biz_date");
        assertThat(sql.getParameterMappings()).extracting("property")
                .containsExactly("cakeId", "cakeSize", "moveType", "stockChanged", "reservationId", "requestId", "memo");
    }

    @ParameterizedTest
    @org.junit.jupiter.params.provider.CsvSource({"MISTAKE,true,true", "MISTAKE,false,false", "RETURNED,true,true", "RETURNED,false,true"})
    void cancelPickupRestoresStockAccordingToReason(String reason, boolean originalChanged, boolean stockChanged) {
        var manager = new CountingTransactionManager();
        Reservation reservation = pickupReservation("PICKED_UP");
        reservation.setCakeId(99L);
        reservation.setCakeSize(1);
        when(reservationMapper.findByIdForUpdate(7L)).thenAnswer(invocation -> {
            assertThat(TransactionSynchronizationManager.isActualTransactionActive()).isTrue();
            return reservation;
        });
        when(cakeMovementMapper.findLatestPickupMovementForUpdate(7L)).thenReturn(pickupMovement("PICKED_UP", originalChanged));
        if (stockChanged) {
            when(cakeStockMapper.increaseStock(3L, 2)).thenReturn(1);
        }
        when(reservationMapper.changeStatus(7L, "PICKED_UP", "RESERVED")).thenReturn(1);
        when(cakeMovementMapper.insertPickupMovement(eq(3L), eq(2), eq("UNDO_PICKED_UP"),
                eq(stockChanged), eq(7L), anyString(), eq("RETURNED".equals(reason) ? "케이크를 돌려받았어요" : "아직 픽업 전이에요"))).thenAnswer(invocation -> {
            assertThat(TransactionSynchronizationManager.isActualTransactionActive()).isTrue();
            assertThat(UUID.fromString(invocation.getArgument(5, String.class)).toString())
                    .isEqualTo(invocation.getArgument(5, String.class));
            return 1;
        });

        assertThat(transactionalService(manager).cancelPickup(7L, reason)).isTrue();

        var order = inOrder(reservationMapper, cakeStockMapper, cakeMovementMapper);
        order.verify(reservationMapper).findByIdForUpdate(7L);
        order.verify(cakeMovementMapper).findLatestPickupMovementForUpdate(7L);
        if (stockChanged) {
            order.verify(cakeStockMapper).increaseStock(3L, 2);
        } else {
            verifyNoInteractions(cakeStockMapper);
        }
        order.verify(reservationMapper).changeStatus(7L, "PICKED_UP", "RESERVED");
        order.verify(cakeMovementMapper).insertPickupMovement(eq(3L), eq(2), eq("UNDO_PICKED_UP"),
                eq(stockChanged), eq(7L), anyString(), eq("RETURNED".equals(reason) ? "케이크를 돌려받았어요" : "아직 픽업 전이에요"));
        assertThat(manager.begins).isEqualTo(1);
        assertThat(manager.commits).isEqualTo(1);
        assertThat(manager.rollbacks).isZero();
    }

    @ParameterizedTest
    @ValueSource(strings = {"MISTAKE", "RETURNED"})
    void cancelPickupRepeatedRequestDoesNotRestoreTwice(String reason) {
        var manager = new CountingTransactionManager();
        var proxy = transactionalService(manager);
        when(reservationMapper.findByIdForUpdate(7L))
                .thenReturn(pickupReservation("PICKED_UP"), pickupReservation("RESERVED"));
        when(cakeMovementMapper.findLatestPickupMovementForUpdate(7L))
                .thenReturn(pickupMovement("PICKED_UP", true), pickupMovement("UNDO_PICKED_UP", true));
        when(cakeStockMapper.increaseStock(3L, 2)).thenReturn(1);
        when(reservationMapper.changeStatus(7L, "PICKED_UP", "RESERVED")).thenReturn(1);
        when(cakeMovementMapper.insertPickupMovement(eq(3L), eq(2), eq("UNDO_PICKED_UP"), eq(true), eq(7L), anyString(), nullable(String.class))).thenReturn(1);

        assertThat(proxy.cancelPickup(7L, reason)).isTrue();
        assertThat(proxy.cancelPickup(7L, reason)).isFalse();

        verify(cakeStockMapper, times(1)).increaseStock(3L, 2);
        verify(reservationMapper, times(1)).changeStatus(7L, "PICKED_UP", "RESERVED");
        verify(cakeMovementMapper, times(1)).insertPickupMovement(eq(3L), eq(2), eq("UNDO_PICKED_UP"), eq(true), eq(7L), anyString(), nullable(String.class));
    }

    @Test
    void cancelPickupAfterRepickupUsesLatestStockFlag() {
        var manager = new CountingTransactionManager();
        var proxy = transactionalService(manager);
        when(reservationMapper.findByIdForUpdate(7L)).thenReturn(pickupReservation("PICKED_UP"));
        when(cakeMovementMapper.findLatestPickupMovementForUpdate(7L))
                .thenReturn(pickupMovement("PICKED_UP", false), pickupMovement("PICKED_UP", true));
        when(reservationMapper.changeStatus(7L, "PICKED_UP", "RESERVED")).thenReturn(1);
        when(cakeMovementMapper.insertPickupMovement(eq(3L), eq(2), eq("UNDO_PICKED_UP"), anyBoolean(), eq(7L), anyString(), nullable(String.class))).thenReturn(1);

        assertThat(proxy.cancelPickup(7L, "MISTAKE")).isTrue();
        verifyNoInteractions(cakeStockMapper);

        when(cakeStockMapper.increaseStock(3L, 2)).thenReturn(1);
        assertThat(proxy.cancelPickup(7L, "MISTAKE")).isTrue();
        verify(cakeStockMapper, times(1)).increaseStock(3L, 2);
        verify(cakeMovementMapper).insertPickupMovement(eq(3L), eq(2), eq("UNDO_PICKED_UP"), eq(false), eq(7L), anyString(), nullable(String.class));
        verify(cakeMovementMapper).insertPickupMovement(eq(3L), eq(2), eq("UNDO_PICKED_UP"), eq(true), eq(7L), anyString(), nullable(String.class));
    }

    @Test
    void cancelPickupMissingReservationDoesNotWrite() {
        var manager = new CountingTransactionManager();
        assertThatThrownBy(() -> transactionalService(manager).cancelPickup(7L, "MISTAKE"))
                .isInstanceOfSatisfying(ResponseStatusException.class,
                        ex -> assertThat(ex.getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND));
        verifyNoInteractions(cakeStockMapper, cakeMovementMapper);
        assertPickupRolledBack(manager);
    }

    @Test
    void cancelPickupMissingMovementIsRejected() {
        var manager = new CountingTransactionManager();
        when(reservationMapper.findByIdForUpdate(7L)).thenReturn(pickupReservation("PICKED_UP"));
        assertThatThrownBy(() -> transactionalService(manager).cancelPickup(7L, "MISTAKE"))
                .isInstanceOfSatisfying(ResponseStatusException.class,
                        ex -> assertThat(ex.getStatusCode()).isEqualTo(HttpStatus.CONFLICT));
        verifyNoInteractions(cakeStockMapper);
        verify(reservationMapper, never()).changeStatus(anyLong(), anyString(), anyString());
        verify(cakeMovementMapper, never()).insertPickupMovement(anyLong(), anyInt(), anyString(), anyBoolean(), anyLong(), anyString(), nullable(String.class));
        assertPickupRolledBack(manager);
    }

    @ParameterizedTest
    @org.junit.jupiter.params.provider.CsvSource({
            "RESERVED,PICKED_UP", "CANCELLED,PICKED_UP", "PICKED_UP,UNDO_PICKED_UP"
    })
    void cancelPickupInconsistentStatusOrHistoryIsRejected(String status, String moveType) {
        var manager = new CountingTransactionManager();
        when(reservationMapper.findByIdForUpdate(7L)).thenReturn(pickupReservation(status));
        when(cakeMovementMapper.findLatestPickupMovementForUpdate(7L)).thenReturn(pickupMovement(moveType, true));
        assertThatThrownBy(() -> transactionalService(manager).cancelPickup(7L, "MISTAKE"))
                .isInstanceOfSatisfying(ResponseStatusException.class,
                        ex -> assertThat(ex.getStatusCode()).isEqualTo(HttpStatus.CONFLICT));
        verifyNoInteractions(cakeStockMapper);
        verify(reservationMapper, never()).changeStatus(anyLong(), anyString(), anyString());
        verify(cakeMovementMapper, never()).insertPickupMovement(anyLong(), anyInt(), anyString(), anyBoolean(), anyLong(), anyString(), nullable(String.class));
        assertPickupRolledBack(manager);
    }

    @ParameterizedTest
    @ValueSource(ints = {0, 2})
    void cancelPickupInvalidStockCountRollsBack(int count) {
        var manager = new CountingTransactionManager();
        when(reservationMapper.findByIdForUpdate(7L)).thenReturn(pickupReservation("PICKED_UP"));
        when(cakeMovementMapper.findLatestPickupMovementForUpdate(7L)).thenReturn(pickupMovement("PICKED_UP", true));
        when(cakeStockMapper.increaseStock(3L, 2)).thenReturn(count);
        assertThatThrownBy(() -> transactionalService(manager).cancelPickup(7L, "MISTAKE")).isInstanceOf(IllegalStateException.class);
        verify(reservationMapper, never()).changeStatus(anyLong(), anyString(), anyString());
        verify(cakeMovementMapper, never()).insertPickupMovement(anyLong(), anyInt(), anyString(), anyBoolean(), anyLong(), anyString(), nullable(String.class));
        assertPickupRolledBack(manager);
    }

    @ParameterizedTest
    @ValueSource(ints = {0, 2})
    void cancelPickupInvalidStatusCountRollsBack(int count) {
        var manager = new CountingTransactionManager();
        when(reservationMapper.findByIdForUpdate(7L)).thenReturn(pickupReservation("PICKED_UP"));
        when(cakeMovementMapper.findLatestPickupMovementForUpdate(7L)).thenReturn(pickupMovement("PICKED_UP", true));
        when(cakeStockMapper.increaseStock(3L, 2)).thenReturn(1);
        when(reservationMapper.changeStatus(7L, "PICKED_UP", "RESERVED")).thenReturn(count);
        assertThatThrownBy(() -> transactionalService(manager).cancelPickup(7L, "MISTAKE")).isInstanceOf(IllegalStateException.class);
        verify(cakeMovementMapper, never()).insertPickupMovement(anyLong(), anyInt(), anyString(), anyBoolean(), anyLong(), anyString(), nullable(String.class));
        assertPickupRolledBack(manager);
    }

    @ParameterizedTest
    @ValueSource(ints = {0, 2})
    void cancelPickupInvalidMovementCountRollsBack(int count) {
        var manager = new CountingTransactionManager();
        when(reservationMapper.findByIdForUpdate(7L)).thenReturn(pickupReservation("PICKED_UP"));
        when(cakeMovementMapper.findLatestPickupMovementForUpdate(7L)).thenReturn(pickupMovement("PICKED_UP", true));
        when(cakeStockMapper.increaseStock(3L, 2)).thenReturn(1);
        when(reservationMapper.changeStatus(7L, "PICKED_UP", "RESERVED")).thenReturn(1);
        when(cakeMovementMapper.insertPickupMovement(eq(3L), eq(2), eq("UNDO_PICKED_UP"), eq(true), eq(7L), anyString(), nullable(String.class))).thenReturn(count);
        assertThatThrownBy(() -> transactionalService(manager).cancelPickup(7L, "MISTAKE")).isInstanceOf(IllegalStateException.class);
        assertPickupRolledBack(manager);
    }

    @ParameterizedTest
    @ValueSource(strings = {"stock", "status", "movement"})
    void cancelPickupSqlFailureRollsBack(String stage) {
        var manager = new CountingTransactionManager();
        var failure = new IllegalStateException("simulated " + stage);
        when(reservationMapper.findByIdForUpdate(7L)).thenReturn(pickupReservation("PICKED_UP"));
        when(cakeMovementMapper.findLatestPickupMovementForUpdate(7L)).thenReturn(pickupMovement("PICKED_UP", true));
        if ("stock".equals(stage)) {
            when(cakeStockMapper.increaseStock(3L, 2)).thenThrow(failure);
        } else {
            when(cakeStockMapper.increaseStock(3L, 2)).thenReturn(1);
            if ("status".equals(stage)) {
                when(reservationMapper.changeStatus(7L, "PICKED_UP", "RESERVED")).thenThrow(failure);
            } else {
                when(reservationMapper.changeStatus(7L, "PICKED_UP", "RESERVED")).thenReturn(1);
                when(cakeMovementMapper.insertPickupMovement(eq(3L), eq(2), eq("UNDO_PICKED_UP"), eq(true), eq(7L), anyString(), nullable(String.class))).thenThrow(failure);
            }
        }
        assertThatThrownBy(() -> transactionalService(manager).cancelPickup(7L, "MISTAKE")).isSameAs(failure);
        assertPickupRolledBack(manager);
    }

    @Test
    void latestPickupSqlLocksAndOrdersRelevantEvents() throws Exception {
        var sql = pickupSql("CakeMovementMapper", "findLatestPickupMovementForUpdate", Map.of("reservationId", 7L));
        assertThat(sql.getSql()).contains("stock_changed", "WHERE reservation_id = ?",
                "move_type IN ('PICKED_UP', 'UNDO_PICKED_UP')", "ORDER BY id DESC", "LIMIT 1", "FOR UPDATE");
        assertThat(sql.getParameterMappings()).extracting("property").containsExactly("reservationId");
    }

    @ParameterizedTest
    @org.junit.jupiter.params.provider.CsvSource({
            "PICKED_UP,RESERVED,true", "WAITING,RESERVED,false", "RESERVED,PICKED_UP,false"
    })
    void pickupTimeIsClearedOnlyWhenUndoingPickup(String expectedStatus, String newStatus, boolean clearTime) throws Exception {
        var sql = pickupSql("ReservationMapper", "changeStatus",
                Map.of("reservationId", 7L, "expectedStatus", expectedStatus, "newStatus", newStatus));
        if (clearTime) {
            assertThat(sql.getSql()).contains("picked_up_at = NULL");
        } else {
            assertThat(sql.getSql()).doesNotContain("picked_up_at = NULL");
        }
    }

    @Nested
    class 시간별로_집계할때 {

        int year;
        Map<LocalDate, Map<Integer, Integer>> counts;

        @BeforeEach
        void setUp() {
            // given
            year = LocalDate.now(java.time.ZoneId.of("Asia/Seoul")).getYear();
            when(reservationMapper.countChristmasByHour(LocalDate.of(year, 12, 23), LocalDate.of(year, 12, 25)))
                    .thenReturn(java.util.List.of(
                            new ReservationCountDto(LocalDate.of(year, 12, 24), LocalTime.of(11, 0), 3)));

            // when
            counts = reservationService.countChristmasByDateAndHour();
        }

        @Test
        void 날짜_3일_모두_11칸을_만든다() {
            // then
            assertThat(counts).containsOnlyKeys(
                    LocalDate.of(year, 12, 23), LocalDate.of(year, 12, 24), LocalDate.of(year, 12, 25));
            for (Map<Integer, Integer> hourlyCounts : counts.values()) {
                assertThat(hourlyCounts).containsOnlyKeys(9, 10, 11, 12, 13, 14, 15, 16, 17, 18, 19);
            }
        }

        @Test
        void 건수는_11시만_3이고_나머지는_0이다() {
            // then
            assertThat(counts.get(LocalDate.of(year, 12, 24)).get(11)).isEqualTo(3);
            int total = 0;
            for (Map<Integer, Integer> hourlyCounts : counts.values()) {
                for (int count : hourlyCounts.values()) {
                    total += count;
                }
            }
            assertThat(total).isEqualTo(3);
        }
    }

    @Test
    void 날짜선택시_크리스마스_날짜면_그_날짜를_고른다() {
        // given
        LocalDate christmasEve = LocalDate.of(LocalDate.now(java.time.ZoneId.of("Asia/Seoul")).getYear(), 12, 24);

        // when
        LocalDate selected = reservationService.selectChristmasDate(christmasEve);

        // then
        assertThat(selected).isEqualTo(christmasEve);
    }

    @Test
    void 날짜선택시_날짜가_없으면_기본_날짜를_고른다() {
        // given: 기본 날짜는 오늘이 12/23~25면 오늘, 아니면 23일
        LocalDate expected = expectedChristmasDefaultDate();

        // when
        LocalDate selected = reservationService.selectChristmasDate(null);

        // then
        assertThat(selected).isEqualTo(expected);
    }

    @Test
    void 날짜선택시_범위_밖_날짜면_기본_날짜를_고른다() {
        // given
        LocalDate expected = expectedChristmasDefaultDate();
        LocalDate outOfRange = LocalDate.of(expected.getYear(), 12, 26);

        // when
        LocalDate selected = reservationService.selectChristmasDate(outOfRange);

        // then
        assertThat(selected).isEqualTo(expected);
    }

    @Test
    void 크리스마스수정시_예약을_픽업으로_바꾸면_픽업처리한다() {
        // given
        when(reservationMapper.findById(7L)).thenReturn(pickupReservation("RESERVED"));
        when(reservationMapper.findByIdForUpdate(7L)).thenReturn(pickupReservation("RESERVED"));
        when(cakeStockMapper.findQuantityForUpdate(3L, 2)).thenReturn(0);
        when(reservationMapper.changeStatus(7L, "RESERVED", "PICKED_UP")).thenReturn(1);
        when(cakeMovementMapper.insertPickupMovement(eq(3L), eq(2), eq("PICKED_UP"),
                eq(false), eq(7L), anyString(), isNull())).thenReturn(1);

        // when
        reservationService.updateChristmas(7L, new Reservation(), "PICKED_UP");

        // then
        verify(reservationMapper).changeStatus(7L, "RESERVED", "PICKED_UP");
    }

    @Test
    void 크리스마스수정시_픽업을_예약으로_바꾸면_실수로_픽업취소한다() {
        // given
        when(reservationMapper.findById(7L)).thenReturn(pickupReservation("PICKED_UP"));
        when(reservationMapper.findByIdForUpdate(7L)).thenReturn(pickupReservation("PICKED_UP"));
        when(cakeMovementMapper.findLatestPickupMovementForUpdate(7L)).thenReturn(pickupMovement("PICKED_UP", false));
        when(reservationMapper.changeStatus(7L, "PICKED_UP", "RESERVED")).thenReturn(1);
        when(cakeMovementMapper.insertPickupMovement(eq(3L), eq(2), eq("UNDO_PICKED_UP"),
                eq(false), eq(7L), anyString(), eq("아직 픽업 전이에요"))).thenReturn(1);

        // when
        reservationService.updateChristmas(7L, new Reservation(), "RESERVED");

        // then: 실수 정정(MISTAKE) 이력 메모로 저장된다
        verify(cakeMovementMapper).insertPickupMovement(eq(3L), eq(2), eq("UNDO_PICKED_UP"),
                eq(false), eq(7L), anyString(), eq("아직 픽업 전이에요"));
    }

    @Test
    void 크리스마스수정시_상태가_같으면_상태처리를_하지_않는다() {
        // given
        Reservation reservation = new Reservation();
        when(reservationMapper.findById(7L)).thenReturn(pickupReservation("RESERVED"));

        // when
        reservationService.updateChristmas(7L, reservation, "RESERVED");

        // then
        verify(reservationMapper).update(7L, reservation);
        verify(reservationMapper, never()).findByIdForUpdate(anyLong());
    }

    @Nested
    class 크리스마스수정시_대기를_예약으로_바꾸면 {

        @Test
        void 정보를_저장한_뒤_상태를_바꾸고_한도자리를_잡는다() {
            // given
            Reservation reservation = new Reservation();
            when(reservationMapper.findById(7L)).thenReturn(pickupReservation("WAITING"), savedWaiting());
            when(reservationMapper.changeStatus(7L, "WAITING", "RESERVED")).thenReturn(1);
            when(reservationConcurrencyGuard.tryAcquireSlot(LocalDate.of(2026, 12, 24), LocalTime.of(14, 0))).thenReturn(true);

            // when
            reservationService.updateChristmas(7L, reservation, "RESERVED");

            // then
            verify(reservationMapper).update(7L, reservation);
            verify(reservationMapper).changeStatus(7L, "WAITING", "RESERVED");
            verify(reservationConcurrencyGuard).tryAcquireSlot(LocalDate.of(2026, 12, 24), LocalTime.of(14, 0));
            verify(reservationMapper, never()).findByIdForUpdate(anyLong());
        }

        @Test
        void 예약한도를_넘으면_예외가_발생한다() {
            // given
            when(reservationMapper.findById(7L)).thenReturn(pickupReservation("WAITING"), savedWaiting());
            when(reservationMapper.changeStatus(7L, "WAITING", "RESERVED")).thenReturn(1);
            when(reservationConcurrencyGuard.tryAcquireSlot(LocalDate.of(2026, 12, 24), LocalTime.of(14, 0))).thenReturn(false);

            // when & then
            assertThatThrownBy(() -> reservationService.updateChristmas(7L, new Reservation(), "RESERVED"))
                    .isInstanceOfSatisfying(ResponseStatusException.class,
                            e -> assertThat(e.getReason()).isEqualTo("FULL"));
        }

        @Test
        void 이미_처리됐으면_예외가_발생한다() {
            // given
            when(reservationMapper.findById(7L)).thenReturn(pickupReservation("WAITING"));
            when(reservationMapper.changeStatus(7L, "WAITING", "RESERVED")).thenReturn(0);

            // when & then
            assertThatThrownBy(() -> reservationService.updateChristmas(7L, new Reservation(), "RESERVED"))
                    .isInstanceOfSatisfying(ResponseStatusException.class,
                            e -> assertThat(e.getStatusCode()).isEqualTo(HttpStatus.CONFLICT));
            verify(reservationConcurrencyGuard, never()).tryAcquireSlot(any(), any());
        }
    }

    @Test
    void 크리스마스수정시_대기를_바로_픽업으로_바꾸면_예외가_발생한다() {
        // given
        when(reservationMapper.findById(7L)).thenReturn(pickupReservation("WAITING"));

        // when & then
        assertThatThrownBy(() -> reservationService.updateChristmas(7L, new Reservation(), "PICKED_UP"))
                .isInstanceOfSatisfying(ResponseStatusException.class,
                        e -> assertThat(e.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST));
        verify(reservationMapper, never()).update(anyLong(), any(Reservation.class));
    }

    @Test
    void 크리스마스수정시_알수없는_상태면_예외가_발생한다() {
        // when & then
        assertThatThrownBy(() -> reservationService.updateChristmas(7L, new Reservation(), "WAITING"))
                .isInstanceOf(ResponseStatusException.class);
    }

    @Test
    void 크리스마스추가시_연락처를_010형식으로_저장한다() {
        // given
        Reservation reservation = christmasNewReservation();
        when(reservationConcurrencyGuard.tryAcquireSlot(reservation.getResDate(), reservation.getResTime())).thenReturn(true);
        when(reservationMapper.insert(reservation)).thenReturn(1);

        // when
        reservationService.createChristmas(reservation, false);

        // then
        verify(reservationMapper).insert(argThat(r -> "010-1234-5678".equals(r.getContact())));
    }

    @Test
    void 크리스마스추가시_연락처가_010형식이_아니면_예외가_발생한다() {
        // given
        Reservation reservation = christmasNewReservation();
        reservation.setContact("010-12a4-5678");

        // when & then
        assertThatThrownBy(() -> reservationService.createChristmas(reservation, false))
                .isInstanceOfSatisfying(ResponseStatusException.class,
                        e -> assertThat(e.getReason()).isEqualTo("INVALID_PHONE"));
    }

    @Test
    void 크리스마스추가시_완전히_같은_예약이_있으면_저장하지_않는다() {
        // given
        Reservation reservation = christmasNewReservation();
        when(reservationMapper.existsExactSameReservation(reservation)).thenReturn(true);

        // when & then
        assertThatThrownBy(() -> reservationService.createChristmas(reservation, false))
                .isInstanceOfSatisfying(ResponseStatusException.class,
                        e -> assertThat(e.getReason()).isEqualTo("DUPLICATE"));
        verify(reservationMapper, never()).insert(any(Reservation.class));
    }

    @Test
    void 크리스마스추가시_예약한도를_넘으면_예외가_발생한다() {
        // given
        Reservation reservation = christmasNewReservation();
        when(reservationConcurrencyGuard.tryAcquireSlot(reservation.getResDate(), reservation.getResTime())).thenReturn(false);

        // when & then
        assertThatThrownBy(() -> reservationService.createChristmas(reservation, false))
                .isInstanceOfSatisfying(ResponseStatusException.class,
                        e -> assertThat(e.getReason()).isEqualTo("FULL"));
    }

    @Test
    void 크리스마스대기추가시_예약한도와_상관없이_대기상태로_저장한다() {
        // given
        Reservation reservation = christmasNewReservation();
        when(reservationMapper.insert(reservation)).thenReturn(1);

        // when
        reservationService.createChristmas(reservation, true);

        // then
        verify(reservationMapper).insert(argThat(r -> "WAITING".equals(r.getStatus())));
        verify(reservationConcurrencyGuard, never()).tryAcquireSlot(any(), any());
    }

    @Test
    void 크리스마스추가시_요청의_상태와_상관없이_예약상태로_저장한다() {
        // given
        Reservation reservation = christmasNewReservation();
        reservation.setStatus("PICKED_UP");
        when(reservationConcurrencyGuard.tryAcquireSlot(reservation.getResDate(), reservation.getResTime())).thenReturn(true);
        when(reservationMapper.insert(reservation)).thenReturn(1);

        // when
        reservationService.createChristmas(reservation, false);

        // then
        verify(reservationMapper).insert(argThat(r -> "RESERVED".equals(r.getStatus())));
    }

    @Test
    void 크리스마스삭제시_픽업완료면_예외가_발생한다() {
        // given
        when(reservationMapper.findById(7L)).thenReturn(pickupReservation("PICKED_UP"));

        // when & then
        assertThatThrownBy(() -> reservationService.deleteChristmas(7L))
                .isInstanceOfSatisfying(ResponseStatusException.class,
                        e -> assertThat(e.getStatusCode()).isEqualTo(HttpStatus.CONFLICT));
    }

    @Test
    void 크리스마스삭제시_예약완료면_삭제한다() {
        // given
        when(reservationMapper.findById(7L)).thenReturn(pickupReservation("RESERVED"));

        // when
        reservationService.deleteChristmas(7L);

        // then
        verify(reservationMapper).delete(7L);
    }

    @Test
    void 예약이면_RESERVED와_PICKED_UP만_조회한다() throws Exception {
        // when
        String sql = mapperSql("findChristmasList", Map.of("date", LocalDate.of(2026, 12, 24), "waiting", false));

        // then
        assertThat(sql).contains("r.status IN ('RESERVED', 'PICKED_UP')").doesNotContain("WAITING");
    }

    @Test
    void 대기면_WAITING만_조회한다() throws Exception {
        // when
        String sql = mapperSql("findChristmasList", Map.of("date", LocalDate.of(2026, 12, 24), "waiting", true));

        // then
        assertThat(sql).contains("r.status = 'WAITING'").doesNotContain("RESERVED", "PICKED_UP");
    }

    @Test
    void 크리스마스_목록은_등록순으로_정렬한다() throws Exception {
        // when
        String sql = mapperSql("findChristmasList",
                Map.of("date", LocalDate.of(2026, 12, 24), "waiting", false, "pickupOrder", false));

        // then
        assertThat(sql).endsWith("ORDER BY r.created_at ASC, r.id ASC");
    }

    @Test
    void 크리스마스_목록은_픽업순이면_시간순으로_정렬한다() throws Exception {
        // when
        String sql = mapperSql("findChristmasList",
                Map.of("date", LocalDate.of(2026, 12, 24), "waiting", false, "pickupOrder", true));

        // then
        assertThat(sql).endsWith("ORDER BY r.res_time ASC, r.created_at ASC, r.id ASC");
    }

    @Test
    void 크리스마스_목록은_현장판매를_제외한다() throws Exception {
        // when
        String sql = mapperSql("findChristmasList", Map.of("date", LocalDate.of(2026, 12, 24), "waiting", false));

        // then
        assertThat(sql).contains("(r.contact IS NULL OR r.contact != 'ON_SITE')");
    }

    @Test
    void 집계는_예약완료와_픽업완료만_센다() throws Exception {
        // when
        String sql = mapperSql("countChristmasByHour",
                Map.of("startDate", LocalDate.of(2026, 12, 23), "endDate", LocalDate.of(2026, 12, 25)));

        // then
        assertThat(sql).contains("status IN ('RESERVED', 'PICKED_UP')").doesNotContain("WAITING");
    }

    @Test
    void 집계는_현장판매를_제외한다() throws Exception {
        // when
        String sql = mapperSql("countChristmasByHour",
                Map.of("startDate", LocalDate.of(2026, 12, 23), "endDate", LocalDate.of(2026, 12, 25)));

        // then
        assertThat(sql).contains("(contact IS NULL OR contact != 'ON_SITE')");
    }

    // 현재 Mapper XML 경로·namespace로 SQL을 만들어 공백을 한 칸으로 정리한다. (DB 연결 없음)
    private LocalDate expectedChristmasDefaultDate() {
        LocalDate today = LocalDate.now(java.time.ZoneId.of("Asia/Seoul"));
        boolean christmasPeriod = today.getMonth() == java.time.Month.DECEMBER
                && today.getDayOfMonth() >= 23 && today.getDayOfMonth() <= 25;
        return christmasPeriod ? today : LocalDate.of(today.getYear(), 12, 23);
    }

    private String mapperSql(String statement, Object parameters) throws Exception {
        Configuration configuration = new Configuration();
        configuration.getTypeAliasRegistry().registerAlias("Reservation", Reservation.class);
        configuration.getTypeAliasRegistry().registerAlias("Cake", com.lois.management.domain.cake.Cake.class);
        String resource = "mapper/reservation/ReservationMapper.xml";
        try (InputStream input = getClass().getResourceAsStream("/" + resource)) {
            new XMLMapperBuilder(input, configuration, resource, configuration.getSqlFragments()).parse();
        }
        return configuration.getMappedStatement(ReservationMapper.class.getName() + "." + statement)
                .getBoundSql(parameters).getSql().replaceAll("\\s+", " ").trim();
    }

    private CakeMovement pickupMovement(String moveType, boolean stockChanged) {
        CakeMovement movement = new CakeMovement();
        movement.setId(10L);
        movement.setCakeId(3L);
        movement.setCakeSize(2);
        movement.setMoveType(moveType);
        movement.setStockChanged(stockChanged);
        return movement;
    }

    private Reservation christmasNewReservation() {
        Reservation reservation = new Reservation();
        reservation.setCakeId(3L);
        reservation.setCakeSize(1);
        reservation.setResDate(LocalDate.of(2026, 12, 24));
        reservation.setResTime(LocalTime.of(11, 0));
        reservation.setContact("010-1234-5678");
        reservation.setPaid(false);
        return reservation;
    }

    private Reservation savedWaiting() {
        Reservation reservation = pickupReservation("RESERVED");
        reservation.setResDate(LocalDate.of(2026, 12, 24));
        reservation.setResTime(LocalTime.of(14, 0));
        return reservation;
    }

    private Reservation pickupReservation(String status) {
        Reservation reservation = new Reservation();
        reservation.setId(7L);
        reservation.setCakeId(3L);
        reservation.setCakeSize(2);
        reservation.setStatus(status);
        return reservation;
    }

    private void assertPickupRolledBack(CountingTransactionManager manager) {
        assertThat(manager.commits).isZero();
        assertThat(manager.rollbacks).isEqualTo(1);
        assertThat(TransactionSynchronizationManager.isActualTransactionActive()).isFalse();
    }

    private org.apache.ibatis.mapping.BoundSql pickupSql(String mapper, String statement, Object parameters) throws Exception {
        Configuration configuration = new Configuration();
        configuration.getTypeAliasRegistry().registerAliases("com.lois.management.domain");
        try (InputStream input = getClass().getResourceAsStream("/mapper/" + mapper + ".xml")) {
            new XMLMapperBuilder(input, configuration, mapper + ".xml", configuration.getSqlFragments()).parse();
        }
        return configuration.getMappedStatement("com.lois.management.mapper." + mapper + "." + statement)
                .getBoundSql(parameters);
    }

    private ReservationService transactionalService(CountingTransactionManager manager) {
        ProxyFactory factory = new ProxyFactory(reservationService);
        factory.setProxyTargetClass(true);
        factory.addAdvice(new TransactionInterceptor(manager, new AnnotationTransactionAttributeSource()));
        return (ReservationService) factory.getProxy();
    }

    private void invokeCreate(ReservationService proxy, boolean api) {
        if (api) {
            assertThat(proxy.create(new ReservationCreateReq(
                    1L, "2026-11-20", "15:30", "010-1234-5678", true))).isEqualTo(72L);
        } else {
            Reservation reservation = new Reservation();
            reservation.setCakeId(1L);
            reservation.setResDate(LocalDate.of(2026, 11, 20));
            reservation.setResTime(LocalTime.of(15, 30));
            reservation.setContact("010-1234-5678");
            reservation.setPaid(true);
            proxy.create(reservation);
            assertThat(reservation.getId()).isEqualTo(72L);
        }
    }

    private static class CountingTransactionManager extends AbstractPlatformTransactionManager {
        int begins;
        int commits;
        int rollbacks;

        @Override
        protected Object doGetTransaction() { return new Object(); }

        @Override
        protected void doBegin(Object transaction, TransactionDefinition definition) { begins++; }

        @Override
        protected void doCommit(DefaultTransactionStatus status) { commits++; }

        @Override
        protected void doRollback(DefaultTransactionStatus status) { rollbacks++; }
    }
}
