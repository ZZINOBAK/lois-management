package com.lois.management.domain.reservation.controller;

import com.lois.management.domain.cake.Cake;
import com.lois.management.domain.cake.dto.CakeProductionNeedDto;
import com.lois.management.domain.cake.service.CakeMovementService;
import com.lois.management.domain.cake.service.CakeProductionService;
import com.lois.management.domain.cake.service.CakeService;
import com.lois.management.domain.ipaccess.filter.IpWhitelistFilter;
import com.lois.management.domain.reservation.Reservation;
import com.lois.management.domain.reservation.dto.ProductionStatus;
import com.lois.management.domain.reservation.dto.ReservationPageReq;
import com.lois.management.domain.reservation.service.ReservationService;
import com.lois.management.global.auth.EmployeeUserDetailsService;
import com.lois.management.global.auth.JwtAuthenticationFilter;
import com.lois.management.global.auth.LoginSuccessHandler;
import com.lois.management.global.auth.SecurityConfig;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletRequest;
import jakarta.servlet.ServletResponse;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Disabled;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneId;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.hamcrest.Matchers.hasSize;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.*;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@WebMvcTest(ReservationViewController.class)
@Import(SecurityConfig.class)
class ReservationViewControllerTest {
    @Autowired MockMvc mockMvc;
    @MockitoBean ReservationService reservationService;
    @MockitoBean CakeMovementService cakeMovementService;
    @MockitoBean CakeService cakeService;
    @MockitoBean
    CakeProductionService cakeProductionService;
    @MockitoBean
    EmployeeUserDetailsService employeeUserDetailsService;
    @MockitoBean
    LoginSuccessHandler loginSuccessHandler;
    @MockitoBean
    JwtAuthenticationFilter jwtFilter;
    @MockitoBean IpWhitelistFilter ipFilter;

    @BeforeEach
    void passInfrastructureFilters() throws Exception {
        when(cakeMovementService.getProductionStatus(any())).thenReturn(new ProductionStatus(
                java.util.Map.of(), java.util.Map.of(), java.util.Map.of(), java.util.Map.of(), java.util.Map.of()));
        doAnswer(invocation -> {
            invocation.getArgument(2, FilterChain.class).doFilter(
                    invocation.getArgument(0, ServletRequest.class),
                    invocation.getArgument(1, ServletResponse.class));
            return null;
        }).when(ipFilter).doFilter(any(), any(), any());
        doAnswer(invocation -> {
            invocation.getArgument(2, FilterChain.class).doFilter(
                    invocation.getArgument(0, ServletRequest.class),
                    invocation.getArgument(1, ServletResponse.class));
            return null;
        }).when(jwtFilter).doFilter(any(), any(), any());
    }

    @ParameterizedTest
    @ValueSource(strings = {"RESERVED", "PICKED_UP"})
    void reservationRowShowsFlavorWithoutProductionAction(String state) throws Exception {
        Reservation reservation = new Reservation();
        reservation.setId(7L);
        reservation.setCakeFlavor("가나슈");
        reservation.setStatus(state);
        reservation.setCakeSize(2);
        reservation.setResDate(java.time.LocalDate.now());
        reservation.setResTime(java.time.LocalTime.of(13, 0));
        reservation.setContact("010-1234-0056");
        reservation.setContactSuffix("0056");
        reservation.setPaid(true);
        when(reservationService.findByContactSuffix("0056")).thenReturn(List.of(reservation));
        String html = mockMvc.perform(get("/reservations/search").param("contactSuffix", "0056")
                .with(user("staff").roles("STAFF"))).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString(java.nio.charset.StandardCharsets.UTF_8);
        org.assertj.core.api.Assertions.assertThat(html).contains("reservation-flavor ellipsis", "가나슈", "/api/reservations/pickup/7", "/api/reservations/pickup-cancel/7", state.equals("PICKED_UP") ? "픽업 완료" : "제작 필요")
                .doesNotContain("pickup-toggle", "픽업 불가", "produce-toggle", "make-toggle", "flavor-btn", "케이크를 만들었나요?");
    }

