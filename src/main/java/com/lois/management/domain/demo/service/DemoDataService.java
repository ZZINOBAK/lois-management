package com.lois.management.domain.demo.service;

import com.lois.management.domain.cake.Cake;
import com.lois.management.domain.cake.CakeMovement;
import com.lois.management.domain.supply.item.Category;
import com.lois.management.domain.supply.item.Item;
import com.lois.management.domain.reservation.Reservation;
import com.lois.management.domain.supply.request.StockRequest;
import jakarta.servlet.http.HttpSession;
import org.springframework.stereotype.Service;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;

@Service
public class DemoDataService {
    private static final String SESSION_KEY = "loisDemoData";
    private static final ZoneId KST = ZoneId.of("Asia/Seoul");

    public DemoData data(HttpSession session) {
        DemoData data = (DemoData) session.getAttribute(SESSION_KEY);
        if (data == null) {
            data = seed();
            session.setAttribute(SESSION_KEY, data);
        }
        return data;
    }

    public List<Reservation> findReservations(HttpSession session, String range, String sort, LocalDate date) {
        LocalDate today = LocalDate.now(KST);
        return data(session).reservations.stream()
                .filter(reservation -> matchesRange(reservation, range, date, today))
                .filter(reservation -> !"waiting".equals(normalize(sort))
                        || "RESERVED".equals(reservation.getStatus()))
                .sorted(reservationComparator(sort))
                .map(this::copy)
                .toList();
    }

    public List<Reservation> searchReservations(HttpSession session, String contactSuffix) {
        String suffix = contactSuffix == null ? "" : contactSuffix.trim();
        return data(session).reservations.stream()
                .filter(reservation -> digits(reservation.getContact()).endsWith(suffix))
                .sorted(reservationComparator(""))
                .map(this::copy)
                .toList();
    }

    public Optional<Reservation> findReservation(HttpSession session, Long id) {
        return data(session).reservations.stream()
                .filter(reservation -> Objects.equals(reservation.getId(), id))
                .findFirst()
                .map(this::copy);
    }

    public Reservation createReservation(HttpSession session, Reservation reservation) {
        DemoData data = data(session);
        Reservation saved = copy(reservation);
        saved.setId(data.nextReservationId++);
        if (saved.getCakeSize() == 0) {
            saved.setCakeSize(2);
        }
        saved.setCakeFlavor(cakeFlavor(data, saved.getCakeId(), saved.getCakeFlavor()));
        saved.setStatus(defaultString(saved.getStatus(), "RESERVED"));
        saved.setPaid(Boolean.TRUE.equals(saved.getPaid()));
        saved.setCreatedAt(LocalDateTime.now(KST));
        saved.setUpdatedAt(saved.getCreatedAt());
        data.reservations.add(saved);
        return copy(saved);
    }

    public Optional<Reservation> updateReservation(HttpSession session, Long id, Reservation source) {
        DemoData data = data(session);
        for (Reservation reservation : data.reservations) {
            if (Objects.equals(reservation.getId(), id)) {
                reservation.setResDate(source.getResDate());
                reservation.setResTime(source.getResTime());
                reservation.setCakeId(source.getCakeId());
                reservation.setCakeFlavor(cakeFlavor(data, source.getCakeId(), source.getCakeFlavor()));
                reservation.setCakeSize(source.getCakeSize());
                reservation.setCandles(source.getCandles());
                reservation.setContact(source.getContact());
                reservation.setPaid(Boolean.TRUE.equals(source.getPaid()));
                reservation.setNote(source.getNote());
                reservation.setUpdatedAt(LocalDateTime.now(KST));
                return Optional.of(copy(reservation));
            }
        }
        return Optional.empty();
    }

    public void deleteReservation(HttpSession session, Long id) {
        data(session).reservations.removeIf(reservation -> Objects.equals(reservation.getId(), id));
    }

    public Optional<Reservation> togglePickup(HttpSession session, Long id) {
        return mutateReservation(session, id, reservation -> {
            boolean picked = "PICKED_UP".equals(reservation.getStatus());
            reservation.setStatus(picked ? "RESERVED" : "PICKED_UP");
            reservation.setPickedUpAt(picked ? null : LocalDateTime.now(KST));
            reservation.setUpdatedAt(LocalDateTime.now(KST));
        });
    }

