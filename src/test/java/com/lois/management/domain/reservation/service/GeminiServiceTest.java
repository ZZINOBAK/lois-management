package com.lois.management.domain.reservation.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.lois.management.domain.cake.Cake;
import com.lois.management.domain.cake.service.CakeService;
import com.lois.management.domain.reservation.dto.GeminiReservation;
import org.junit.jupiter.api.Test;
import org.springframework.web.client.RestClient;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.mockito.Mockito.mock;

class GeminiServiceTest {

    // assignCakeIds는 Gemini 호출·DB 조회를 하지 않으므로 의존성은 형식상으로만 채움
    private final GeminiService geminiService = new GeminiService(
            RestClient.builder(), new ObjectMapper(), "test-key", mock(CakeService.class));

    @Test
    void assignsCakeIdWhenFlavorMatchesExactly() {
        GeminiReservation reservation = reservation("가나슈");

        geminiService.assignCakeIds(List.of(reservation), List.of(cake(1L, "티라미수"), cake(2L, "가나슈")));

        assertEquals(2L, reservation.getCakeId());
    }

    @Test
    void assignsCakeIdWhenFlavorDiffersOnlyInSpaces() {
        GeminiReservation reservation = reservation("얼그레이 무화과");

        geminiService.assignCakeIds(List.of(reservation), List.of(cake(3L, "얼그레이무화과")));

        assertEquals(3L, reservation.getCakeId());
    }

    @Test
    void leavesCakeIdNullWhenNoFlavorMatches() {
        GeminiReservation reservation = reservation("티라미슈");

        geminiService.assignCakeIds(List.of(reservation), List.of(cake(1L, "티라미수")));

        assertNull(reservation.getCakeId());
    }

    @Test
    void leavesCakeIdNullWhenFlavorMatchesMultipleCakes() {
        GeminiReservation reservation = reservation("가나슈");

        geminiService.assignCakeIds(List.of(reservation), List.of(cake(1L, "가나슈"), cake(2L, "가나슈")));

        assertNull(reservation.getCakeId());
    }

    @Test
    void leavesCakeIdNullWhenFlavorIsNull() {
        GeminiReservation reservation = reservation(null);

        geminiService.assignCakeIds(List.of(reservation), List.of(cake(1L, "가나슈")));

        assertNull(reservation.getCakeId());
    }

    private GeminiReservation reservation(String cakeFlavor) {
        GeminiReservation reservation = new GeminiReservation();
        reservation.setCakeFlavor(cakeFlavor);
        return reservation;
    }

    private Cake cake(Long id, String flavor) {
        Cake cake = new Cake();
        cake.setId(id);
        cake.setFlavor(flavor);
        return cake;
    }
}