    @Test
    void onSitePageTargetsNewSaleApiWithCsrf() throws Exception {
        Cake cake = new Cake();
        cake.setId(1L);
        cake.setFlavor("가나슈");
        when(reservationService.findAllCakeFlavor()).thenReturn(List.of(cake));
        String html = mockMvc.perform(get("/reservations/on-site").with(user("staff").roles("STAFF")).with(csrf()))
                .andExpect(status().isOk()).andExpect(view().name("cake/reservation/on-site"))
                .andReturn().getResponse().getContentAsString(java.nio.charset.StandardCharsets.UTF_8);
        org.assertj.core.api.Assertions.assertThat(html).contains("action=\"/cake-stocks/on-site-sales\"",
                "name=\"cake_id\"", "name=\"cake_size\"", "/js/auth/auth-common.js",
                "/js/cake/on-site-sale.js", "name=\"_csrf\"", "data-sale-feedback")
                .doesNotContain("/cake-movements/on-site", "name=\"note\"");
        java.nio.file.Path preview = java.nio.file.Path.of("build/reports/on-site-sale-preview.html");
        java.nio.file.Files.createDirectories(preview.getParent());
        java.nio.file.Files.writeString(preview, html);
    }

    @Disabled("Security/CSRF/Thymeleaf 적용 후 테스트 환경 재정비 필요")
    @Test
    void 대시보드_조회시_예약목록과_뷰를_반환한다() throws Exception {
        // given
        Reservation r = new Reservation();
        r.setId(1L);
        ReservationPageReq reservationPageReq = new ReservationPageReq();

        given(reservationService.findAll(reservationPageReq))
                .willReturn(List.of(r));

        // when & then
        mockMvc.perform(get("/reservations"))
                .andExpect(status().isOk())
                .andExpect(view().name("reservation/dashboard"))
                .andExpect(model().attributeExists("reservations"))
                .andExpect(model().attribute("reservations", hasSize(1)));

        verify(reservationService).findAll(reservationPageReq);
    }
    @Test
    void dashboardRendersCancelChoicesAndPictures() throws Exception {
        mockMvc.perform(get("/reservations").with(user("staff").roles("STAFF")))
                .andExpect(status().isOk())
                .andExpect(content().string(org.hamcrest.Matchers.allOf(
                        org.hamcrest.Matchers.containsString("아직 픽업 전이에요"),
                        org.hamcrest.Matchers.containsString("케이크를 돌려받았어요"),
                        org.hamcrest.Matchers.containsString("data-cancel-reason=\"MISTAKE\""),
                        org.hamcrest.Matchers.containsString("data-cancel-reason=\"RETURNED\""),
                        org.hamcrest.Matchers.containsString("<svg"))));
    }
    @ParameterizedTest
    @org.junit.jupiter.params.provider.CsvSource({
        "/reservations,0,0,1,0", "/reservations,1,1,0,0", "/reservations,2,1,0,1",
        "/reservations/production-status,0,0,1,0", "/reservations/production-status,2,1,0,1"
    })
    void sizeTwoUsesStockWhileSizeOneAndProducedStayLegacy(String uri, int stock, int ready, int required, int extra) throws Exception {
        var old = java.util.Map.of(1, java.util.Map.of(3L, 9), 2, java.util.Map.of(3L, 99));
        var produced = java.util.Map.of(1, java.util.Map.of(3L, 4), 2, java.util.Map.of(3L, 7));
        when(cakeMovementService.getProductionStatus(any())).thenReturn(new ProductionStatus(old, produced, old, old, old));
        Reservation reserved = new Reservation(); reserved.setCakeId(3L); reserved.setCakeSize(2); reserved.setStatus("RESERVED");
        reserved.setId(1L); reserved.setResDate(java.time.LocalDate.now()); reserved.setResTime(java.time.LocalTime.NOON);
        Reservation picked = new Reservation(); picked.setCakeId(3L); picked.setCakeSize(2); picked.setStatus("PICKED_UP");
        picked.setId(2L); picked.setResDate(java.time.LocalDate.now()); picked.setResTime(java.time.LocalTime.NOON);
        Reservation cancelled = new Reservation(); cancelled.setCakeId(3L); cancelled.setCakeSize(2); cancelled.setStatus("CANCELLED");
        cancelled.setId(3L); cancelled.setResDate(java.time.LocalDate.now()); cancelled.setResTime(java.time.LocalTime.NOON);
        when(reservationService.findTodayOrderByPickUpTime(any())).thenReturn(List.of(reserved, picked, cancelled));
        var need = new CakeProductionNeedDto();
        need.setCakeId(3L); need.setCakeSize(2); need.setReservationQuantity(1); need.setStockQuantity(stock); need.setRequiredQuantity(required);
        when(cakeProductionService.findTodayProductionNeeds()).thenReturn(List.of(need));
        var result = mockMvc.perform(get(uri).with(user("staff").roles("STAFF"))).andExpect(status().isOk()).andReturn();
        var actual = (ProductionStatus) result.getModelAndView().getModel().get("status");
        org.assertj.core.api.Assertions.assertThat(actual.getDemand().get(2)).containsEntry(3L, 2);
        org.assertj.core.api.Assertions.assertThat(actual.getPickupReady().get(2)).containsEntry(3L, ready);
        org.assertj.core.api.Assertions.assertThat(actual.getToMake().get(2)).containsEntry(3L, required);
        org.assertj.core.api.Assertions.assertThat(actual.getExtraStock().get(2)).containsEntry(3L, extra);
        org.assertj.core.api.Assertions.assertThat(actual.getDemand().get(1)).isEqualTo(old.get(1));
        org.assertj.core.api.Assertions.assertThat(actual.getPickupReady().get(1)).isEqualTo(old.get(1));
        org.assertj.core.api.Assertions.assertThat(actual.getToMake().get(1)).isEqualTo(old.get(1));
        org.assertj.core.api.Assertions.assertThat(actual.getExtraStock().get(1)).isEqualTo(old.get(1));
        org.assertj.core.api.Assertions.assertThat(actual.getProduced()).isEqualTo(produced);
    }