    public Optional<Reservation> toggleMake(HttpSession session, Long id) {
        DemoData data = data(session);
        for (Reservation reservation : data.reservations) {
            if (!Objects.equals(reservation.getId(), id)) {
                continue;
            }
            boolean wasReady = data.readyReservationIds.contains(id);
            LocalDate bizDate = LocalDate.now(KST);
            if (wasReady) {
                data.readyReservationIds.remove(id);
                addMovement(data, bizDate, reservation.getCakeId(), reservation.getCakeSize(),
                        -1, "UNDO_PRODUCED", id, "RES-" + System.currentTimeMillis(),
                        "from reservation dashboard");
            } else {
                data.readyReservationIds.add(id);
                addMovement(data, bizDate, reservation.getCakeId(), reservation.getCakeSize(),
                        1, "PRODUCED", id, "RES-" + System.currentTimeMillis(),
                        "from reservation dashboard");
            }
            reservation.setUpdatedAt(LocalDateTime.now(KST));
            return Optional.of(copy(reservation));
        }
        return Optional.empty();
    }

    public void produce(HttpSession session, Long cakeId, Integer cakeSize, String note) {
        DemoData data = data(session);
        LocalDate bizDate = LocalDate.now(KST);
        Long reservationId = null;

        Optional<Reservation> target = data.reservations.stream()
                .filter(reservation -> Objects.equals(reservation.getResDate(), bizDate))
                .filter(reservation -> !data.readyReservationIds.contains(reservation.getId()))
                .filter(reservation -> Objects.equals(reservation.getCakeId(), cakeId))
                .filter(reservation -> reservation.getCakeSize() == cakeSize)
                .min(Comparator.comparing(Reservation::getResTime, Comparator.nullsLast(LocalTime::compareTo))
                        .thenComparing(Reservation::getId, Comparator.nullsLast(Long::compareTo)));

        if (target.isPresent()) {
            Reservation reservation = target.get();
            data.readyReservationIds.add(reservation.getId());
            reservation.setUpdatedAt(LocalDateTime.now(KST));
            reservationId = reservation.getId();
        }

        addMovement(data, bizDate, cakeId, cakeSize, 1, "PRODUCED", reservationId,
                "MANU-" + System.currentTimeMillis(), note);
    }

    public void sellOnSite(HttpSession session, Long cakeId, Integer cakeSize, String note) {
        DemoData data = data(session);
        LocalDate bizDate = LocalDate.now(KST);
        String requestId = "ONSITE-" + System.currentTimeMillis();
        String memoNote = note == null ? "" : note;

        CakeMovement picked = newMovement(data, bizDate, cakeId, cakeSize, -1, "PICKED", null, requestId, null);

        int stock = stockFor(data, bizDate, cakeId, cakeSize);
        if (stock < 1) {
            addMovement(data, bizDate, cakeId, cakeSize, 1, "PRODUCED", 0L,
                    requestId + "-1", "AUTO_PRODUCE_ON_SITE");
            picked.setMemo(memoNote);
        } else {
            Long reservationId = readyToReserved(data, cakeId, cakeSize, bizDate);
            picked.setMemo(memoNote + "예약 번호" + reservationId + " 제작상태 READY -> RESERVED");
        }
        data.cakeMovements.add(picked);
    }

    public boolean existsExactSameReservation(HttpSession session, Reservation reserve) {
        return data(session).reservations.stream()
                .anyMatch(reservation -> Objects.equals(reservation.getContact(), reserve.getContact())
                        && Objects.equals(reservation.getResDate(), reserve.getResDate())
                        && Objects.equals(reservation.getResTime(), reserve.getResTime())
                        && Objects.equals(reservation.getCakeId(), reserve.getCakeId()));
    }

    public boolean existsByContact(HttpSession session, String contact) {
        return data(session).reservations.stream()
                .anyMatch(reservation -> Objects.equals(reservation.getContact(), contact));
    }

