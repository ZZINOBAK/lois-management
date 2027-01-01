package com.lois.management.domain.cake.dto;

import lombok.Data;

@Data
public class CakeProductionNeedDto {
    private Long cakeId;
    private String cakeFlavor;
    private Integer cakeSize;
    // 아직 찾아가지 않은 오늘 예약 수 (제작 필요 수량 계산용)
    private int reservationQuantity;
    // 픽업 완료를 포함한 오늘 총 예약 수 (현장판매 제외, 케이크 버튼 표시용)
    private int totalReservationQuantity;
    private int stockQuantity;
    private int requiredQuantity;
    // 1호 제작 필요 수량 표시 대상 판단용, 2호는 항상 true
    private boolean todayReserved;
}
