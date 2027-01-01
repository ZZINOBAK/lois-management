package com.lois.management.domain.reservation.mapper;

import com.lois.management.domain.cake.Cake;
import com.lois.management.domain.reservation.Reservation;
import com.lois.management.domain.reservation.dto.ReservationCountDto;
import com.lois.management.domain.reservation.dto.ReservationPageReq;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

import java.time.LocalDate;
import java.time.LocalTime;
import java.util.List;

@Mapper
public interface ReservationMapper {

    int insert(Reservation reservation);

    List<Reservation> findAll(ReservationPageReq pageRequest);

    int countAll();

    Reservation findById(Long id);

    // 예약 조회 with 행 락
    Reservation findByIdForUpdate(@Param("reservationId") Long reservationId);

    // 예약 상태 변경
    int changeStatus(@Param("reservationId") Long reservationId,
                     @Param("expectedStatus") String expectedStatus,
                     @Param("newStatus") String newStatus);


    List<Cake> findAllCakeFlavor();

    void updateApi(Reservation r);

    void update(@Param("id") Long id, @Param("reservation") Reservation reservation);

    int updatePickupStatus(@Param("id") Long id, @Param("status") String status, @Param("pickedUpAt") Object o);

    int updateStatus(@Param("id") Long id, @Param("status")String reserved);

    void softDelete(Long id);

    // 삭제된 예약 목록 (최근에 삭제한 순서, 한 페이지)
    List<Reservation> findDeleted(ReservationPageReq pageRequest);

    int countDeleted();

    Reservation findDeletedById(Long id);

    // 예약 복구 (삭제 시각을 비움)
    int restore(Long id);

    void delete(Long id);

    void sortByPickUpTime();

    List<Reservation> findTodayOrderByPickUpTime(LocalDate date);


    List<Reservation> findByContactSuffix(String contactSuffix);

    List<Reservation> findByStatus(String status);

    boolean existsExactSameReservation(Reservation reserve);

    boolean existsByContact(String contact);

    List<Reservation> findFromTodayOrderByPickUpTime(LocalDate now);

    List<Reservation> findByDateOrderByPickUpTime(LocalDate date);

    List<Reservation> findTodayOrderByCreatedAtDesc(LocalDate date);

    List<Reservation> findFromTodayOrderByCreatedAtDesc();

    List<Reservation> findByDateOrderByCreatedAtDesc(LocalDate date);

    List<Reservation> findTodayByPickupStatusWaiting(LocalDate date);

    int insertOnSite(Reservation reservation);

    //CakeMovement
    List<Reservation> countDemandByDate(@Param("today") LocalDate today);

    Reservation findByCakeIdNCakeSizeToday(@Param("cakeId") Long cakeId, @Param("cakeSize") Integer cakeSize, @Param("today") LocalDate today);

    void updateWithProduce(@Param("id") Long id);

    Reservation findReservationIdForProduce(@Param("today") LocalDate today, @Param("cakeId") Long cakeId, @Param("cakeSize") Integer cakeSize);

    // 예약 정책용 쿼리 추가
    int countByDate(LocalDate resDate);

    int countByDateAndTime(@Param("resDate")LocalDate resDate, @Param("resTime")LocalTime resTime);

    void deleteTestReservations(String testContactPrefix);

    //2026.06.09 캐시 초기화용 쿼리 추가
    List<ReservationCountDto> countReservationsBetween(@Param("startDate") LocalDate startDate, @Param("endDate") LocalDate endDate);

    // 크리스마스 예약 화면
    List<Reservation> findChristmasList(@Param("date") LocalDate date, @Param("waiting") boolean waiting,
                                        @Param("pickupOrder") boolean pickupOrder);

    List<ReservationCountDto> countChristmasByHour(@Param("startDate") LocalDate startDate, @Param("endDate") LocalDate endDate);
}