    public List<Cake> cakes(HttpSession session) {
        return data(session).cakes.stream().map(this::copy).toList();
    }

    public List<Category> categories(HttpSession session) {
        return data(session).categories.stream().map(this::copy).toList();
    }

    public List<Item> itemsByPopularity(HttpSession session) {
        return data(session).items.stream()
                .sorted(Comparator.comparingInt(Item::getCurrentQty))
                .map(this::copy)
                .toList();
    }

    public List<Item> itemsByName(HttpSession session) {
        return data(session).items.stream()
                .sorted(Comparator.comparing(Item::getItemName, Comparator.nullsLast(String::compareTo)))
                .map(this::copy)
                .toList();
    }

    public boolean createItem(HttpSession session, Long categoryId, String itemName) {
        DemoData data = data(session);
        if (categoryId == null || itemName == null || itemName.isBlank() || !existsCategory(data, categoryId)) {
            return false;
        }

        Item item = new Item();
        item.setId(data.nextItemId++);
        item.setCategoryId(categoryId);
        item.setItemName(itemName.trim());
        item.setCurrentQty(0);
        item.setMinQty(1);
        item.setCreateAt(LocalDateTime.now(KST));
        item.setUpdatedAt(item.getCreateAt());
        data.items.add(item);
        return true;
    }

    public List<Item> itemsByCategory(HttpSession session, String categoryName) {
        DemoData data = data(session);
        Map<Long, String> categoryNames = data.categories.stream()
                .collect(Collectors.toMap(Category::getId, Category::getCategoryName));
        return data.items.stream()
                .filter(item -> Objects.equals(categoryNames.get(item.getCategoryId()), categoryName))
                .sorted(Comparator.comparing(Item::getItemName, Comparator.nullsLast(String::compareTo)))
                .map(this::copy)
                .toList();
    }

    public List<StockRequest> stockRequests(HttpSession session) {
        return data(session).stockRequests.stream()
                .sorted(Comparator.comparing(StockRequest::getCreatedAt))
                .map(this::copy)
                .toList();
    }

    public Optional<StockRequest> stockRequest(HttpSession session, Long id) {
        return data(session).stockRequests.stream()
                .filter(request -> Objects.equals(request.getId(), id))
                .findFirst()
                .map(this::copy);
    }

    public boolean createStockRequest(HttpSession session, Long itemId) {
        DemoData data = data(session);
        if (data.stockRequests.stream().anyMatch(request -> Objects.equals(request.getItemId(), itemId))) {
            return false;
        }

        Item item = data.items.stream()
                .filter(candidate -> Objects.equals(candidate.getId(), itemId))
                .findFirst()
                .orElse(null);
        if (item == null) {
            return false;
        }

        StockRequest request = new StockRequest();
        request.setId(data.nextStockRequestId++);
        request.setItemId(itemId);
        request.setItemName(item.getItemName());
        request.setCategoryName(categoryName(data, item.getCategoryId()));
        request.setReqQty(Math.max(item.getMinQty() - item.getCurrentQty(), 1));
        request.setStatus("REQUESTED");
        request.setCreatedAt(LocalDateTime.now(KST));
        request.setUpdatedAt(request.getCreatedAt());
        request.setDaysSinceRequest(0L);
        data.stockRequests.add(request);
        return true;
    }

    public void deleteStockRequest(HttpSession session, Long id) {
        data(session).stockRequests.removeIf(request -> Objects.equals(request.getId(), id));
    }

    public Set<Long> readyReservationIds(HttpSession session) {
        return Set.copyOf(data(session).readyReservationIds);
    }

    public Map<Integer, Map<Long, Integer>> toMakeMap(HttpSession session) {
        LocalDate today = LocalDate.now(KST);
        DemoData data = data(session);
        Map<Integer, Map<Long, Long>> counts = data.reservations.stream()
                .filter(reservation -> Objects.equals(reservation.getResDate(), today))
                .filter(reservation -> !data.readyReservationIds.contains(reservation.getId()))
                .collect(Collectors.groupingBy(Reservation::getCakeSize,
                        Collectors.groupingBy(Reservation::getCakeId, LinkedHashMap::new, Collectors.counting())));
        return flattenCounts(counts);
    }

