package com.lois.management.domain.reservation.service;

import com.lois.management.domain.cake.Cake;
import com.lois.management.domain.cake.CakeMovement;
import com.lois.management.domain.reservation.Reservation;
import com.lois.management.domain.reservation.dto.*;
import com.lois.management.domain.reservation.mapper.ReservationMapper;
import com.lois.management.domain.cake.mapper.CakeMapper;
import com.lois.management.domain.cake.mapper.CakeStockMapper;
import com.lois.management.domain.cake.mapper.CakeMovementMapper;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;
import com.lois.management.domain.reservation.mapper.ReservationPolicyMapper;
import com.lois.management.domain.reservation.service.limiter.ReservationLimiter;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.ZoneId;
import java.util.*;

@Service
@Slf4j
//@RequiredArgsConstructor
public class ReservationService {
    // 크리스마스 그래프 시간 범위
    private static final int CHRISTMAS_FIRST_HOUR = 9;
    private static final int CHRISTMAS_LAST_HOUR = 19;
    private static final int DELETED_PAGE_SIZE = 10;

    private final ReservationMapper reservationMapper;
    private final CakeStockMapper cakeStockMapper;
    private final CakeMovementMapper cakeMovementMapper;
    private final ReservationPolicyMapper reservationPolicyMapper;
//    @Qualifier("localLockConcurrencyGuard")
    private final ReservationLimiter reservationConcurrencyGuard;
    private final CakeMapper cakeMapper;

    public ReservationService(ReservationMapper reservationMapper, ReservationPolicyMapper reservationPolicyMapper,
                             ReservationLimiter reservationConcurrencyGuard,
                             CakeStockMapper cakeStockMapper, CakeMovementMapper cakeMovementMapper,
                             CakeMapper cakeMapper) {
        this.reservationMapper = reservationMapper;
        this.reservationPolicyMapper = reservationPolicyMapper;
        this.reservationConcurrencyGuard = reservationConcurrencyGuard;
        this.cakeStockMapper = cakeStockMapper;
        this.cakeMovementMapper = cakeMovementMapper;
        this.cakeMapper = cakeMapper;
    }

    @Transactional
    public void create(Reservation reservation) {
        String contact = reservation.getContact();
        reservation.setContactSuffix(contact.substring(contact.length() - 4));

        log.info("현재 적용된 리미터 구현체 = {}", reservationConcurrencyGuard.getClass().getSimpleName());

        // 대기는 예약 한도가 찼을 때 받는 것이라 한도를 검사하지 않는다
        if (!"WAITING".equals(reservation.getStatus())
                && !reservationConcurrencyGuard.tryAcceptReservation(reservation.getResDate(), reservation.getResTime())) {
            throw new IllegalArgumentException("예약 가능 수량을 초과했습니다.");
        }

        log.info("업무=예약생성 event=SQL전달 res_date={} res_time={} cake_id={} paid={} commit=미확인",
                reservation.getResDate(), reservation.getResTime(), reservation.getCakeId(), reservation.getPaid());

        if(reservation.getCakeSize() == 0) {
            reservation.setCakeSize(2);
        }
        if(reservation.getStatus() == null) {
            reservation.setStatus("RESERVED");
        }
        int rows = reservationMapper.insert(reservation);

        log.info("업무=예약생성 event=DB처리반환 id={} affectedRows={} commit=미확인",
                     reservation.getId(), rows);
        if (rows == 0) {
            log.warn("업무=예약생성 event=반환행수확인 id={} affectedRows=0 commit=미확인", reservation.getId());
        }

    }

    public void createOnSite(Reservation reservation) {

        // 날짜/시간은 서버에서 강제
        reservation.setResDate(LocalDate.now());
        reservation.setResTime(LocalTime.now().withSecond(0).withNano(0));

        // 현장판매는 이미 나간 케이크
        reservation.setStatus("PICKED_UP");

        // 현장판매 식별자
        reservation.setContact("ON_SITE");

        // 결제 완료
        reservation.setPaid(true);

        log.info("업무=예약생성 event=SQL전달 stage=ReservationMapper.insertOnSite res_date={} res_time={} cake_id={} cake_size={} paid={} status={} commit=미확인",
                reservation.getResDate(), reservation.getResTime(), reservation.getCakeId(), reservation.getCakeSize(),
                reservation.getPaid(), reservation.getStatus());

        int rows = reservationMapper.insertOnSite(reservation);
        log.info("업무=예약생성 event=DB처리반환 stage=ReservationMapper.insertOnSite id={} affectedRows={} commit=미확인", reservation.getId(), rows);
        if (rows == 0) {
            log.warn("업무=예약생성 event=반환행수확인 stage=ReservationMapper.insertOnSite id={} affectedRows=0 commit=미확인", reservation.getId());
        }
    }

