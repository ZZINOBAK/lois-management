package com.lois.management.domain.reservation.controller;

import com.lois.management.domain.reservation.Reservation;
import com.lois.management.domain.reservation.service.ReservationService;
import jakarta.servlet.http.HttpServletResponse;
import lombok.RequiredArgsConstructor;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

import java.time.LocalDate;
import java.util.Map;

@Controller
@RequestMapping("/reservations")
@RequiredArgsConstructor
public class ChristmasReservationController {
    private final ReservationService reservationService;

    @GetMapping("/christmas") // 크리스마스 예약 화면 (12/23~25 날짜 버튼, 시간별 그래프, 예약·대기 목록)
    public String showChristmas(@RequestParam(name = "date", required = false)
                                @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate date,
                                @RequestParam(name = "reservedSort", defaultValue = "created") String reservedSort,
                                @RequestParam(name = "waitingSort", defaultValue = "created") String waitingSort,
                                Model model) {
        addChristmasModel(model, date, reservedSort, waitingSort);
        return "cake/reservation/fragments/christmas :: christmas";
    }

    @GetMapping("/{id}/christmas-edit") // 크리스마스 화면 수정 창
    public String showChristmasEdit(@PathVariable("id") Long id, Model model) {
        model.addAttribute("r", reservationService.findById(id));
        return "cake/reservation/fragments/christmas :: christmasEdit";
    }

    @PatchMapping("/{id}/christmas") // 크리스마스 수정 창 저장 (정보 + 상태, 대기→예약 포함), 저장 후 크리스마스 화면 유지
    public String updateChristmas(@PathVariable("id") Long id,
                                  @ModelAttribute Reservation reservation,
                                  @RequestParam("status") String status,
                                  @RequestParam(name = "date", required = false)
                                  @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate date,
                                  @RequestParam(name = "reservedSort", defaultValue = "created") String reservedSort,
                                  @RequestParam(name = "waitingSort", defaultValue = "created") String waitingSort,
                                  Model model,
                                  HttpServletResponse response) {
        try {
            reservationService.updateChristmas(id, reservation, status);
        } catch (ResponseStatusException e) {
            // 실패 시 화면을 바꾸지 않고 상태 코드와 사유 헤더만 보낸다 (창 안에 안내 표시, null 반환 = 화면 없음)
            response.setStatus(e.getStatusCode().value());
            response.setHeader("X-Christmas-Error", e.getReason());
            return null;
        }

        addChristmasModel(model, date, reservedSort, waitingSort);
        return "cake/reservation/fragments/christmas :: christmas";
    }

    @DeleteMapping("/{id}/christmas") // 크리스마스 수정 창 삭제, 삭제 후 크리스마스 화면 유지
    public String deleteChristmas(@PathVariable("id") Long id,
                                  @RequestParam(name = "date", required = false)
                                  @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate date,
                                  @RequestParam(name = "reservedSort", defaultValue = "created") String reservedSort,
                                  @RequestParam(name = "waitingSort", defaultValue = "created") String waitingSort,
                                  Model model) {
        reservationService.deleteChristmas(id);

        addChristmasModel(model, date, reservedSort, waitingSort);
        return "cake/reservation/fragments/christmas :: christmas";
    }

    @GetMapping("/christmas-new") // 크리스마스 예약·대기 추가 창 (날짜는 선택된 탭 날짜로 고정)
    public String showChristmasCreate(@RequestParam(name = "date", required = false)
                                      @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate date,
                                      @RequestParam(name = "waiting", defaultValue = "false") boolean waiting,
                                      Model model) {
        model.addAttribute("resDate", reservationService.selectChristmasDate(date));
        model.addAttribute("waiting", waiting);
        model.addAttribute("cakes", reservationService.findAllCakeFlavor());
        return "cake/reservation/fragments/christmas :: christmasCreate";
    }

    @PostMapping("/christmas") // 크리스마스 예약·대기 추가 저장 (기존 create 사용), 저장 후 크리스마스 화면 유지
    public String createChristmas(@ModelAttribute Reservation reservation,
                                  @RequestParam(name = "waiting", defaultValue = "false") boolean waiting,
                                  @RequestParam(name = "date", required = false)
                                  @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate date,
                                  @RequestParam(name = "reservedSort", defaultValue = "created") String reservedSort,
                                  @RequestParam(name = "waitingSort", defaultValue = "created") String waitingSort,
                                  Model model,
                                  HttpServletResponse response) {
        try {
            reservationService.createChristmas(reservation, waiting);
        } catch (ResponseStatusException e) {
            // 실패 시 화면을 바꾸지 않고 상태 코드와 사유 헤더만 보낸다 (창 안에 안내 표시, null 반환 = 화면 없음)
            response.setStatus(e.getStatusCode().value());
            response.setHeader("X-Christmas-Error", e.getReason());
            return null;
        }

        addChristmasModel(model, date, reservedSort, waitingSort);
        return "cake/reservation/fragments/christmas :: christmas";
    }

    // 크리스마스 화면 모델: 날짜 버튼·그래프·예약/대기 목록. 정렬값은 pickup이면 픽업순, 그 외에는 등록순
    private void addChristmasModel(Model model, LocalDate date, String reservedSort, String waitingSort) {
        boolean reservedPickupOrder = "pickup".equals(reservedSort);
        boolean waitingPickupOrder = "pickup".equals(waitingSort);
        Map<LocalDate, Map<Integer, Integer>> christmasCounts = reservationService.countChristmasByDateAndHour();
        LocalDate selectedDate = reservationService.selectChristmasDate(date);

        model.addAttribute("christmasCounts", christmasCounts);
        model.addAttribute("selectedDate", selectedDate);
        model.addAttribute("reservedSort", reservedPickupOrder ? "pickup" : "created");
        model.addAttribute("waitingSort", waitingPickupOrder ? "pickup" : "created");
        model.addAttribute("reservations", reservationService.findChristmasList(selectedDate, false, reservedPickupOrder));
        model.addAttribute("waitings", reservationService.findChristmasList(selectedDate, true, waitingPickupOrder));
    }

}
