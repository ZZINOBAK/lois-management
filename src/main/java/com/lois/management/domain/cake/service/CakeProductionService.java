package com.lois.management.domain.cake.service;

import com.lois.management.domain.cake.dto.CakeProductionNeedDto;
import com.lois.management.domain.cake.mapper.CakeProductionMapper;
import com.lois.management.domain.reservation.Reservation;
import com.lois.management.domain.reservation.dto.ProductionStatus;
import com.lois.management.domain.reservation.service.ReservationService;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

@Service
@RequiredArgsConstructor
public class CakeProductionService {
    private final CakeProductionMapper cakeProductionMapper;
    private final CakeMovementService cakeMovementService;
    private final ReservationService reservationService;

    @Transactional(readOnly = true)
    public List<CakeProductionNeedDto> findTodayProductionNeeds() {
        LocalDate today = LocalDate.now(ZoneId.of("Asia/Seoul"));
        List<CakeProductionNeedDto> needs = new ArrayList<>(cakeProductionMapper.findProductionNeeds(today, 2));
        needs.addAll(cakeProductionMapper.findProductionNeeds(today, 1));
        for (CakeProductionNeedDto need : needs) {
            need.setRequiredQuantity(Math.max(need.getReservationQuantity() - need.getStockQuantity(), 0));
        }
        return needs;
    }

    public ProductionStatus dashboardProductionStatus(LocalDate today, List<Reservation> reservations) {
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
        List<CakeProductionNeedDto> needs = findTodayProductionNeeds();
        for (CakeProductionNeedDto need : needs) {
            if (!isProductionSize(need.getCakeSize())) continue;
            int size = need.getCakeSize();
            pickupReady.get(size).put(need.getCakeId(), Math.min(need.getReservationQuantity(), need.getStockQuantity()));
            toMake.get(size).put(need.getCakeId(), need.getRequiredQuantity());
            extra.get(size).put(need.getCakeId(), Math.max(need.getStockQuantity() - need.getReservationQuantity(), 0));
        }
        return new ProductionStatus(demand, legacy.getProduced(), pickupReady, toMake, extra);
    }

    private boolean isProductionSize(Integer cakeSize) {
        return Integer.valueOf(1).equals(cakeSize) || Integer.valueOf(2).equals(cakeSize);
    }

    private List<Long> addProductionReadyIds(List<Reservation> todayReservations,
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
        return readyIds;
    }

    private String stockKey(Integer cakeSize, Long cakeId) {
        return cakeSize + ":" + cakeId;
    }

    public List<Long> addTodayProductionReadyIds() {
        LocalDate today = LocalDate.now(ZoneId.of("Asia/Seoul"));
        return addProductionReadyIds(reservationService.findTodayOrderByPickUpTime(today),
                findTodayProductionNeeds());
    }
}
