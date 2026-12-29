package com.lois.management.domain.reservation.controller;

import com.lois.management.domain.cake.Cake;
import com.lois.management.domain.cake.dto.CakeProductionNeedDto;
import com.lois.management.domain.cake.service.CakeMovementService;
import com.lois.management.domain.cake.service.CakeProductionService;
import com.lois.management.domain.cake.service.CakeService;
import com.lois.management.domain.reservation.Reservation;
import com.lois.management.domain.reservation.dto.ProductionStatus;
import com.lois.management.domain.reservation.dto.ReservationPageReq;
import com.lois.management.domain.reservation.service.GeminiService;
import com.lois.management.domain.reservation.service.ReservationService;
import jakarta.servlet.http.HttpServletResponse;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

@Controller
@RequestMapping("/reservations")
@RequiredArgsConstructor
@SessionAttributes("reserve")
@Slf4j
public class ReservationController {
    private final ReservationService reservationService;
    private final CakeMovementService cakeMovementService;
    private final CakeService cakeService;
    private final CakeProductionService cakeProductionService;

    @GetMapping // GET 요청 /reservations
    public String showDashboard(ReservationPageReq pageRequest, Model model) {
        LocalDate today = LocalDate.now(ZoneId.of("Asia/Seoul"));

        List<Reservation> reservations = reservationService.findTodayOrderByPickUpTime(today);
        log.info("예약 조회 결과 size={}", reservations.size());

        List<Cake> flavors = cakeService.findFlavorsForDashboard();

        ProductionStatus status = dashboardProductionStatus(today, reservations, model);

        try {
            model.addAttribute("reservations", reservations);
            model.addAttribute("range", "today");
            model.addAttribute("flavors", flavors);
            model.addAttribute("status", status);
            model.addAttribute("today", today);

        } catch (Exception e) {
            log.error("모델에 데이터 추가 중 오류 발생(error). reservations={}", reservations, e);
            throw e; // 오류 재발생
        }
        return "cake/reservation/reservation-dashboard";
    }