    @Test
    void searchingLateReservationDoesNotReallocateEarlierReservationsStock() throws Exception {
        var early = new Reservation(); early.setId(1L); early.setCakeId(3L); early.setCakeSize(2);
        early.setStatus("RESERVED"); early.setResTime(java.time.LocalTime.of(11, 29));
        var late = new Reservation(); late.setId(2L); late.setCakeId(3L); late.setCakeSize(2);
        late.setStatus("RESERVED"); late.setResTime(java.time.LocalTime.of(14, 53)); late.setResDate(java.time.LocalDate.now());
        when(reservationService.findTodayOrderByPickUpTime(any())).thenReturn(List.of(late, early));
        when(reservationService.findByContactSuffix("0056")).thenReturn(List.of(late));
        var need = new CakeProductionNeedDto();
        need.setCakeId(3L); need.setCakeSize(2); need.setStockQuantity(1);
        when(cakeProductionService.findTodayProductionNeeds()).thenReturn(List.of(need));
        var result = mockMvc.perform(get("/reservations/search").param("contactSuffix", "0056").with(user("staff").roles("STAFF")))
                .andExpect(status().isOk()).andReturn();
        org.assertj.core.api.Assertions.assertThat(result.getModelAndView().getModel().get("productionReadyIds")).isEqualTo(List.of(1L));
        org.assertj.core.api.Assertions.assertThat(result.getResponse().getContentAsString(java.nio.charset.StandardCharsets.UTF_8))
                .contains("제작 필요").doesNotContain("제작 완료");
    }

    @Test
    void searchDisplaysStockAllocatedReservationAsProductionComplete() throws Exception {
        var row = new Reservation(); row.setId(1L); row.setCakeId(3L); row.setCakeSize(2); row.setStatus("RESERVED");
        row.setResTime(java.time.LocalTime.NOON); row.setResDate(java.time.LocalDate.now());
        when(reservationService.findTodayOrderByPickUpTime(any())).thenReturn(List.of(row));
        when(reservationService.findByContactSuffix("0056")).thenReturn(List.of(row));
        var need = new CakeProductionNeedDto();
        need.setCakeId(3L); need.setCakeSize(2); need.setStockQuantity(1);
        when(cakeProductionService.findTodayProductionNeeds()).thenReturn(List.of(need));
        mockMvc.perform(get("/reservations/search").param("contactSuffix", "0056").with(user("staff").roles("STAFF")))
                .andExpect(status().isOk()).andExpect(content().string(org.hamcrest.Matchers.allOf(org.hamcrest.Matchers.containsString("제작 완료"), org.hamcrest.Matchers.containsString("production-ready-btn"))));
    }

