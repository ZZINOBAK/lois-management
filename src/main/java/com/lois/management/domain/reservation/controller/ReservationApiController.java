package com.lois.management.domain.reservation.controller;

import com.lois.management.domain.reservation.Reservation;
import com.lois.management.domain.reservation.dto.*;
import com.lois.management.domain.cake.service.CakeMovementService;
import com.lois.management.domain.reservation.service.ReservationService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.ResponseEntity;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.*;

import java.net.URI;
import java.time.LocalDate;
import java.util.List;

@Controller
@RequestMapping("/api/reservations")
@Slf4j
@RequiredArgsConstructor
@Tag(name = "Reservation API", description = "케이크 예약 CRUD")
public class ReservationApiController {
    private final ReservationService reservationService;
    private final CakeMovementService cakeMovementService;

    @Operation(summary = "예약 목록 조회")
    @GetMapping
    public List<ReservationSummaryRes> list(ReservationPageReq reservationPageReq) {
        return reservationService.findAllSummaries(reservationPageReq); // 응답 DTO로 반환 권장
    }

    @Operation(summary = "예약 단건 조회")
    @GetMapping("/{id}")
    public ReservationRes get(@PathVariable("id") Long id) {
        return reservationService.findOne(id);
    }

    @Operation(summary = "예약 생성")
    @PostMapping
    public ResponseEntity<ReservationRes> create(@Valid @RequestBody ReservationCreateReq req) {
        log.info("업무=예약생성 event=업무시작 entry=api:create commit=미확인");
        Long id = reservationService.create(req);
        log.info("업무=예약생성 event=업무처리종료 entry=api:create id={} commit=미확인", id);
        return ResponseEntity
                .created(URI.create("/api/reservations/" + id))
                .body(new ReservationRes(id, "CREATED"));
    }

    @Operation(summary = "예약 수정")
    @PutMapping("/{id}")
    public ReservationRes updateApi(@PathVariable("id") Long id,
                                 @Valid @RequestBody ReservationUpdateReq req) {
        reservationService.updateApi(id, req);
        return new ReservationRes(id, "UPDATED");
    }

    @Operation(summary = "예약 삭제")
    @DeleteMapping("/{id}")
    public ResponseEntity<Void> delete(@PathVariable("id") Long id) {
        reservationService.deleteById(id);
        return ResponseEntity.noContent().build();
    }

    // 픽업 완료 API (신규)
    @PostMapping("/pickup/{id}")
    public ResponseEntity<Void> pickup(@PathVariable("id") Long id) {
        if (id <= 0) {
            // 유효성 검사 실패
            log.info("업무=픽업완료 경로=api 결과=거절 사유=잘못된 예약 id reservation_id={}", id);
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid reservation ID");
        }

        // 예약 상태가 PICKED_UP이면 false
        boolean completed = reservationService.pickup(id);
        return ResponseEntity.noContent()
                .header("Pickup-Result", completed ? "completed" : "already-completed")
                .build();
    }

    // 픽업 취소 API (신규)
    @PostMapping("/pickup-cancel/{id}")
    public ResponseEntity<Void> cancelPickup(@PathVariable("id") Long id,
                                             @RequestParam("cancelReason") String cancelReason) {
        if (id <= 0) {
            // 유효성 검사 실패
            log.info("업무=픽업취소 경로=api 결과=거절 사유=잘못된 예약 id reservation_id={}", id);
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid reservation ID");
        }

        // 취소 이유는 둘 중 하나여야 함.
        if (!"MISTAKE".equals(cancelReason) && !"RETURNED".equals(cancelReason)) {
            log.info("업무=픽업취소 경로=api 결과=거절 사유=잘못된 취소 사유 값 reservation_id={}", id);
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid pickup cancellation reason");
        }
        // 예약 상태가 RESERVED이고 이미 취소된 경우 false
        boolean completed = reservationService.cancelPickup(id, cancelReason);
        return ResponseEntity.noContent()
                .header("Pickup-Cancel-Result", completed ? "completed" : "already-completed")
                .build();
    }

    @PatchMapping("/{id}/pickup-toggle") // 픽업 상태 토글
    public String togglePickup(@PathVariable("id") Long id, Model model, @RequestParam("rowNo") int rowNo,
                               HttpServletResponse response) {
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();

        log.info("[API] authType={} name={} authorities={}",
                auth.getClass().getSimpleName(),
                auth.getName(),
                auth.getAuthorities());

//        reservationService.togglePickupStatus(id);

        String requestId = "RES-" + System.currentTimeMillis();
        cakeMovementService.togglePickupReservation(id, requestId);

        Reservation updated = reservationService.findById(id);
        model.addAttribute("r", updated);
        model.addAttribute("today", LocalDate.now());
        model.addAttribute("rowNo", rowNo);

        //케이크 제작 상태 조각 업데이트용 트리거
        response.setHeader("HX-Trigger", "productionStatusChanged");

        // ✅ 픽업 버튼 fragment만 반환
//        return "reservation/reservation-dashboard :: pickupButton(r=${r})";
//        return "reservation/reservation-dashboard :: rowFragment(r=${r}, rowNo=${rowNo})";
        return "cake/reservation/fragments/reservation-row :: rowFragment(r=${r}, rowNo=${rowNo})";
    }

    @PatchMapping("/{id}/make-toggle") // 제작 상태 토글
    public String toggleMake(@PathVariable("id") Long id, Model model) {
        reservationService.toggleMakeStatus(id);
        Reservation updated = reservationService.findById(id);
        model.addAttribute("r", updated);

        // ✅ 맛/제작 버튼 fragment만 반환
        return "reservation/dashboard :: makeButton(r=${r})";
    }
}