    public List<Reservation> findAll(ReservationPageReq pageRequest) {
        pageRequest.setTotalCount(reservationMapper.countAll());
        pageRequest.calculate();
        return reservationMapper.findAll(pageRequest);
    }

    public List<Reservation> findDeleted(ReservationPageReq pageRequest) {
        pageRequest.setSize(DELETED_PAGE_SIZE);
        pageRequest.setTotalCount(reservationMapper.countDeleted());
        pageRequest.calculate();
        return reservationMapper.findDeleted(pageRequest);
    }

    public Reservation findById(Long id) {
        return reservationMapper.findById(id);
    }

    public List<Cake> findAllCakeFlavor() {
        return reservationMapper.findAllCakeFlavor();
    }

    public void update(Long id, Reservation reservation) {
        if (reservation.getContact() != null) {
            String contact = reservation.getContact();
            reservation.setContactSuffix(contact.substring(contact.length() - 4));
        }
        reservationMapper.update(id, reservation);

        log.info("업무=예약수정 경로=web 결과=성공 reservation_id={} 변경됨", id);
    }

    // 픽업 완료 (신규)
    @Transactional
    public boolean pickup(Long reservationId) {
        // 예약 조회 with 행 락
        Reservation reservation = reservationMapper.findByIdForUpdate(reservationId);
        if (reservation == null) {
            // 예약 조회 중 예외 발생
            log.info("업무=픽업완료 경로=api 결과=거절 사유=예약 없음 reservation_id={}", reservationId);
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "예약을 찾을 수 없습니다.");
        }
        if ("PICKED_UP".equals(reservation.getStatus())) {
            // 이미 픽업 완료 건으로 false 반환
            log.info("업무=픽업완료 경로=api 결과=거절 사유=이미 픽업 완료 reservation_id={}", reservationId);
            return false;
        }
        if (!"RESERVED".equals(reservation.getStatus())) {
            // 예약 완료(RESERVED)인 경우에만 PICKED_UP 상태 변경 가능
            log.info("업무=픽업완료 경로=api 결과=거절 사유=RESERVED 상태 아님 reservation_id={} status={}",
                    reservationId, reservation.getStatus());
            throw new ResponseStatusException(HttpStatus.CONFLICT, "예약 완료 상태에서만 픽업할 수 있습니다.");
        }

        Long cakeId = reservation.getCakeId();
        int cakeSize = reservation.getCakeSize();

        // 스톡 수량 조회 with 행 락
        Integer quantity = cakeStockMapper.findQuantityForUpdate(cakeId, cakeSize);

        // 재고 있는 경우 true, 없는 경우 false
        boolean stockChanged = quantity != null && quantity > 0;

        // 재고 있는 경우만 스톡 감소
        if (stockChanged && cakeStockMapper.decreaseStock(cakeId, cakeSize) != 1) {
            // 스톡 감소 중 예외 발생
            log.info("업무=픽업완료 경로=api 결과=거절 사유=재고 차감 실패 reservation_id={}", reservationId);
            throw new IllegalStateException("Expected exactly one stock row");
        }

        // 예약 상태 변경: RESERVED -> PICED_UP
        if (reservationMapper.changeStatus(reservationId, "RESERVED", "PICKED_UP") != 1) {
            // 예약 상태 변경 중 예외 발생
            log.info("업무=픽업완료 경로=api 결과=거절 사유=상태 변경 실패 reservation_id={}", reservationId);
            throw new IllegalStateException("Expected exactly one reservation status change");
        }

        String requestId = UUID.randomUUID().toString();
        // 이력 저장: 픽업 완료
        if (cakeMovementMapper.insertPickupMovement(cakeId, cakeSize, "PICKED_UP",
                stockChanged, reservationId, requestId, null) != 1) {
            // 케이크 픽업 완료 이력 저장 중 예외 발생
            log.info("업무=픽업완료 경로=api 결과=거절 사유=이력 저장 실패 reservation_id={}", reservationId);
            throw new IllegalStateException("Expected exactly one pickup movement");
        }