    @Test
    void 대시보드_조회시_제작현황_패널이_왼쪽_칸에_펼쳐진_채로_렌더링된다() throws Exception {
        // given
        var request = get("/reservations").with(user("staff").roles("STAFF"));

        // when
        var result = mockMvc.perform(request).andExpect(status().isOk()).andReturn();

        // then
        String html = result.getResponse().getContentAsString(java.nio.charset.StandardCharsets.UTF_8);
        org.assertj.core.api.Assertions.assertThat(html).contains(
                "/js/auth/auth-common.js", "/js/cake/reservation/reservation-stock-panel.js",
                "data-needs-url=\"/cake-production/production-needs\"",
                "data-produce-url=\"/cake-stocks/produce\"", "data-cancel-url=\"/cake-stocks/produce-cancel\"");
        org.assertj.core.api.Assertions.assertThat(html.split("/js/cake/reservation/reservation-stock-panel.js", -1)).hasSize(2);
        // 위쪽 제작현황 버튼은 없다.
        org.assertj.core.api.Assertions.assertThat(html).doesNotContain("data-stock-panel-toggle");
        // 패널은 왼쪽 칸 안, 생산 계획 카드 위에 있다.
        int layout = html.indexOf("<div class=\"reservation-dashboard-production\"");
        int panel = html.indexOf("<section id=\"reservation-stock-panel\"");
        int planCard = html.indexOf("hx-get=\"/reservations/production-status\"");
        org.assertj.core.api.Assertions.assertThat(layout).isNotNegative().isLessThan(panel);
        org.assertj.core.api.Assertions.assertThat(panel).isLessThan(planCard);
        // 패널은 처음부터 펼쳐져 있다.
        String panelTag = html.substring(panel, html.indexOf(">", panel));
        org.assertj.core.api.Assertions.assertThat(panelTag).doesNotContain("hidden");
        org.assertj.core.api.Assertions.assertThat(html.substring(panel, planCard)).contains("제작현황", "2호");
        // 서버 렌더링에서는 기존 왼쪽 카드에 필요한 한 번의 조회만 수행한다.
        verify(cakeProductionService, times(1)).findTodayProductionNeeds();
    }

    @Test
    void 크리스마스_화면은_예약과_대기를_나눠_조회한다() throws Exception {
        // given
        LocalDate christmasEve = LocalDate.of(christmasYear(), 12, 24);
        when(reservationService.countChristmasByDateAndHour()).thenReturn(christmasCounts());
        when(reservationService.selectChristmasDate(christmasEve)).thenReturn(christmasEve);
        when(reservationService.findChristmasList(christmasEve, false, false))
                .thenReturn(List.of(christmasReservation(1L, "RESERVED")));
        when(reservationService.findChristmasList(christmasEve, true, false))
                .thenReturn(List.of(christmasReservation(2L, "WAITING")));

        // when
        mockMvc.perform(get("/reservations/christmas").param("date", christmasEve.toString())
                        .with(user("admin").roles("ADMIN")))
                .andExpect(status().isOk());

        // then
        verify(reservationService).findChristmasList(christmasEve, false, false);
        verify(reservationService).findChristmasList(christmasEve, true, false);
    }

    @Test
    void 크리스마스_화면은_예약만_픽업순이면_대기는_등록순으로_조회한다() throws Exception {
        // given
        LocalDate christmasEve = LocalDate.of(christmasYear(), 12, 24);
        when(reservationService.countChristmasByDateAndHour()).thenReturn(christmasCounts());
        when(reservationService.selectChristmasDate(christmasEve)).thenReturn(christmasEve);

        // when
        mockMvc.perform(get("/reservations/christmas").param("date", christmasEve.toString())
                        .param("reservedSort", "pickup")
                        .with(user("admin").roles("ADMIN")))
                .andExpect(status().isOk());

        // then
        verify(reservationService).findChristmasList(christmasEve, false, true);
        verify(reservationService).findChristmasList(christmasEve, true, false);
    }

    @Test
    void 크리스마스_수정창은_예약을_조회해_보여준다() throws Exception {
        // given
        when(reservationService.findById(1L)).thenReturn(christmasReservation(1L, "RESERVED"));

        // when
        mockMvc.perform(get("/reservations/1/christmas-edit").with(user("admin").roles("ADMIN")))
                .andExpect(status().isOk());

        // then
        verify(reservationService).findById(1L);
    }