    public Map<Integer, Map<Long, Integer>> stockMap(HttpSession session) {
        Map<Integer, Map<Long, Integer>> stock = new LinkedHashMap<>();
        for (int size : List.of(1, 2)) {
            stock.put(size, new LinkedHashMap<>());
        }
        stock.get(1).put(1L, 1);
        stock.get(1).put(2L, 2);
        stock.get(2).put(3L, 1);
        return stock;
    }

    public List<Item> topItems(HttpSession session) {
        return itemsByPopularity(session).stream().limit(8).toList();
    }

    public List<Item> itemsExcept(HttpSession session, List<Item> topItems) {
        Set<Long> topIds = topItems.stream().map(Item::getId).collect(Collectors.toSet());
        return itemsByName(session).stream()
                .filter(item -> !topIds.contains(item.getId()))
                .toList();
    }

    private Long readyToReserved(DemoData data, Long cakeId, Integer cakeSize, LocalDate today) {
        Optional<Reservation> target = data.reservations.stream()
                .filter(reservation -> Objects.equals(reservation.getResDate(), today))
                .filter(reservation -> "RESERVED".equals(reservation.getStatus()))
                .filter(reservation -> data.readyReservationIds.contains(reservation.getId()))
                .filter(reservation -> Objects.equals(reservation.getCakeId(), cakeId))
                .filter(reservation -> reservation.getCakeSize() == cakeSize)
                .max(Comparator.comparing(Reservation::getResTime, Comparator.nullsLast(LocalTime::compareTo))
                        .thenComparing(Reservation::getId, Comparator.nullsLast(Long::compareTo)));
        if (target.isEmpty()) {
            return 0L;
        }
        Reservation reservation = target.get();
        data.readyReservationIds.remove(reservation.getId());
        reservation.setUpdatedAt(LocalDateTime.now(KST));
        return reservation.getId();
    }

    private int stockFor(DemoData data, LocalDate bizDate, Long cakeId, Integer cakeSize) {
        return data.cakeMovements.stream()
                .filter(movement -> Objects.equals(movement.getBizDate(), bizDate))
                .filter(movement -> Objects.equals(movement.getCakeId(), cakeId))
                .filter(movement -> Objects.equals(movement.getCakeSize(), cakeSize))
                .mapToInt(movement -> movement.getDelta() == null ? 0 : movement.getDelta())
                .sum();
    }

    private void addMovement(DemoData data, LocalDate bizDate, Long cakeId, Integer cakeSize,
                             int delta, String moveType, Long reservationId, String requestId, String memo) {
        data.cakeMovements.add(newMovement(data, bizDate, cakeId, cakeSize, delta, moveType,
                reservationId, requestId, memo));
    }

    private CakeMovement newMovement(DemoData data, LocalDate bizDate, Long cakeId, Integer cakeSize,
                                     int delta, String moveType, Long reservationId, String requestId, String memo) {
        CakeMovement movement = new CakeMovement();
        movement.setId(data.nextCakeMovementId++);
        movement.setBizDate(bizDate);
        movement.setCakeId(cakeId);
        movement.setCakeSize(cakeSize);
        movement.setDelta(delta);
        movement.setMoveType(moveType);
        movement.setReservationId(reservationId);
        movement.setRequestId(requestId);
        movement.setMemo(memo);
        movement.setCreatedAt(LocalDateTime.now(KST));
        return movement;
    }

    private Optional<Reservation> mutateReservation(HttpSession session, Long id, ReservationMutation mutation) {
        for (Reservation reservation : data(session).reservations) {
            if (Objects.equals(reservation.getId(), id)) {
                mutation.apply(reservation);
                return Optional.of(copy(reservation));
            }
        }
        return Optional.empty();
    }

    private boolean matchesRange(Reservation reservation, String range, LocalDate date, LocalDate today) {
        return switch (normalize(range)) {
            case "today" -> Objects.equals(reservation.getResDate(), today);
            case "from-today" -> reservation.getResDate() != null && !reservation.getResDate().isBefore(today);
            case "date" -> date != null && Objects.equals(reservation.getResDate(), date);
            default -> true;
        };
    }