        log.info("업무=픽업완료 경로=api 결과=성공 reservation_id={} 맛={} cake_size={} 재고차감={} request_id={}",
                reservationId, cakeMapper.findFlavorById(cakeId), cakeSize, stockChanged, requestId);
        return true;
    }

    // 픽업 취소 (신규)
    @Transactional
    public boolean cancelPickup(Long reservationId, String cancelReason) {
        // 예약 조회 with 행 락
        Reservation reservation = reservationMapper.findByIdForUpdate(reservationId);
        if (reservation == null) {
            // 예약 조회 중 예외 발생
            log.info("업무=픽업취소 경로=api 결과=거절 사유=예약 없음 reservation_id={}", reservationId);
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "예약을 찾을 수 없습니다.");
        }

        // 스톡 변경 여부, move_type 조회 with 행 락
        CakeMovement pickup = cakeMovementMapper.findLatestPickupMovementForUpdate(reservationId);

        // 이미 픽업 취소 된 건 false 반환: 픽업 이력이 있고, 예약 상태가 RESERVED이고, 이력의 가장 최신 무브타입이 UNDO_PICKED_UP인 예약
        if (pickup != null && "RESERVED".equals(reservation.getStatus())
                && "UNDO_PICKED_UP".equals(pickup.getMoveType())) {
            log.info("업무=픽업취소 경로=api 결과=거절 사유=이미 픽업 취소 reservation_id={}", reservationId);
            return false;
        }

        // 픽업 취소 불가 건 예외 반환: 예약 상태가 PICKED_UP이 아니거나, 픽업 이력이 없거나, 이력의 가장 최신 무브타입이 PICKED_UP이 아닌 예약
        if (!"PICKED_UP".equals(reservation.getStatus()) || pickup == null
                || !"PICKED_UP".equals(pickup.getMoveType())) {
            log.info("업무=픽업취소 경로=api 결과=거절 사유=상태·이력 불일치 reservation_id={} status={} move_type={}",
                    reservationId, reservation.getStatus(), pickup == null ? null : pickup.getMoveType());
            throw new ResponseStatusException(HttpStatus.CONFLICT, "취소할 픽업 이력과 예약 상태가 일치하지 않습니다.");
        }

        Long cakeId = pickup.getCakeId();
        Integer cakeSize = pickup.getCakeSize();
        boolean stockChanged = "RETURNED".equals(cancelReason) || Boolean.TRUE.equals(pickup.getStockChanged());

        // 실물 반환 또는 원본 픽업에서 차감했던 처리 정정이면 스톡 증가
        if (stockChanged && cakeStockMapper.increaseStock(cakeId, cakeSize) != 1) {
            // 스톡 증가 중 예외 발생
            log.info("업무=픽업취소 경로=api 결과=거절 사유=재고 증가 실패 reservation_id={}", reservationId);
            throw new IllegalStateException("Expected exactly one stock row");
        }

        // 예약 상태 변경: PICKED_UP -> RESERVED
        if (reservationMapper.changeStatus(reservationId, "PICKED_UP", "RESERVED") != 1) {
            // 예약 상태 변경 중 예외 발생
            log.info("업무=픽업취소 경로=api 결과=거절 사유=상태 변경 실패 reservation_id={}", reservationId);
            throw new IllegalStateException("Expected exactly one reservation status change");
        }

        String requestId = UUID.randomUUID().toString();
        // 이력 저장: 픽업 취소
        if (cakeMovementMapper.insertPickupMovement(cakeId, cakeSize, "UNDO_PICKED_UP",
                stockChanged, reservationId, requestId,
                "RETURNED".equals(cancelReason) ? "케이크를 돌려받았어요" : "아직 픽업 전이에요") != 1) {
            // 픽업 취소 이력 수정 중 예외 발생
            log.info("업무=픽업취소 경로=api 결과=거절 사유=이력 저장 실패 reservation_id={}", reservationId);
            throw new IllegalStateException("Expected exactly one pickup cancellation movement");
        }

        log.info("업무=픽업취소 경로=api 결과=성공 reservation_id={} 맛={} cake_size={} 재고증가={} request_id={}",
                reservationId, cakeMapper.findFlavorById(cakeId), cakeSize, stockChanged, requestId);
        return true;
    }


    @Transactional
    public void toggleMakeStatus(Long id) {
        Reservation r = reservationMapper.findById(id);
        if (r == null) {
            throw new NoSuchElementException("Reservation not found");
        }

        if ("PICKED_UP".equals(r.getStatus())) {
            log.info("event=SQL전달 stage=ReservationMapper.updateMakeStatus id={} make_status=RESERVED commit=미확인", id);
            int affectedRows = reservationMapper.updateStatus(id, "RESERVED");
            log.info("event=DB처리반환 stage=ReservationMapper.updateMakeStatus id={} affectedRows={} commit=미확인", id, affectedRows);
        } else {
            log.info("event=SQL전달 stage=ReservationMapper.updateMakeStatus id={} make_status=READY commit=미확인", id);
            int affectedRows = reservationMapper.updateStatus(id, "PICKED_UP");
            log.info("event=DB처리반환 stage=ReservationMapper.updateMakeStatus id={} affectedRows={} commit=미확인", id, affectedRows);
        }

    }


    public void delete(Long id) {
        Reservation reservation = reservationMapper.findById(id);
        if (reservation == null) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "예약을 찾을 수 없습니다.");
        }
        if ("PICKED_UP".equals(reservation.getStatus())) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "픽업 취소 후 삭제할 수 있어요.");
        }

        reservationMapper.softDelete(id);
    }

    // 삭제된 예약 복구: 지난 날짜와 이미 있는 같은 예약은 막는다. 예약 한도는 확인하지 않는다.
    // 실패 사유는 ResponseStatusException의 reason(NOT_DELETED, PAST, DUPLICATE)으로 알린다.
    public void restore(Long id) {
        Reservation reservation = reservationMapper.findDeletedById(id);
        if (reservation == null) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "NOT_DELETED");
        }
        if (reservation.getResDate().isBefore(LocalDate.now(ZoneId.of("Asia/Seoul")))) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "PAST");
        }
        if (existsExactSameReservation(reservation)) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "DUPLICATE");
        }

        // 확인하는 사이에 다른 기기에서 먼저 복구한 경우
        if (reservationMapper.restore(id) != 1) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "NOT_DELETED");
        }
    }

    public void sortByPickUpTime() {
        reservationMapper.sortByPickUpTime();
    }

    public List<Reservation> findTodayOrderByPickUpTime(LocalDate today) {
        return reservationMapper.findTodayOrderByPickUpTime(today);
    }

    public List<Reservation> findFromTodayOrderByPickUpTime() {
        return reservationMapper.findFromTodayOrderByPickUpTime(LocalDate.now());

    }


    public void deleteById(Long id) {
    }