    @Test
    void 크리스마스_수정은_정보와_상태를_저장하고_같은_날짜로_돌아온다() throws Exception {
        // given
        LocalDate christmasEve = LocalDate.of(christmasYear(), 12, 24);
        when(reservationService.countChristmasByDateAndHour()).thenReturn(christmasCounts());
        when(reservationService.selectChristmasDate(christmasEve)).thenReturn(christmasEve);

        // when
        mockMvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch("/reservations/1/christmas")
                        .param("resDate", christmasEve.toString()).param("resTime", "11:30")
                        .param("cakeSize", "2").param("contact", "010-1234-5678")
                        .param("paid", "true").param("note", "").param("status", "PICKED_UP")
                        .param("date", christmasEve.toString())
                        .with(user("admin").roles("ADMIN")).with(csrf()))
                .andExpect(status().isOk());

        // then
        verify(reservationService).updateChristmas(eq(1L), any(Reservation.class), eq("PICKED_UP"));
        verify(reservationService).findChristmasList(christmasEve, false, false);
    }

    @Test
    void 크리스마스_수정이_실패하면_사유를_헤더로_보낸다() throws Exception {
        // given
        LocalDate christmasEve = LocalDate.of(christmasYear(), 12, 24);
        doThrow(new org.springframework.web.server.ResponseStatusException(
                org.springframework.http.HttpStatus.CONFLICT, "FULL"))
                .when(reservationService).updateChristmas(eq(1L), any(Reservation.class), eq("RESERVED"));

        // when & then
        mockMvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch("/reservations/1/christmas")
                        .param("resDate", christmasEve.toString()).param("resTime", "14:00")
                        .param("cakeSize", "2").param("paid", "false").param("status", "RESERVED")
                        .param("date", christmasEve.toString())
                        .with(user("admin").roles("ADMIN")).with(csrf()))
                .andExpect(status().isConflict())
                .andExpect(header().string("X-Christmas-Error", "FULL"));
    }

    @Test
    void 크리스마스_삭제는_삭제하고_같은_날짜로_돌아온다() throws Exception {
        // given
        LocalDate christmasEve = LocalDate.of(christmasYear(), 12, 24);
        when(reservationService.countChristmasByDateAndHour()).thenReturn(christmasCounts());
        when(reservationService.selectChristmasDate(christmasEve)).thenReturn(christmasEve);

        // when
        mockMvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete("/reservations/1/christmas")
                        .param("date", christmasEve.toString())
                        .with(user("admin").roles("ADMIN")).with(csrf()))
                .andExpect(status().isOk());

        // then
        verify(reservationService).deleteChristmas(1L);
        verify(reservationService).findChristmasList(christmasEve, false, false);
    }

    @Test
    void 크리스마스_추가창은_탭_날짜와_맛_목록을_담는다() throws Exception {
        // given
        LocalDate christmasEve = LocalDate.of(christmasYear(), 12, 24);
        when(reservationService.selectChristmasDate(christmasEve)).thenReturn(christmasEve);

        // when
        mockMvc.perform(get("/reservations/christmas-new").param("date", christmasEve.toString())
                        .with(user("admin").roles("ADMIN")))
                .andExpect(status().isOk());

        // then
        verify(reservationService).findAllCakeFlavor();
    }

    @Test
    void 크리스마스_추가는_입력값을_서비스에_넘기고_같은_날짜로_돌아온다() throws Exception {
        // given
        LocalDate christmasEve = LocalDate.of(christmasYear(), 12, 24);
        when(reservationService.countChristmasByDateAndHour()).thenReturn(christmasCounts());
        when(reservationService.selectChristmasDate(christmasEve)).thenReturn(christmasEve);

        // when
        mockMvc.perform(christmasCreateRequest(christmasEve))
                .andExpect(status().isOk());

        // then
        org.mockito.ArgumentCaptor<Reservation> saved = org.mockito.ArgumentCaptor.forClass(Reservation.class);
        verify(reservationService).createChristmas(saved.capture(), eq(false));
        org.assertj.core.api.Assertions.assertThat(saved.getValue())
                .extracting(Reservation::getContact, Reservation::getCakeSize, Reservation::getResDate)
                .containsExactly("010-1234-5678", 1, christmasEve);
        verify(reservationService).findChristmasList(christmasEve, false, false);
    }

    @Test
    void 크리스마스_추가가_실패하면_사유를_헤더로_보낸다() throws Exception {
        // given
        LocalDate christmasEve = LocalDate.of(christmasYear(), 12, 24);
        doThrow(new org.springframework.web.server.ResponseStatusException(
                org.springframework.http.HttpStatus.CONFLICT, "DUPLICATE"))
                .when(reservationService).createChristmas(any(Reservation.class), anyBoolean());

        // when & then
        mockMvc.perform(christmasCreateRequest(christmasEve))
                .andExpect(status().isConflict())
                .andExpect(header().string("X-Christmas-Error", "DUPLICATE"));
    }

    @Test
    void 크리스마스_대기추가창은_대기여부를_화면에_넘긴다() throws Exception {
        // given
        LocalDate christmasEve = LocalDate.of(christmasYear(), 12, 24);
        when(reservationService.selectChristmasDate(christmasEve)).thenReturn(christmasEve);

        // when & then
        mockMvc.perform(get("/reservations/christmas-new").param("date", christmasEve.toString()).param("waiting", "true")
                        .with(user("admin").roles("ADMIN")))
                .andExpect(status().isOk())
                .andExpect(model().attribute("waiting", true));
    }

    @Test
    void 크리스마스_대기추가는_대기여부를_서비스에_넘기고_같은_날짜로_돌아온다() throws Exception {
        // given
        LocalDate christmasEve = LocalDate.of(christmasYear(), 12, 24);
        when(reservationService.countChristmasByDateAndHour()).thenReturn(christmasCounts());
        when(reservationService.selectChristmasDate(christmasEve)).thenReturn(christmasEve);

        // when
        mockMvc.perform(christmasCreateRequest(christmasEve).param("waiting", "true"))
                .andExpect(status().isOk());

        // then
        verify(reservationService).createChristmas(any(Reservation.class), eq(true));
        verify(reservationService).findChristmasList(christmasEve, true, false);
    }

    @Test
    void 대시보드에_크리스마스_탭이_있다() throws Exception {
        // when
        String html = mockMvc.perform(get("/reservations").with(user("admin").roles("ADMIN")))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString(java.nio.charset.StandardCharsets.UTF_8);

        // then
        org.assertj.core.api.Assertions.assertThat(html)
                .contains("data-range=\"christmas\"", "hx-get=\"/reservations/christmas\"", "크리스마스");
    }

    private org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder christmasCreateRequest(LocalDate date) {
        return org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post("/reservations/christmas")
                .param("cakeId", "3").param("cakeSize", "1")
                .param("resDate", date.toString()).param("resTime", "11:00")
                .param("contact", "010-1234-5678")
                .param("paid", "false").param("note", "")
                .param("date", date.toString())
                .with(user("admin").roles("ADMIN")).with(csrf());
    }

    private int christmasYear() {
        return LocalDate.now(ZoneId.of("Asia/Seoul")).getYear();
    }

    // 서비스가 돌려주는 형태: 3일 × 9~19시, 24일 11시에 1건
    private Map<LocalDate, Map<Integer, Integer>> christmasCounts() {
        Map<LocalDate, Map<Integer, Integer>> counts = new LinkedHashMap<>();
        for (int day = 23; day <= 25; day++) {
            Map<Integer, Integer> hourlyCounts = new LinkedHashMap<>();
            for (int hour = 9; hour <= 19; hour++) {
                hourlyCounts.put(hour, 0);
            }
            counts.put(LocalDate.of(christmasYear(), 12, day), hourlyCounts);
        }
        counts.get(LocalDate.of(christmasYear(), 12, 24)).put(11, 1);
        return counts;
    }

    private Reservation christmasReservation(Long id, String status) {
        Reservation reservation = new Reservation();
        reservation.setId(id);
        reservation.setStatus(status);
        reservation.setCakeFlavor("가나슈");
        reservation.setCakeSize(1);
        reservation.setResDate(LocalDate.of(christmasYear(), 12, 24));
        reservation.setResTime(LocalTime.of(11, 30));
        reservation.setContact("010-1111-7999");
        reservation.setPaid(false);
        return reservation;
    }

}