    private Comparator<Reservation> reservationComparator(String sort) {
        if ("created-at".equals(normalize(sort))) {
            return Comparator.comparing(Reservation::getCreatedAt,
                    Comparator.nullsLast(Comparator.reverseOrder()));
        }
        return Comparator.comparing(Reservation::getResDate, Comparator.nullsLast(LocalDate::compareTo))
                .thenComparing(Reservation::getResTime, Comparator.nullsLast(LocalTime::compareTo))
                .thenComparing(Reservation::getId, Comparator.nullsLast(Long::compareTo));
    }

    private Map<Integer, Map<Long, Integer>> flattenCounts(Map<Integer, Map<Long, Long>> counts) {
        Map<Integer, Map<Long, Integer>> result = new LinkedHashMap<>();
        counts.forEach((size, cakeCounts) -> {
            Map<Long, Integer> inner = new LinkedHashMap<>();
            cakeCounts.forEach((cakeId, count) -> inner.put(cakeId, count.intValue()));
            result.put(size, inner);
        });
        return result;
    }

    private String cakeFlavor(DemoData data, Long cakeId, String fallback) {
        if (cakeId == null) {
            return fallback;
        }
        return data.cakes.stream()
                .filter(cake -> Objects.equals(cake.getId(), cakeId))
                .findFirst()
                .map(Cake::getFlavor)
                .orElse(fallback);
    }

    private String categoryName(DemoData data, Long categoryId) {
        return data.categories.stream()
                .filter(category -> Objects.equals(category.getId(), categoryId))
                .findFirst()
                .map(Category::getCategoryName)
                .orElse("기타");
    }

    private boolean existsCategory(DemoData data, Long categoryId) {
        return data.categories.stream()
                .anyMatch(category -> Objects.equals(category.getId(), categoryId));
    }

    private String normalize(String value) {
        return value == null ? "" : value.trim().toLowerCase(Locale.ROOT);
    }

    private String defaultString(String value, String fallback) {
        return value == null || value.isBlank() ? fallback : value;
    }

    private String digits(String value) {
        return value == null ? "" : value.replaceAll("\\D", "");
    }

    private Reservation copy(Reservation source) {
        Reservation copy = new Reservation();
        copy.setId(source.getId());
        copy.setResDate(source.getResDate());
        copy.setResTime(source.getResTime());
        copy.setCakeId(source.getCakeId());
        copy.setCakeSize(source.getCakeSize());
        copy.setCandles(source.getCandles());
        copy.setContact(source.getContact());
        copy.setPaid(source.getPaid());
        copy.setNote(source.getNote());
        copy.setCreatedAt(source.getCreatedAt());
        copy.setUpdatedAt(source.getUpdatedAt());
        copy.setPickedUpAt(source.getPickedUpAt());
        copy.setStatus(source.getStatus());
        copy.setCakeFlavor(source.getCakeFlavor());
        copy.setRowNumber(source.getRowNumber());
        copy.setCnt(source.getCnt());
        copy.setProducedUi(source.isProducedUi());
        copy.setContactSuffix(source.getContactSuffix());
        return copy;
    }

    private Cake copy(Cake source) {
        Cake copy = new Cake();
        copy.setId(source.getId());
        copy.setFlavor(source.getFlavor());
        copy.setName(source.getName());
        copy.setCode(source.getCode());
        copy.setNote(source.getNote());
        copy.setCreatedAt(source.getCreatedAt());
        copy.setUpdatedAt(source.getUpdatedAt());
        return copy;
    }

    private Category copy(Category source) {
        Category copy = new Category();
        copy.setId(source.getId());
        copy.setCategoryName(source.getCategoryName());
        copy.setNote(source.getNote());
        copy.setCreateAt(source.getCreateAt());
        copy.setUpdatedAt(source.getUpdatedAt());
        return copy;
    }

    private Item copy(Item source) {
        Item copy = new Item();
        copy.setId(source.getId());
        copy.setItemName(source.getItemName());
        copy.setCurrentQty(source.getCurrentQty());
        copy.setMinQty(source.getMinQty());
        copy.setCategoryId(source.getCategoryId());
        copy.setNote(source.getNote());
        copy.setCreateAt(source.getCreateAt());
        copy.setUpdatedAt(source.getUpdatedAt());
        return copy;
    }