//API
    @Transactional
    public Long create(ReservationCreateReq req) {
        Reservation r = new Reservation();
        r.setCakeId(req.cakeId());
        r.setResDate(LocalDate.parse(req.resDate()));
        r.setResTime(LocalTime.parse(req.resTime()));
        r.setContact(req.contact());
        r.setPaid(Boolean.TRUE.equals(req.paid()));

        // DB 저장 (기존 void 메서드 그대로 재사용)
        create(r);

        // ✅ 여기서 r.getId()를 직접 반환
        // (MyBatis의 <selectKey>로 id가 자동 채워진 경우)
        return r.getId();
    }

    public void updateApi(Long id, ReservationUpdateReq req) {
        Reservation r = reservationMapper.findById(id);
        if (r == null) {
            log.info("업무=예약수정 경로=api 결과=거절 사유=예약 없음 reservation_id={}", id);
            throw new NoSuchElementException("Reservation not found with id: " + id);
        }
        if (req.resDate() != null) r.setResDate(LocalDate.parse(req.resDate()));
        if (req.resTime() != null) r.setResTime(LocalTime.parse(req.resTime()));
        if (req.contact() != null) {
            r.setContact(req.contact());
            r.setContactSuffix(req.contact().substring(req.contact().length() - 4));
        }
        if (req.paid() != null) r.setPaid(req.paid());
        if (req.status() != null) r.setStatus(req.status());
        if (req.note() != null) r.setNote(req.note());
        reservationMapper.updateApi(r);

        log.info("업무=예약수정 경로=api 결과=성공 reservation_id={} 변경됨", id);
    }

    public ReservationRes findOne(Long id) {
        Reservation r = reservationMapper.findById(id);
        if (r == null) {
            throw new NoSuchElementException("Reservation not found with id: " + id);
        }
        return new ReservationRes(r.getId(), r.getStatus());
    }

    public List<ReservationSummaryRes> findAllSummaries(ReservationPageReq pageRequest) {
        return reservationMapper.findAll(pageRequest).stream()
                .map(r -> new ReservationSummaryRes(
                        r.getId(),
                        r.getCakeId(),
                        r.getResDate() != null ? r.getResDate().toString() : null,
                        r.getResTime() != null ? r.getResTime().toString() : null,
                        r.getStatus()
                ))
                .toList();
    }

    public List<Reservation> findByContactSuffix(String contactSuffix) {
        return reservationMapper.findByContactSuffix(contactSuffix);

    }

    public List<Reservation> findByStatus(String status) {
        return reservationMapper.findByStatus(status);
    }

    public boolean existsExactSameReservation(Reservation reserve) {
        return reservationMapper.existsExactSameReservation(reserve);

    }

    public boolean existsByContact(String contact) {
        return reservationMapper.existsByContact(contact);
    }

    public List<Reservation> findByDateOrderByPickUpTime(LocalDate date) {
        return reservationMapper.findByDateOrderByPickUpTime(date);
    }

    public List<Reservation> findTodayOrderByCreatedAtDesc(LocalDate today) {
        return reservationMapper.findTodayOrderByCreatedAtDesc(today);
    }

    public List<Reservation> findFromTodayOrderByCreatedAtDesc() {
        return reservationMapper.findFromTodayOrderByCreatedAtDesc();

    }

    public List<Reservation> findByDateOrderByCreatedAtDesc(LocalDate date) {
        return reservationMapper.findByDateOrderByCreatedAtDesc(date);

    }

    public List<Reservation> findTodayByPickupStatusWaiting(LocalDate date) {
        return reservationMapper.findTodayByPickupStatusWaiting(date);

    }


    public List<Reservation> countDemandByDate(LocalDate today) {
        return reservationMapper.countDemandByDate(today);
    }

    public void updatePickupStatus(Long reservationId, String status, LocalDateTime now) {
        log.info("event=SQL전달 stage=ReservationMapper.updatePickupStatus id={} pickup_status={} picked_up_at={} commit=미확인",
                reservationId, status, now);
        int affectedRows = reservationMapper.updatePickupStatus(reservationId, status, now);
        log.info("event=DB처리반환 stage=ReservationMapper.updatePickupStatus id={} affectedRows={} commit=미확인", reservationId, affectedRows);
    }


    public Long readyToReserved(Long cakeId, Integer cakeSize, LocalDate today) {
        Reservation reservation = reservationMapper.findByCakeIdNCakeSizeToday(cakeId, cakeSize, today);
        if (reservation == null) {
            return 0L;
        }
        toggleMakeStatus(reservation.getId());
        return reservation.getId();
    }


    @Transactional
    public void createPhotoReservations(List<Reservation> reservations) {
        for (Reservation reservation : reservations) {
            create(reservation);
        }
    }

    // 크리스마스 예약 화면: waiting이 false면 예약(예약완료·픽업완료), true면 대기 목록
    // pickupOrder가 true면 픽업 시간순, false면 등록순
    public List<Reservation> findChristmasList(LocalDate date, boolean waiting, boolean pickupOrder) {
        return reservationMapper.findChristmasList(date, waiting, pickupOrder);
    }

    // 크리스마스 수정 창 저장: 정보 수정과 상태 변경(예약↔픽업, 대기→예약)을 한 트랜잭션으로 처리한다.
    // 픽업→예약은 취소 이유 없이 실수 정정(MISTAKE)으로 처리한다.
    // 대기→예약은 상태를 바꾼 뒤 예약 한도 자리를 잡고, 꽉 찼으면 FULL로 실패해 전체가 되돌아간다.
    // (한도 카운터는 메모리라 되돌아가지 않으므로, 상태 변경이 확실히 된 다음 마지막에 자리를 잡는다)
    @Transactional
    public void updateChristmas(Long id, Reservation reservation, String status) {
        if (!"RESERVED".equals(status) && !"PICKED_UP".equals(status)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "알 수 없는 예약 상태입니다.");
        }
        Reservation current = reservationMapper.findById(id);
        if (current == null) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "예약을 찾을 수 없습니다.");
        }
        boolean waitingToReserved = "WAITING".equals(current.getStatus());
        if (waitingToReserved && !"RESERVED".equals(status)) {
            // 대기에서 바로 픽업으로 가지 않는다
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "대기는 예약으로만 바꿀 수 있습니다.");
        }
        // 연락처를 비워 두면 기존 연락처를 그대로 둔다 (update는 null인 값을 바꾸지 않음)
        if (reservation.getContact() != null && reservation.getContact().isBlank()) {
            reservation.setContact(null);
        }
        update(id, reservation);

        if (waitingToReserved) {
            if (reservationMapper.changeStatus(id, "WAITING", "RESERVED") != 1) {
                throw new ResponseStatusException(HttpStatus.CONFLICT, "예약 상태가 바뀌었습니다.");
            }
            Reservation saved = reservationMapper.findById(id);
            if (!reservationConcurrencyGuard.tryAcceptReservation(saved.getResDate(), saved.getResTime())) {
                throw new ResponseStatusException(HttpStatus.CONFLICT, "FULL");
            }
            return;
        }
        if (status.equals(current.getStatus())) {
            return;
        }
        if ("PICKED_UP".equals(status)) {
            pickup(id);
        } else {
            cancelPickup(id, "MISTAKE");
        }
    }

    // 크리스마스 추가 창 저장: 연락처 형식(010-XXXX-XXXX)을 확인하고, 완전히 같은 예약은 막은 뒤 기존 create로 저장한다.
    // 상태는 요청 값과 상관없이 서버가 정한다 (대기 칸이면 WAITING, 예약 칸이면 RESERVED).
    // 실패 사유는 ResponseStatusException의 reason(INVALID_PHONE, DUPLICATE, FULL)으로 알린다.
    @Transactional
    public void createChristmas(Reservation reservation, boolean waiting) {
        reservation.setStatus(waiting ? "WAITING" : "RESERVED");
        String contact = reservation.getContact();
        if (contact == null || !contact.matches("010-\\d{4}-\\d{4}")) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "INVALID_PHONE");
        }

        if (existsExactSameReservation(reservation)) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "DUPLICATE");
        }
        try {
            create(reservation);
        } catch (IllegalArgumentException e) {
            // create는 예약 한도를 넘으면 IllegalArgumentException을 던진다
            throw new ResponseStatusException(HttpStatus.CONFLICT, "FULL");
        }
    }

    // 크리스마스 수정 창 삭제: 픽업완료 예약은 픽업 이력이 남아 있어 삭제하지 않는다.
    public void deleteChristmas(Long id) {
        delete(id);
    }

    // 크리스마스 3일의 시간별(9~19시) 예약 수. 예약이 없는 시간은 0
    public Map<LocalDate, Map<Integer, Integer>> countChristmasByDateAndHour() {
        List<LocalDate> dates = christmasDates();
        Map<LocalDate, Map<Integer, Integer>> counts = new LinkedHashMap<>();
        for (LocalDate date : dates) {
            counts.put(date, emptyHourlyCounts());
        }

        List<ReservationCountDto> rows =
                reservationMapper.countChristmasByHour(dates.get(0), dates.get(dates.size() - 1));
        for (ReservationCountDto row : rows) {
            Map<Integer, Integer> hourlyCounts = counts.get(row.resDate());
            int hour = row.resTime().getHour();
            // 그래프에 없는 시간(9시 이전, 19시 이후)은 넣지 않는다
            if (hourlyCounts != null && hourlyCounts.containsKey(hour)) {
                hourlyCounts.put(hour, row.count());
            }
        }
        return counts;
    }

    // 화면에 보여줄 날짜: 요청 날짜가 12/23~25면 그 날짜, 아니면 오늘(12/23~25일 때) 또는 23일
    public LocalDate selectChristmasDate(LocalDate requested) {
        List<LocalDate> dates = christmasDates();
        if (requested != null && dates.contains(requested)) {
            return requested;
        }
        LocalDate today = LocalDate.now(ZoneId.of("Asia/Seoul"));
        if (dates.contains(today)) {
            return today;
        }
        return dates.get(0);
    }

    private List<LocalDate> christmasDates() {
        int year = LocalDate.now(ZoneId.of("Asia/Seoul")).getYear();
        return List.of(LocalDate.of(year, 12, 23), LocalDate.of(year, 12, 24), LocalDate.of(year, 12, 25));
    }

    private Map<Integer, Integer> emptyHourlyCounts() {
        Map<Integer, Integer> hourlyCounts = new LinkedHashMap<>();
        for (int hour = CHRISTMAS_FIRST_HOUR; hour <= CHRISTMAS_LAST_HOUR; hour++) {
            hourlyCounts.put(hour, 0);
        }
        return hourlyCounts;
    }
}
