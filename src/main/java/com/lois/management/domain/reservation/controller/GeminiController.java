package com.lois.management.domain.reservation.controller;

import com.lois.management.domain.reservation.dto.GeminiReservationResponse;
import com.lois.management.domain.reservation.service.GeminiService;
import lombok.RequiredArgsConstructor;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;

@RestController // HTTP 요청을 받고 반환값을 응답 본문으로 전달
@RequestMapping("/gemini")
@RequiredArgsConstructor
public class GeminiController {

    private final GeminiService geminiService;

    // consumes = 소비하다, 소모하다
    // Spring에서는 요청으로 받는 데이터의 형식(Content-Type)을 지정한다는 의미
    // consumes → 요청 데이터 형식
    // produces → 응답 데이터 형식
    @PostMapping(value = "/extract", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public GeminiReservationResponse extract(@RequestParam("image") MultipartFile image) throws IOException {

        return geminiService.extractReservations(image);
    }
}