    private StockRequest copy(StockRequest source) {
        StockRequest copy = new StockRequest();
        copy.setId(source.getId());
        copy.setItemId(source.getItemId());
        copy.setReqQty(source.getReqQty());
        copy.setStatus(source.getStatus());
        copy.setNote(source.getNote());
        copy.setLastSmSAt(source.getLastSmSAt());
        copy.setCreatedAt(source.getCreatedAt());
        copy.setUpdatedAt(source.getUpdatedAt());
        copy.setItemName(source.getItemName());
        copy.setCategoryName(source.getCategoryName());
        copy.setDaysSinceRequest(source.getDaysSinceRequest());
        return copy;
    }

    private DemoData seed() {
        LocalDate today = LocalDate.now(KST);
        LocalDateTime now = LocalDateTime.now(KST);

        DemoData data = new DemoData();
        data.cakes.add(cake(1L, "가나슈", "GANACHE"));
        data.cakes.add(cake(2L, "모카", "MOCHA"));
        data.cakes.add(cake(3L, "바닐라", "VANILLA"));
        data.cakes.add(cake(4L, "레몬", "LEMON"));
        data.cakes.add(cake(5L, "딸기", "STRAWBERRY"));
        data.cakes.add(cake(6L, "초코딸기", "CHOCOSTRAWBERRY"));
        data.cakes.add(cake(7L, "티라미슈", "TIRAMISU"));
        data.cakes.add(cake(8L, "바스크", "BASQUE"));
        data.cakes.add(cake(9L, "커스텀", "CUSTOM"));

        data.categories.add(category(1L, "케이크"));
        data.categories.add(category(2L, "음료"));
        data.categories.add(category(3L, "스티커"));
        data.categories.add(category(4L, "베이킹"));

        data.items.add(item(1L, "1호 박스", 2, 10, 1L));
        data.items.add(item(2L, "2호 박스", 1, 8, 1L));
        data.items.add(item(3L, "아이스팩", 4, 20, 1L));
        data.items.add(item(4L, "딸기 시럽", 1, 5, 2L));
        data.items.add(item(5L, "아메리카노 원두", 3, 6, 2L));
        data.items.add(item(6L, "생일 스티커", 0, 15, 3L));
        data.items.add(item(7L, "초코 펜", 4, 12, 4L));
        data.items.add(item(8L, "버터", 2, 8, 4L));
        data.items.add(item(9L, "휘핑크림", 2, 9, 4L));
        data.items.add(item(10L, "케이크 칼", 5, 20, 1L));

        data.reservations.add(reservation(1L, today, LocalTime.of(11, 0), 1L, 1,
                "010-0000-1122", true, "RESERVED", "초 3개", now.minusHours(4)));
        data.reservations.add(reservation(2L, today, LocalTime.of(14, 30), 2L, 2,
                "010-0000-3344", false, "RESERVED", "문구: 축하해", now.minusHours(2)));
        data.reservations.add(reservation(3L, today, LocalTime.of(17, 0), 5L, 1,
                "당일-0000-7788", true, "RESERVED", "픽업 전 연락", now.minusMinutes(30)));
        data.reservations.add(reservation(4L, today.plusDays(1), LocalTime.of(13, 0), 7L, 2,
                "010-0000-9911", true, "RESERVED", "레터링 짧게", now.minusDays(1)));
        data.reservations.add(reservation(5L, today.minusDays(1), LocalTime.of(16, 0), 1L, 1,
                "010-0000-5566", true, "PICKED_UP", "데모 완료건", now.minusDays(2)));

        data.stockRequests.add(stockRequest(1L, data.items.get(0), "케이크", now.minusDays(2)));
        data.stockRequests.add(stockRequest(2L, data.items.get(5), "스티커", now.minusDays(1)));
        data.stockRequests.add(stockRequest(3L, data.items.get(7), "베이킹", now.minusHours(5)));
        data.nextReservationId = 6L;
        data.nextStockRequestId = 4L;
        data.nextCakeMovementId = 1L;
        // 제작 완료(READY) seed 예약: 1번(오늘), 5번(어제 픽업 완료)
        data.readyReservationIds.add(1L);
        data.readyReservationIds.add(5L);
        // READY seed 예약과 세션 재고(stockFor) 정합: 대응하는 PRODUCED movement
        addMovement(data, today, 1L, 1, 1, "PRODUCED", 1L, "SEED-1", "seed ready");
        addMovement(data, today.minusDays(1), 1L, 1, 1, "PRODUCED", 5L, "SEED-5", "seed ready");
        data.nextItemId = data.items.stream()
                .map(Item::getId)
                .filter(Objects::nonNull)
                .max(Long::compareTo)
                .orElse(0L) + 1;
        return data;
    }

