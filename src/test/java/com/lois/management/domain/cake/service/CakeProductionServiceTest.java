package com.lois.management.domain.cake.service;

import com.lois.management.domain.cake.dto.CakeProductionNeedDto;
import com.lois.management.domain.cake.mapper.CakeProductionMapper;
import com.lois.management.domain.reservation.service.ReservationService;
import org.apache.ibatis.builder.xml.XMLMapperBuilder;
import org.apache.ibatis.session.Configuration;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.*;

class CakeProductionServiceTest {
    private final CakeProductionMapper mapper = mock(CakeProductionMapper.class);
    private final CakeMovementService cakeMovementService = mock(CakeMovementService.class);
    private final ReservationService reservationService = mock(ReservationService.class);

    private final CakeProductionService service = new CakeProductionService(mapper, cakeMovementService, reservationService);

    @ParameterizedTest
    @CsvSource({"4,2,2", "2,2,0", "1,3,0", "0,0,0", "2,0,2"})
    void calculatesRequiredQuantityForTodayAndSizeTwo(int reservations, int stock, int expected) {
        CakeProductionNeedDto row = new CakeProductionNeedDto();
        row.setCakeId(7L);
        row.setCakeFlavor("가나슈");
        row.setCakeSize(2);
        row.setReservationQuantity(reservations);
        row.setStockQuantity(stock);
        LocalDate today = LocalDate.now(ZoneId.of("Asia/Seoul"));
        when(mapper.findProductionNeeds(today, 2)).thenReturn(List.of(row));

        var result = service.findTodayProductionNeeds();

        assertThat(result).hasSize(1);
        assertThat(result.getFirst().getRequiredQuantity()).isEqualTo(expected);
        assertThat(result.getFirst().getCakeId()).isEqualTo(7L);
        assertThat(result.getFirst().getCakeSize()).isEqualTo(2);
        verify(mapper).findProductionNeeds(today, 2);
    }

    @Test
    void preservesCakeOrder() {
        var first = new CakeProductionNeedDto();
        first.setCakeId(1L);
        var second = new CakeProductionNeedDto();
        second.setCakeId(3L);
        when(mapper.findProductionNeeds(any(), eq(2))).thenReturn(List.of(first, second));
        assertThat(service.findTodayProductionNeeds()).extracting(CakeProductionNeedDto::getCakeId)
                .containsExactly(1L, 3L);
    }

    @Test
    void noCakesReturnsEmptyList() {
        when(mapper.findProductionNeeds(any(), eq(2))).thenReturn(List.of());
        assertThat(service.findTodayProductionNeeds()).isEmpty();
    }

    @Test
    void queryFiltersTodayReservedSizeAndReadsCurrentQuantityWithoutDate() throws Exception {
        Configuration config = new Configuration();
        try (var input = getClass().getResourceAsStream("/mapper/cake/CakeProductionMapper.xml")) {
            new XMLMapperBuilder(input, config, "CakeProductionMapper.xml", config.getSqlFragments()).parse();
        }
        var statement = config.getMappedStatement(CakeProductionMapper.class.getName() + ".findProductionNeeds");
        var bound = statement.getBoundSql(Map.of("today", LocalDate.of(2026, 10, 31), "cakeSize", 2));
        String sql = bound.getSql();
        assertThat(statement.getResultMaps().getFirst().getType()).isEqualTo(CakeProductionNeedDto.class);
        assertThat(sql).contains("LEFT JOIN", "COUNT(*)", "res_date = ?", "cake_size = ?",
                "status = 'RESERVED'", "ORDER BY c.id ASC", "COALESCE")
                .doesNotContain("make_status", "pickup_status", "cake_movements");
        String stockQuery = sql.substring(sql.indexOf("SELECT s.quantity"), sql.indexOf("AS stockQuantity"));
        assertThat(stockQuery).contains("s.cake_id = c.id", "s.cake_size = ?").doesNotContain("date");
        assertThat(bound.getParameterMappings()).extracting("property")
                .containsExactly("cakeSize", "cakeSize", "today", "cakeSize");
    }
    @Test
    void calculatesSizeOneAndTwoSeparately() {
        var two = new CakeProductionNeedDto(); two.setCakeId(7L); two.setCakeSize(2);
        two.setReservationQuantity(3); two.setStockQuantity(1);
        var one = new CakeProductionNeedDto(); one.setCakeId(7L); one.setCakeSize(1);
        one.setReservationQuantity(1); one.setStockQuantity(0);
        when(mapper.findProductionNeeds(any(), eq(2))).thenReturn(List.of(two));
        when(mapper.findProductionNeeds(any(), eq(1))).thenReturn(List.of(one));
        assertThat(service.findTodayProductionNeeds()).extracting(CakeProductionNeedDto::getRequiredQuantity).containsExactly(2, 1);
    }

    @Test
    void sizeOneQueryReturnsAllFlavorsAndMarksTodayReservationWithoutExcludingPickedUp() throws Exception {
        Configuration config = new Configuration();
        try (var input = getClass().getResourceAsStream("/mapper/cake/CakeProductionMapper.xml")) {
            new XMLMapperBuilder(input, config, "CakeProductionMapper.xml", config.getSqlFragments()).parse();
        }
        var statement = config.getMappedStatement(CakeProductionMapper.class.getName() + ".findProductionNeeds");
        String oneSql = statement.getBoundSql(Map.of("today", LocalDate.now(), "cakeSize", 1)).getSql();
        // 카드에 1호 재고를 맛 전체로 보여 주기 위해 1호도 맛을 걸러내지 않는다.
        assertThat(oneSql).doesNotContain("WHERE EXISTS");
        String presence = oneSql.substring(oneSql.indexOf("EXISTS"), oneSql.indexOf("AS todayReserved"));
        assertThat(presence).contains("today_reservation.cake_id = c.id", "today_reservation.res_date = ?", "today_reservation.cake_size = ?")
                .doesNotContain("status =");
        String twoSql = statement.getBoundSql(Map.of("today", LocalDate.now(), "cakeSize", 2)).getSql();
        assertThat(twoSql).doesNotContain("EXISTS").contains("TRUE", "AS todayReserved");
    }
}
