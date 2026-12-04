package com.lois.management.domain.reservation.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.lois.management.domain.reservation.dto.GeminiReservationResponse;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

public class GeminiDtoTest {
    @Test
    void jsonToDto() throws Exception {
        String json = """
                {
                  "reservations": [
                    {
                      "month": 10,
                      "day": 19,
                      "resTime": "2시",
                      "cakeFlavor": "가나슈",
                      "cakeSize": 2,
                      "contact": "1234-5678",
                      "note": null,
                      "isPaid": false
                    }
                  ]
                }
                """;

        ObjectMapper objectMapper = new ObjectMapper();

        GeminiReservationResponse result =
                objectMapper.readValue(json, GeminiReservationResponse.class);

        assertEquals(1, result.getReservations().size());
        assertEquals("가나슈", result.getReservations().get(0).getCakeFlavor());
        assertEquals(false, result.getReservations().get(0).getIsPaid());
    }

    @Test
    void geminiResponseToDto() throws Exception {

        // Gemini API가 반환하는 전체 응답을 가짜 데이터로 구성
        String geminiResponse = """
            {
              "candidates": [
                {
                  "content": {
                    "parts": [
                      {
                        "text": "{\\"reservations\\":[{\\"month\\":10,\\"day\\":19,\\"resTime\\":\\"2시\\",\\"cakeFlavor\\":\\"가나슈\\",\\"cakeSize\\":2,\\"contact\\":\\"1234-5678\\",\\"note\\":null,\\"isPaid\\":false}]}"
                      }
                    ]
                  }
                }
              ]
            }
            """;

        ObjectMapper objectMapper = new ObjectMapper();

        // 1. Gemini 전체 응답을 JSON 객체로 변환
        JsonNode root = objectMapper.readTree(geminiResponse);

        // 2. 실제 예약 JSON 문자열 추출
        String reservationJson = root.path("candidates")
                .path(0)
                .path("content")
                .path("parts")
                .path(0)
                .path("text")
                .asText();

        // 3. 예약 JSON을 DTO로 변환
        GeminiReservationResponse result =
                objectMapper.readValue(reservationJson, GeminiReservationResponse.class);

        // 4. 변환 결과 검증
        assertEquals(1, result.getReservations().size());
        assertEquals(10, result.getReservations().get(0).getMonth());
        assertEquals("가나슈", result.getReservations().get(0).getCakeFlavor());
        assertEquals(false, result.getReservations().get(0).getIsPaid());
    }
}
