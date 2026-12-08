package com.lois.management.domain.cake.controller;

import com.lois.management.domain.cake.service.CakeStockService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

@Slf4j
@RestController
@RequestMapping("/cake-stocks")
@RequiredArgsConstructor
public class CakeStockController {
    private final CakeStockService cakeStockService;

    @PostMapping("/produce") // 제작 완료
    public ResponseEntity<Void> produce(@RequestParam("cake_id") Long cakeId,
                                        @RequestParam("cake_size") Integer cakeSize) {
        if (cakeId <= 0 || (cakeSize != 1 && cakeSize != 2)) {
            //유효성 검사 실패
            log.info("업무=제작완료 경로=web 결과=거절 사유=잘못된 케이크·호수 cake_id={} cake_size={}", cakeId, cakeSize);
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid cake ID or size");
        }
        cakeStockService.produce(cakeId, cakeSize);
        return ResponseEntity.noContent().build();
    }

    @PostMapping("/produce-cancel") // 제작 취소
    public ResponseEntity<Void> cancelProduction(@RequestParam("cake_id") Long cakeId,
                                                 @RequestParam("cake_size") Integer cakeSize) {
        if (cakeId <= 0 || (cakeSize != 1 && cakeSize != 2)) {
            //유효성 검사 실패
            log.info("업무=제작취소 경로=web 결과=거절 사유=잘못된 케이크·호수 cake_id={} cake_size={}", cakeId, cakeSize);
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid cake ID or size");
        }

        if (!cakeStockService.cancelProduction(cakeId, cakeSize)) {
            // 재고 없음: 스톡 감소 불가
            throw new ResponseStatusException(HttpStatus.CONFLICT, "재고가 없어 제작을 취소할 수 없습니다.");
        }
        return ResponseEntity.noContent().build();
    }

    @PostMapping("/on-site-sales") // 현장 판매
    public ResponseEntity<Void> sellOnSite(@RequestParam("cake_id") Long cakeId,
                                           @RequestParam("cake_size") Integer cakeSize) {
        if (cakeId <= 0 || (cakeSize != 1 && cakeSize != 2)) {
            // 유효성 검사 실패
            log.info("업무=현장판매 경로=web 결과=거절 사유=잘못된 케이크·호수 cake_id={} cake_size={}", cakeId, cakeSize);
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid cake ID or size");
        }
        cakeStockService.sellOnSite(cakeId, cakeSize);
        return ResponseEntity.noContent().build();
    }
}