    private Cake cake(Long id, String flavor, String code) {
        Cake cake = new Cake();
        cake.setId(id);
        cake.setFlavor(flavor);
        cake.setName(flavor);
        cake.setCode(code);
        return cake;
    }

    private Category category(Long id, String name) {
        Category category = new Category();
        category.setId(id);
        category.setCategoryName(name);
        return category;
    }

    private Item item(Long id, String name, int currentQty, int minQty, Long categoryId) {
        Item item = new Item();
        item.setId(id);
        item.setItemName(name);
        item.setCurrentQty(currentQty);
        item.setMinQty(minQty);
        item.setCategoryId(categoryId);
        return item;
    }

    private Reservation reservation(Long id, LocalDate date, LocalTime time, Long cakeId, int size,
                                    String contact, boolean paid, String status,
                                    String note, LocalDateTime createdAt) {
        Reservation reservation = new Reservation();
        reservation.setId(id);
        reservation.setResDate(date);
        reservation.setResTime(time);
        reservation.setCakeId(cakeId);
        reservation.setCakeFlavor(switch (cakeId.intValue()) {
            case 1 -> "가나슈";
            case 2 -> "모카";
            case 3 -> "바닐라";
            case 4 -> "레몬";
            case 5 -> "딸기";
            case 6 -> "초코딸기";
            case 7 -> "티라미슈";
            case 8 -> "바스크";
            default -> "커스텀";
        });
        reservation.setCakeSize(size);
        reservation.setCandles(3);
        reservation.setContact(contact);
        reservation.setPaid(paid);
        reservation.setStatus(status);
        reservation.setNote(note);
        reservation.setCreatedAt(createdAt);
        reservation.setUpdatedAt(createdAt);
        reservation.setPickedUpAt("PICKED_UP".equals(status) ? createdAt.plusHours(1) : null);
        return reservation;
    }

    private StockRequest stockRequest(Long id, Item item, String categoryName, LocalDateTime createdAt) {
        StockRequest request = new StockRequest();
        request.setId(id);
        request.setItemId(item.getId());
        request.setItemName(item.getItemName());
        request.setCategoryName(categoryName);
        request.setReqQty(Math.max(item.getMinQty() - item.getCurrentQty(), 1));
        request.setStatus("REQUESTED");
        request.setCreatedAt(createdAt);
        request.setUpdatedAt(createdAt);
        request.setDaysSinceRequest(ChronoUnit.DAYS.between(createdAt.toLocalDate(), LocalDate.now(KST)));
        return request;
    }

    private interface ReservationMutation {
        void apply(Reservation reservation);
    }

    public static class DemoData {
        private long nextReservationId;
        private long nextStockRequestId;
        private long nextItemId;
        private long nextCakeMovementId;
        private final List<Reservation> reservations = new ArrayList<>();
        private final List<StockRequest> stockRequests = new ArrayList<>();
        private final List<Cake> cakes = new ArrayList<>();
        private final List<Category> categories = new ArrayList<>();
        private final List<Item> items = new ArrayList<>();
        private final List<CakeMovement> cakeMovements = new ArrayList<>();
        // Reservation에 제작 상태 필드가 없어 데모 세션에서 제작 완료(READY) 예약 ID를 따로 보관
        private final Set<Long> readyReservationIds = new HashSet<>();
    }
}
