# 테스트 작성 규칙(Test Convention)

## 테스트 구조
- 패키지 구조는 운영 클래스와 동일하게 한다.

## 레이어별 테스트(기본)
- 운영 클래스 1개당 테스트 클래스 1개를 만든다.
- 이미 해당 테스트 클래스가 있으면 새 파일을 만들지 않고 기존 파일에 메서드를 추가한다.
- 테스트 클래스 이름: `{운영 클래스명}Test`
- 레이어에 따라 테스트 방식을 정한다.

| 레이어        | 테스트 클래스명 예시                 | 테스트 방식                                           |
|------------|-----------------------------|--------------------------------------------------|
| Controller | `ReservationControllerTest` | 슬라이스 테스트. `@WebMvcTest` (웹 계층만 띄우고 Service는 Mock) |
| Service    | `ReservationServiceTest`    | 단위 테스트. 스프링 없이 Mockito |
| Repository | `ReservationRepositoryTest` | 슬라이스 테스트. `@DataJpaTest` (JPA와 DB만 띄움) |

## 통합 테스트(예외)

통합 테스트는 `@SpringBootTest`와 실제 DB를 사용하며, 사용자가 지시한 경우에만 아래 기준으로 만든다.

- 같은 클래스를 실제 DB로도 검증해야 할 때: `{운영 클래스명}IntegrationTest` (예: `ReservationServiceIntegrationTest`). Service마다 만들지 않는다.
- 여러 클래스에 걸친 흐름을 검증할 때: `{기능명}IntegrationTest` (예: `CakeStockFlowIntegrationTest`)

## 테스트 클래스 구조

- 기본은 `@Nested` 없이 테스트 메서드를 클래스에 바로 둔다.
- 같은 상황에서 확인할 결과가 2개 이상이면, 그 상황을 `@Nested` 클래스로 묶는다.
    - 클래스 이름은 `행동_상황` (예: `픽업완료시_재고가_있으면`), 메서드 이름은 결과만 쓴다. (예: `재고가_1_감소한다`)
    - 그 상황의 공통 given은 해당 클래스의 `@BeforeEach`에 둔다.

```java
class ReservationServiceTest {

    // 상황 하나에 결과 하나 → 바로 둔다
    @Test
    void 픽업완료시_재고가_없으면_예외가_발생한다() { }

    // 상황 하나에 결과 여러 개 → 상황을 @Nested로 묶는다
    @Nested
    class 픽업완료시_재고가_있으면 {

        @BeforeEach
        void setUp() { /* 재고 준비 */ }

        @Test
        void 재고가_1_감소한다() { }

        @Test
        void 예약_상태가_픽업완료로_바뀐다() { }
    }
}
```

## 테스트 메서드 이름

- 메서드 명은 한글로 쓰고 띄어쓰기는 `_`로 한다. `@DisplayName`은 쓰지 않는다.
- `행동_상황_결과` 형식으로 쓴다. (예: `픽업완료시_재고가_없으면_예외가_발생한다`)
- `@Nested` 클래스 안에서는 행동과 상황이 클래스 이름에 있으므로 결과만 쓴다. (예: `재고가_1_감소한다`)

## 테스트 메서드 구조

`// given`, `// when`, `// then` 주석으로 구역을 나눈다.

- **given**: 테스트에 필요한 데이터와 Mock 동작을 준비한다. 공통 준비는 `@BeforeEach`에 두고, 이 테스트에서만 의미 있는 값만 쓴다.
- **when**: 테스트할 메서드를 한 번만 호출한다.
- **then**: 메서드 이름에 쓴 결과만 검증한다. 값은 AssertJ `assertThat`, Mock 호출 여부는 `verify`로 확인한다.
- 예외 검증은 `assertThatThrownBy`로 when과 then을 합쳐 쓴다.

```java
class ReservationServiceTest {

    @Test
    void 예약등록시_픽업일이_과거면_예외가_발생한다() {
        // given
        ReservationRequest request = new ReservationRequest("초코", 1, LocalDate.now().minusDays(1));

        // when & then
        assertThatThrownBy(() -> reservationService.register(request))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Nested
    class 픽업완료시_재고가_있으면 {

        Stock stock;

        @BeforeEach
        void setUp() {
            stock = new Stock(3);
            given(stockRepository.findByFlavorAndSize("초코", 1)).willReturn(Optional.of(stock));
        }

        @Test
        void 재고가_1_감소한다() {
            // when
            reservationService.completePickup(reservationId);

            // then
            assertThat(stock.getQuantity()).isEqualTo(2);
        }
    }
}
```