    @GetMapping("/list") // 필터 조회
    public String sortByPickUpTime(ReservationPageReq pageRequest,
                                   @RequestParam(name = "range", defaultValue = "all") String range,
                                   @RequestParam(name = "sort", required = false) String sort,
                                   @RequestParam(name = "date", required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate date,
                                   Model model) {

        List<Reservation> reservations = new ArrayList<>();
        LocalDate today = LocalDate.now(ZoneId.of("Asia/Seoul"));

        // 1) sort 기본값 (없으면 null)
        String s = (sort == null) ? "" : sort.trim().toLowerCase();

        // 2) sort + range 조합 처리
        switch (s) {
            case "created-at": // 등록순(예: 최신등록순)
                if ("today".equals(range)) {
                    reservations = reservationService.findTodayOrderByCreatedAtDesc(today);
                } else if ("from-today".equals(range)) {
                    reservations = reservationService.findFromTodayOrderByCreatedAtDesc();
                } else if ("date".equals(range) && date != null) {
                    reservations = reservationService.findByDateOrderByCreatedAtDesc(date);
                }
                break;

            case "reserved": // 미픽업 예약건만 조회
                if ("today".equals(range)) {
                    reservations = reservationService.findTodayByPickupStatusWaiting(today);
                } else {
                    reservations = reservationService.findByStatus("RESERVED");
                }
                break;

            default:
                // sort 없거나 알 수 없는 값: 범위만 적용 (기본 정렬은 서비스에서 결정)
                if ("today".equals(range)) {
                    // 오늘 날짜 + 시간 순 정렬
                    reservations = reservationService.findTodayOrderByPickUpTime(today);
                } else if ("from-today".equals(range)) {
                    // 전체 + 시간 순 정렬 / 오늘부터 전체조회
                    reservations = reservationService.findFromTodayOrderByPickUpTime();
                } else if ("date".equals(range) && date != null) {
                    // 특정 날짜 예약 + 시간 오름차순
                    reservations = reservationService.findByDateOrderByPickUpTime(date);
                } else {
//                    reservations = reservationService.findAll();
                    reservations = reservationService.findAll(pageRequest);
                }
        }

        LocalDate targetDate = null;
        if ("today".equals(range)) {
            targetDate = LocalDate.now();
        } else if ("date".equals(range) && date != null) {
            targetDate = date;
        }

        List<Cake> flavors = cakeService.findFlavorsForDashboard();

//        ProductionStatus status = dashboardProductionStatus(today, reservations, model);


        addTodayProductionReadyIds(model);
        model.addAttribute("reservations", reservations);
        model.addAttribute("cakeSizes", List.of(2, 1));

        model.addAttribute("flavors", flavors);

//        model.addAttribute("status", status);

        model.addAttribute("today", LocalDate.now());
        model.addAttribute("range", range);
        model.addAttribute("date", targetDate);         // ✅ 추가 (프린트용)


        // list fragment만 리턴 (대시보드 템플릿의 th:fragment="list")
        return "cake/reservation/reservation-dashboard :: list";
    }

    @GetMapping("/deleted") // 삭제된 예약 창 내용 (최근에 삭제한 순서)
    public String showDeleted(ReservationPageReq pageRequest, Model model) {
        model.addAttribute("reservations", reservationService.findDeleted(pageRequest));
        model.addAttribute("today", LocalDate.now(ZoneId.of("Asia/Seoul")));
        return "cake/reservation/fragments/deleted-reservations :: deletedReservations";
    }

    @PatchMapping("/{id}/restore") // 삭제된 예약 복구, 성공하면 복구 버튼 자리에 들어갈 "복구됨" 조각만 반환
    public String restore(@PathVariable("id") Long id, HttpServletResponse response) {
        try {
            reservationService.restore(id);
        } catch (ResponseStatusException e) {
            // 실패 시 화면을 바꾸지 않고 상태 코드와 사유 헤더만 보낸다 (null 반환 = 화면 없음)
            response.setStatus(e.getStatusCode().value());
            response.setHeader("X-Restore-Error", e.getReason());
            return null;
        }
        return "cake/reservation/fragments/deleted-reservations :: restored";
    }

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

    public List<Reservation> findAll(ReservationPageReq pageRequest) { //케이크 예약 전체 조회
        return reservationService.findAll(pageRequest);
    }

    @GetMapping("/{id}") //케이크 예약(id) 상세 조회
    public Reservation findById(@PathVariable("id") Long id) {
        return reservationService.findById(id);
    }

    @GetMapping("/search") //번호로 예약 검색
    public String findByContact(@RequestParam("contactSuffix") String contactSuffix, Model model) {

        List<Reservation> reservations = reservationService.findByContactSuffix(contactSuffix);


        addTodayProductionReadyIds(model);
        model.addAttribute("reservations", reservations);

        // ✅ showDashboard랑 똑같이 today도 내려주기
        model.addAttribute("today", LocalDate.now());

        // 🔥 list fragment만 리턴 (대시보드 템플릿의 th:fragment="list")
        return "cake/reservation/reservation-dashboard :: list";
    }

    @GetMapping("/print")
    public String printReservations(
            @RequestParam(name = "range", defaultValue = "today") String range,
            @RequestParam(name = "date", required = false)
            @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate date,
            Model model) {

        LocalDate targetDate;
        if ("date".equals(range) && date != null) {
            targetDate = date;
        } else {
            targetDate = LocalDate.now();
        }

        // 대상 날짜 예약 건 픽업시간 오름차순 조회
        List<Reservation> reservations =
                reservationService.findByDateOrderByPickUpTime(targetDate);

        model.addAttribute("reservations", reservations);
        model.addAttribute("today", targetDate);  // print.html에서 today로 찍고 있으니 targetDate를 넣어줌
        model.addAttribute("range", range);
        model.addAttribute("date", targetDate);

        return "cake/reservation/print";
    }


    @GetMapping("/new") //케이크 예약 - 예약하기 버튼
    public String startReserve(Model model) {

        model.addAttribute("reserve", new Reservation());
        return "cake/reservation/reserve";
    }



    @PostMapping //케이크 예약 DB 생성
    public void create(Reservation reservation) {
        log.info("컨트롤러 업무=예약생성 event=업무시작 stage=web:create commit=미확인");
        reservationService.create(reservation);
        log.info("컨트롤러 업무=예약생성 event=업무처리종료 stage=web:create id={} commit=미확인",
                reservation.getId());
    }

    @PostMapping("/on-site") //케이크 예약 DB 생성
    public String createOnSite(Reservation reservation) {
        log.info("업무=예약생성 event=업무시작 entry=web:on-site commit=미확인");
        reservationService.createOnSite(reservation);
        log.info("업무=예약생성 event=업무처리종료 entry=web:on-site id={} commit=미확인", reservation.getId());
        return "redirect:/reservations";
    }

    @PostMapping("/sample") //케이크 예약 임의 DB 생성
    public String createSampleReservation() {

        Reservation r = new Reservation();
        r.setResDate(LocalDate.now());
        r.setResTime(LocalTime.of(19, 0)); // 오후 7시
        r.setCakeId(1L);                   // 샘플용 케이크 id (있던 거 하나)
        r.setCakeSize(2);
        r.setContact("010-0000-0000");
        r.setPaid(false);
        r.setNote("샘플 데이터");

        reservationService.create(r);      // 평소 쓰던 저장 메서드

        Reservation rr = new Reservation();
        rr.setResDate(LocalDate.now());
        rr.setResTime(LocalTime.of(17, 0)); // 오후 7시
        rr.setCakeId(1L);                   // 샘플용 케이크 id (있던 거 하나)
        rr.setCakeSize(2);
        rr.setContact("010-1111-1111");
        rr.setPaid(false);
        rr.setNote("샘플 데이터");

        reservationService.create(rr);      // 평소 쓰던 저장 메서드

        return "redirect:/reservations";
    }

    @GetMapping("/{id}/edit") //케이크 예약(id) 수정 버튼 - 대시보드 수정 창
    public String editReservation(@PathVariable("id") Long id, Model model) {
        model.addAttribute("r", reservationService.findById(id));
        model.addAttribute("cakes", reservationService.findAllCakeFlavor());
        return "cake/reservation/edit-reservation :: reservationEdit";
    }

    @PatchMapping("/{id}") //케이크 예약(id) 수정 DB 업데이트 - 창을 닫고 목록을 다시 불러오는 일은 화면(JS)이 한다
    public ResponseEntity<Void> update(@PathVariable("id") Long id, @ModelAttribute Reservation reservation) {
        reservationService.update(id, reservation);
        return ResponseEntity.noContent().build();
    }

    @PatchMapping("/{id}/pickup-toggle") // 픽업 상태 토글
    public String togglePickup(@PathVariable("id") Long id, Model model) {
//        reservationService.togglePickupStatus(id);

        String requestId = "PICK-" + System.currentTimeMillis();
//        cakeMovementService.pickupReservation(id, requestId);
        cakeMovementService.togglePickupReservation(id, requestId);


        Reservation updated = reservationService.findById(id);
        model.addAttribute("r", updated);

        // ✅ 픽업 버튼 fragment만 반환
        return "cake/reservation/reservation-dashboard :: pickupButton(r=${r})";
    }

    @PatchMapping("/{id}/make-toggle") // 제작 상태 토글
    public String toggleMake(@PathVariable("id") Long id, Model model) {
        reservationService.toggleMakeStatus(id);
        Reservation updated = reservationService.findById(id);
        model.addAttribute("r", updated);

        // ✅ 맛/제작 버튼 fragment만 반환
        return "cake/reservation/reservation-dashboard :: makeButton(r=${r})";
    }

    @DeleteMapping("/{id}") //케이크 예약(id) 삭제 DB 업데이트
    public String delete(ReservationPageReq pageRequest, @PathVariable("id") Long id, Model model) {
        reservationService.delete(id);
        model.addAttribute("reservations", reservationService.findAll(pageRequest));
        return "cake/reservation/reservation-dashboard :: list"; // 리스트 fragment만 반환
    }

    @GetMapping("/on-site") // 현장 판매
    public String onSite(Model model) {
        List<Cake> cakes = reservationService.findAllCakeFlavor();
        model.addAttribute("cakes", cakes);
        model.addAttribute("reserve", new Reservation());
        return "cake/reservation/on-site";
    }

    @GetMapping("/simple-reservation") // 간단예약
    public String simpleReservation(Model model) {
        List<Cake> cakes = reservationService.findAllCakeFlavor();
        model.addAttribute("cakes", cakes);
        model.addAttribute("reserve", new Reservation());
        return "cake/reservation/simple-reservation";
    }

    @PostMapping("/simple-reservation") // 간단예약
    public String simpleReservationInsert(@RequestParam("cakeId") Long cakeId,
                                          @RequestParam("cakeSize") Integer cakeSize,
                                          @RequestParam("pickupTime") LocalTime pickupTime,
                                                      @RequestParam("contactSuffix") String contact,
                                          @RequestParam("paid") Boolean paid,
                                          @RequestParam(value = "sameDay", defaultValue = "false") boolean sameDay,
                                          @RequestParam(value = "note", required=false) String note) {

        Reservation reservation = new Reservation();
        reservation.setCakeId(cakeId);
        reservation.setCakeSize(cakeSize);
        reservation.setResTime(pickupTime);
        reservation.setPaid(paid);
        reservation.setNote(note);

        reservation.setResDate(LocalDate.now());
        if(sameDay) {
            reservation.setContact("당일-0000-" + contact);
        } else {
            reservation.setContact("010-0000-" + contact);
        }


        create(reservation);

        return "redirect:/reservations";
    }

    @GetMapping("production-status")
    public String productionStatus(Model model) {
        LocalDate today = LocalDate.now(ZoneId.of("Asia/Seoul"));
        List<Cake> flavors = cakeService.findFlavorsForDashboard();
        ProductionStatus status = dashboardProductionStatus(today,
                reservationService.findTodayOrderByPickUpTime(today), model);

        try {
            model.addAttribute("cakeSizes", List.of(1, 2));
            model.addAttribute("flavors", flavors);
            model.addAttribute("status", status);

        } catch (Exception e) {
            log.error("모델에 데이터 추가 중 오류 발생(error)", e);
            throw e; // 오류 재발생
        }
        return "cake/production/fragments/production-status :: productionStatus";
    }

    private ProductionStatus dashboardProductionStatus(LocalDate today, List<Reservation> reservations, Model model) {
        // 현재 재고(cake_stocks)와 오늘 예약 기준으로 집계한다. 제작 누적(produced)만 기존 기준을 유지한다.
        ProductionStatus legacy = cakeMovementService.getProductionStatus(today);
        Map<Integer, Map<Long, Integer>> demand = new LinkedHashMap<>(legacy.getDemand());
        Map<Integer, Map<Long, Integer>> pickupReady = new LinkedHashMap<>(legacy.getPickupReady());
        Map<Integer, Map<Long, Integer>> toMake = new LinkedHashMap<>(legacy.getToMake());
        Map<Integer, Map<Long, Integer>> extra = new LinkedHashMap<>(legacy.getExtraStock());
        for (int size : List.of(1, 2)) {
            demand.put(size, new LinkedHashMap<>());
            pickupReady.put(size, new LinkedHashMap<>());
            toMake.put(size, new LinkedHashMap<>());
            extra.put(size, new LinkedHashMap<>());
        }
        for (Reservation reservation : reservations) {
            Map<Long, Integer> sizeDemand = demand.get(reservation.getCakeSize());
            if (sizeDemand != null && isProductionSize(reservation.getCakeSize())
                    && ("RESERVED".equals(reservation.getStatus()) || "PICKED_UP".equals(reservation.getStatus()))) {
                sizeDemand.merge(reservation.getCakeId(), 1, Integer::sum);
            }
        }
        List<CakeProductionNeedDto> needs = cakeProductionService.findTodayProductionNeeds();
        addProductionReadyIds(model, reservations, needs);
        for (CakeProductionNeedDto need : needs) {
            if (!isProductionSize(need.getCakeSize())) continue;
            int size = need.getCakeSize();
            pickupReady.get(size).put(need.getCakeId(), Math.min(need.getReservationQuantity(), need.getStockQuantity()));
            toMake.get(size).put(need.getCakeId(), need.getRequiredQuantity());
            extra.get(size).put(need.getCakeId(), Math.max(need.getStockQuantity() - need.getReservationQuantity(), 0));
        }
        return new ProductionStatus(demand, legacy.getProduced(), pickupReady, toMake, extra);
    }

    private void addTodayProductionReadyIds(Model model) {
        LocalDate today = LocalDate.now(ZoneId.of("Asia/Seoul"));
        addProductionReadyIds(model, reservationService.findTodayOrderByPickUpTime(today),
                cakeProductionService.findTodayProductionNeeds());
    }

    private void addProductionReadyIds(Model model, List<Reservation> todayReservations,
                                       List<CakeProductionNeedDto> needs) {
        // 호수+맛별 재고를 픽업 시간이 빠른 예약부터 배분한다. (제작관리 페이지와 동일 기준)
        Map<String, Integer> remaining = new LinkedHashMap<>();
        for (CakeProductionNeedDto need : needs) {
            remaining.put(stockKey(need.getCakeSize(), need.getCakeId()), need.getStockQuantity());
        }
        List<Long> readyIds = new ArrayList<>();
        todayReservations.stream()
                .filter(r -> "RESERVED".equals(r.getStatus()))
                .sorted(java.util.Comparator.comparing(Reservation::getResTime).thenComparing(Reservation::getId))
                .forEach(r -> {
                    String key = stockKey(r.getCakeSize(), r.getCakeId());
                    int quantity = remaining.getOrDefault(key, 0);
                    if (quantity > 0) {
                        readyIds.add(r.getId());
                        remaining.put(key, quantity - 1);
                    }
                });
        model.addAttribute("productionReadyIds", readyIds);
    }

    private boolean isProductionSize(Integer cakeSize) {
        return Integer.valueOf(1).equals(cakeSize) || Integer.valueOf(2).equals(cakeSize);
    }

    private String stockKey(Integer cakeSize, Long cakeId) {
        return cakeSize + ":" + cakeId;
    }

    @GetMapping("/photo")
    public String photoReservationPage(Model model) {
        model.addAttribute("cakes", cakeService.findAllIdFlavor());
        // 행 추가 시 호수 기본값
        model.addAttribute("defaultCakeSize", GeminiService.DEFAULT_CAKE_SIZE);
        return "cake/reservation/photo-reservation";
    }

    @PostMapping("/photo/save")
    @ResponseBody
    public ResponseEntity<String> savePhotoReservations(@RequestBody List<Reservation> reservations) {

        System.out.println("예약 건수: " + reservations.size());
        reservationService.createPhotoReservations(reservations);

        return ResponseEntity.ok(reservations.size() + "건 저장 완료");
    }
}
