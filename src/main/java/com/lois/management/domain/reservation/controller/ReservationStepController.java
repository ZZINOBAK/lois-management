package com.lois.management.domain.reservation.controller;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.lois.management.domain.reservation.Reservation;
import com.lois.management.domain.reservation.service.ReservationService;
import jakarta.servlet.http.HttpServletResponse;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.bind.support.SessionStatus;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.LocalTime;

@Controller
@RequestMapping("/reservations")
@RequiredArgsConstructor
@SessionAttributes("reserve")
@Slf4j
public class ReservationStepController {
    private final ReservationService reservationService;

    @GetMapping("/step/{no}") //케이크 예약 - 예약하기 버튼 클릭 후 첫 페이지 로딩
    public String step(@PathVariable("no") int no, Model model) {
        if (no == 1) {
            model.addAttribute("cakes", reservationService.findAllCakeFlavor());
        }

        model.addAttribute("stepNo", no);
        return "cake/reservation/fragments/steps :: step" + no;
    }

    @PostMapping("/step/1") //케이크 예약 - 맛 선택
    public String submitStep1(@RequestParam("cakeId") Long cakeId,
                              @ModelAttribute("reserve") Reservation reserve,
                              Model model) {
        reserve.setCakeId(cakeId);
        model.addAttribute("stepNo", 2);
        return "cake/reservation/fragments/steps :: step2";
    }

    @PostMapping("/step/2") // 케이크 예약 - 날짜 선택, 12월 5일 수정
    public String submitStep2(
            @RequestParam("date")
            @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate date,
            @ModelAttribute("reserve") Reservation reserve,
            Model model
    ) {
        LocalDate today = LocalDate.now();
        LocalDate max   = today.plusMonths(3);   // 최대 3개월 후까지

        // 유효성 검사: 오늘 이전, 최대일 이후, 일요일(휴무)인 경우
        if (date.isBefore(today)
                || date.isAfter(max)
                || date.getDayOfWeek() == DayOfWeek.SUNDAY) {

            // 스텝2로 다시 돌려보내기
            model.addAttribute("stepNo", 2);
            model.addAttribute("errorMessage", "예약이 불가능한 날짜입니다. 다시 선택해주세요.");

            // 날짜 선택 화면(스텝2) 조각 다시 렌더링
            return "cake/reservation/fragments/steps :: step2";
        }

        // 통과하면 예약 객체에 날짜 세팅
        reserve.setResDate(date);

        // 다음 스텝 번호 세팅
        model.addAttribute("stepNo", 3);

        // 스텝3 조각 반환
        return "cake/reservation/fragments/steps :: step3";
    }

    @PostMapping("/step/3") //케이크 예약 - 시간 선택
    public String submitStep3(@RequestParam("time") LocalTime time,
                              @ModelAttribute("reserve") Reservation reserve,
                              Model model) {
        reserve.setResTime(time);
        model.addAttribute("stepNo", 4);
        return "cake/reservation/fragments/steps :: step4";
    }

    @PostMapping("/step/4") //케이크 예약 - 연락처 입력
    public String submitStep4(@RequestParam("contact") String contact,
                              @RequestParam(value = "force", defaultValue = "false") boolean force,
                              @ModelAttribute("reserve") Reservation reserve,
                              Model model,
                              HttpServletResponse response) throws JsonProcessingException {
        reserve.setContact(contact);

        // 2) 완전 동일 예약(연락처 + 픽업일시 + 케이크맛4개) 존재하면 "취소" (step5로 못 감)
        if (reservationService.existsExactSameReservation(reserve)) {
            response.setHeader("HX-Trigger", "{\"lois:alert\":{\"code\":\"DUP_EXACT\"}}");
            response.setStatus(HttpServletResponse.SC_NO_CONTENT); // 204
            return null; // HTMX는 헤더만 처리, DOM 교체 안 함
        }

        // 3) 연락처만 동일한 예약이 이미 있으면 "확인(confirm)" 요구 (force=false일 때만)
        if (!force && reservationService.existsByContact(contact)) {
            response.setHeader("HX-Trigger", "{\"lois:confirm\":{\"code\":\"DUP_CONTACT\"}}");
            response.setStatus(HttpServletResponse.SC_NO_CONTENT); // 204
            return null;
        }

        model.addAttribute("stepNo", 5);
        return "cake/reservation/fragments/steps :: step5";
    }

    @PostMapping("/step/5") //케이크 예약 - 예약정보 확인 후 확정
    public String submitStep5(@ModelAttribute("reserve") Reservation reserve,
                              Model model) {

        model.addAttribute("stepNo", 6);
        return "cake/reservation/fragments/steps :: step6";
    }

//    @PostMapping("/finish")
//    public ResponseEntity<Void> finish(@ModelAttribute("reserve") Reservation reserve,
//                         SessionStatus status) {
//        create(reserve);
//        status.setComplete();                 // 세션 정리
//
//        HttpHeaders headers = new HttpHeaders();
//        headers.add("HX-Redirect", "/reservations/dashboard"); // 쿼리로 완료표시
//        return new ResponseEntity<>(headers, HttpStatus.NO_CONTENT);
//    }

    @PostMapping("/finish") //케이크 예약 - 예약 완료
    public String finish(@ModelAttribute("reserve") Reservation reserve,
                         SessionStatus status,
                         RedirectAttributes redirect) {
        log.info("업무=예약생성 event=요청진입 entry=web:finish");
        reservationService.create(reserve);
        status.setComplete();
        redirect.addFlashAttribute("resvDone", true); // 완료 알림용 플래시
        return "redirect:/reservations";
    }
}
