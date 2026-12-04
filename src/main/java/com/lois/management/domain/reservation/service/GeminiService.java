package com.lois.management.domain.reservation.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.lois.management.domain.cake.Cake;
import com.lois.management.domain.cake.service.CakeService;
import com.lois.management.domain.reservation.dto.GeminiReservation;
import com.lois.management.domain.reservation.dto.GeminiReservationResponse;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Service;
import org.springframework.web.client.RestClient;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.YearMonth;
import java.time.ZoneId;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

@Slf4j
@Service
public class GeminiService {
    private static final ZoneId SEOUL = ZoneId.of("Asia/Seoul");
    // 사진 예약 화면의 행 추가 기본값으로도 쓰여 공개 (final이라 변경 불가)
    public static final int DEFAULT_CAKE_SIZE = 2;

    // 예약 가능 시간: 오전 9시 30분 ~ 저녁 9시
    private static final LocalTime OPEN_TIME = LocalTime.of(9, 30);
    private static final LocalTime CLOSE_TIME = LocalTime.of(21, 0);

    // 시간 범위 구분자 (1시~2시, 1-2시 등)
    private static final Pattern TIME_RANGE = Pattern.compile("[~～〜\\-]");
    // 2시, 2시 30분, 2:30, 14:30, 2 (범위 앞부분 "1~2시"의 "1")
    private static final Pattern TIME_FORMAT =
            Pattern.compile("^(\\d{1,2})(?:(?:시|:)(?:\\s*(\\d{1,2})\\s*분?)?)?$");

    //RestClient : Spring에서 Gemini 서버로 HTTP 요청을 보내는 객체
    private final RestClient restClient;
    private final String apiKey;
    private final ObjectMapper objectMapper;
    private final CakeService cakeService;

    public GeminiService(RestClient.Builder builder, ObjectMapper objectMapper, @Value("${gemini.api-key}") String apiKey,
                         CakeService cakeService) {
        // RestClient.Builder: 중첩 타입(nested type), RestClient라는 타입 안에 Builder라는 인터페이스가 선언
        // Map.Entry<String, Integer> entry; 이것도 중첩 타입이었음.
        // @Value: application.yml에 설정한 API Key를 가져오는 어노테이션

        this.restClient = builder.baseUrl("https://generativelanguage.googleapis.com").build();
        this.objectMapper = objectMapper;
        this.apiKey = apiKey;
        this.cakeService = cakeService;
    }

    // extract = 추출하다, 뽑아내다
    public GeminiReservationResponse extractReservations(MultipartFile image) throws IOException {

        // DB 케이크 목록 (판매 맛이 바뀔 수 있어 매번 조회). 프롬프트·응답 형식·매칭에 같이 사용
        List<Cake> cakes = cakeService.findAllIdFlavor();
        List<String> flavors = cakes.stream()
                .map(Cake::getFlavor)
                .filter(Objects::nonNull)
                .toList();

        // 이미지를 요청에 담기위해 변환
        Map<String, Object> content = buildContent(image, flavors);

        // 응답시 형식 제공
        Map<String, Object> generationConfig = buildGenerationConfig(flavors);

        // 요청 보내고 응답 받아서
        String result = callGeminiApi(content, generationConfig);

        // 받은 응답 해석하기
        GeminiReservationResponse response = parseReservations(result);
        List<GeminiReservation> reservations = response.getReservations();

        // AI가 읽은 맛 이름으로 DB 케이크 id 채우기
        assignCakeIds(reservations, cakes);

        // 사이즈가 없으면 2호
        applyDefaultCakeSize(reservations);

        // 시간을 HH:mm으로 변환, 예약 가능 시간 밖이면 null
        normalizeTimes(reservations);

        // 사진에 월이 없으므로 일을 보고 이번 달/다음 달 결정
        assignMonths(reservations, LocalDate.now(SEOUL));

        return response;
    }

    // 사이즈가 명시되지 않은 예약은 기본 2호
    void applyDefaultCakeSize(List<GeminiReservation> reservations) {
        if (reservations == null) {
            return;
        }

        for (GeminiReservation reservation : reservations) {
            if (reservation.getCakeSize() == null) {
                reservation.setCakeSize(DEFAULT_CAKE_SIZE);
            }
        }
    }

    // 범위(1시~2시)는 시작 시간으로 바꾸고 원문은 메모에 남김
    // 해석할 수 없거나 예약 가능 시간 밖이면 오인식으로 보고 null (사람이 수정)
    void normalizeTimes(List<GeminiReservation> reservations) {
        if (reservations == null) {
            return;
        }

        for (GeminiReservation reservation : reservations) {
            String original = reservation.getResTime();

            if (original == null || original.isBlank()) {
                reservation.setResTime(null);
                continue;
            }

            original = original.trim();

            if (TIME_RANGE.matcher(original).find()) {
                reservation.setNote(appendNote(reservation.getNote(), "예약시간: " + original));
            }

            reservation.setResTime(toReservationTime(original));
        }
    }

    private String toReservationTime(String original) {
        // 범위면 시작 시간만 사용
        String start = TIME_RANGE.split(original)[0].trim();

        Matcher matcher = TIME_FORMAT.matcher(start);
        if (!matcher.matches()) {
            return null;
        }

        int hour = Integer.parseInt(matcher.group(1));
        int minute = matcher.group(2) == null ? 0 : Integer.parseInt(matcher.group(2));

        if (minute > 59) {
            return null;
        }

        if (hour >= 1 && hour <= 8) {
            // 1~8시는 오후
            hour += 12;
        } else if (hour == 9) {
            // 9시 정각은 저녁 9시, 9시 30분~59분은 오전, 9시 1~29분은 없는 시간
            if (minute == 0) {
                hour = 21;
            } else if (minute < 30) {
                return null;
            }
        }

        if (hour > 23) {
            return null;
        }

        LocalTime time = LocalTime.of(hour, minute);
        if (time.isBefore(OPEN_TIME) || time.isAfter(CLOSE_TIME)) {
            return null;
        }

        return String.format("%02d:%02d", hour, minute);
    }

    private String appendNote(String note, String addition) {
        if (note == null || note.isBlank()) {
            return addition;
        }
        return note + ", " + addition;
    }

    // 사진에는 보통 일만 있음 → 오늘 이후의 가장 가까운 날짜로 월을 정함
    // 일 >= 오늘이고 이번 달에 있는 날이면 이번 달, 아니면 다음 달. 다음 달에도 없는 날이면 day null
    // Gemini가 월을 읽었다면 그 월 사용
    void assignMonths(List<GeminiReservation> reservations, LocalDate today) {
        if (reservations == null) {
            return;
        }

        YearMonth thisMonth = YearMonth.from(today);

        for (GeminiReservation reservation : reservations) {
            Integer day = reservation.getDay();
            if (day == null) {
                continue;
            }

            Integer month = reservation.getMonth();
            YearMonth target;

            if (month != null && month >= 1 && month <= 12) {
                // 화면과 같은 규칙: 이번 달 이상이면 올해, 작으면 내년
                int year = month >= today.getMonthValue() ? today.getYear() : today.getYear() + 1;
                target = YearMonth.of(year, month);
            } else if (day >= today.getDayOfMonth() && thisMonth.isValidDay(day)) {
                target = thisMonth;
            } else {
                target = thisMonth.plusMonths(1);
            }

            reservation.setMonth(target.getMonthValue());

            if (!target.isValidDay(day)) {
                reservation.setDay(null);
            }
        }
    }

    // 맛 이름(공백 제거)이 정확히 1건 일치하면 그 케이크 id, 없거나 2건 이상이면 null
    // 테스트에서 Gemini 호출 없이 검증하도록 package-private으로 둠
    void assignCakeIds(List<GeminiReservation> reservations, List<Cake> cakes) {
        if (reservations == null) {
            return;
        }

        for (GeminiReservation reservation : reservations) {
            reservation.setCakeId(findCakeId(reservation.getCakeFlavor(), cakes));
        }
    }

    private Long findCakeId(String cakeFlavor, List<Cake> cakes) {
        if (cakeFlavor == null) {
            return null;
        }

        String target = removeSpaces(cakeFlavor);

        // 운영 DB에 flavor UNIQUE 제약이 아직 없어 2건 이상 일치할 수 있음 → 그 경우 null
        List<Cake> matched = cakes.stream()
                .filter(cake -> cake.getFlavor() != null)
                .filter(cake -> removeSpaces(cake.getFlavor()).equals(target))
                .toList();

        return matched.size() == 1 ? matched.get(0).getId() : null;
    }

    private String removeSpaces(String value) {
        return value.replaceAll("\\s+", "");
    }

    private Map<String, Object> buildContent(MultipartFile image, List<String> flavors) throws IOException{
    // MultipartFile로 사진을 받음
        // 사진을 Base64 문자열로 변환
        String base64Image = Base64.getEncoder().encodeToString(image.getBytes());
//
//        Map<String, Object> request = Map.of(
//                "contents", List.of(Map.of(
//                        "parts", List.of(
//                                Map.of("text", "사진에 있는 케이크 예약 정보를 읽어줘."),
//                                Map.of("inline_data", Map.of(
//                                        "mime_type", image.getContentType(),
//                                        "data", base64Image
//                                ))
//                        ))
//                )
//        );

        // 1. 사진 데이터
        // TODO: 업로드 이미지 형식 검증 추가
        //  - getContentType()은 브라우저가 보낸 값이라 null일 수 있고, 확장자만 바꿔서 속일 수도 있음
        //  - Gemini가 받는 형식만 허용: image/jpeg, image/png, image/webp, image/heic, image/heif
        //  - null이거나 허용 목록에 없으면 예외 발생 (예: IllegalArgumentException)
        Map<String, Object> imageData = Map.of(
                "mime_type", image.getContentType(),
                "data", base64Image
        );

        // 2. 이미지, Gemini API가 정한 JSON 필드명. 임의로 변경하면 안 됨
        Map<String, Object> imagePart = Map.of(
                "inline_data", imageData
        );

        // 3. 프롬프트
        Map<String, Object> textPart = Map.of(
                "text",  """
                    사진에 있는 케이크 예약 정보를 추출해줘.
                    반드시 reservations 배열을 가진 JSON 객체로 반환해.
             
                    추출 규칙:
                    1. 사진에 명시되지 않은 정보는 추측하지 말고 null로 반환해.
                    2. 날짜에 일(day)만 적혀 있다면 month는 null로 반환해.
                    3. 케이크 사이즈는 '1호'가 명시된 경우만 1로 반환하고, 그 외에는 null로 반환해.
                    4. '결X'는 미결제를 의미하므로 isPaid는 false로 반환해.
                    5. note에는 결제 여부를 제외한 추가 요청사항만 기록해.
                    6. 취소선 등으로 취소가 명확하게 표시된 예약은 제외해.
                    7. cakeFlavor는 반드시 다음 목록 중 하나로 반환해: %s
                       목록에 없는 표현은 가장 가까운 맛으로 넣어. 예: 초코 → 가나슈, 티라미수 → 티라미슈, 바스크치즈 → 바스크
                       단, 초코딸기처럼 목록에 있는 이름은 그대로 사용해.
                    8. contact는 휴대폰 번호 뒤 8자리를 xxxx-xxxx 형식으로 반환해.
                    9. 예약은 날짜별 세로 열 안에서 손으로 그은 가로 구분선으로 나뉘어.
                       구분선은 열 폭을 가로지르는 긴 펜 선이고, 공책에 인쇄된 줄이나 글자 밑 짧은 밑줄은 구분선이 아니야.
                       구분선으로 나뉜 영역마다 예약이 하나씩 있으니, 취소된 예약만 빼고 빠짐없이 반환해.
                       box_2d는 해당 예약 영역을 [ymin, xmin, ymax, xmax] 형식(사진 전체를 0~1000으로 본 정수)으로 반환해.
                       - 세로: 위쪽 구분선(첫 예약은 날짜 머리줄)부터 아래쪽 구분선까지. 아래 구분선이 없으면 글씨 끝까지.
                       - 가로: 해당 날짜 열의 왼쪽·오른쪽 세로선까지.

                    각 예약에는 month, day, resTime, cakeFlavor, cakeSize,
                    contact, note, isPaid, box_2d 필드를 포함해.
                    """.formatted(String.join(", ", flavors))
        );

        // 4. 프롬프트 + 이미지(사진 데이터)를 하나의 메시지로 구성
        Map<String, Object> content = Map.of(
                "parts", List.of(textPart, imagePart)
        );

        return content;
    }

    /*
     * 최종 JSON 형태
     * {
     *   "responseMimeType": "application/json",
     *   "responseSchema": {
     *     "type": "OBJECT",
     *     "properties": {
     *       "reservations": {
     *         "type": "ARRAY",
     *         "items": {
     *           "type": "OBJECT",
     *           "properties": {
     *             "month":      { "type": "INTEGER", "nullable": true },
     *             "day":        { "type": "INTEGER", "nullable": true },
     *             "resTime":    { "type": "STRING",  "nullable": true },
     *             "cakeFlavor": { "type": "STRING",  "nullable": true, "format": "enum", "enum": [DB 맛 목록] },
     *             "cakeSize":   { "type": "INTEGER", "nullable": true },
     *             "contact":    { "type": "STRING",  "nullable": true },
     *             "note":       { "type": "STRING",  "nullable": true },
     *             "isPaid":     { "type": "BOOLEAN", "nullable": true },
     *             "box_2d":     { "type": "ARRAY",   "nullable": true, "items": { "type": "INTEGER" } }
     *           },
     *           "required": ["month", "day", "resTime", "cakeFlavor", "cakeSize", "contact", "note", "isPaid", "box_2d"]
     *         }
     *       }
     *     },
     *     "required": ["reservations"]
     *   }
     * }
     */
    private Map<String, Object> buildGenerationConfig(List<String> flavors) {
        // 1. 각 필드의 자료형 정의
        // {type: INTEGER, nullable: true}
        Map<String, Object> integerField = Map.of(
                "type", "INTEGER",
                "nullable", true
        );

        Map<String, Object> stringField = Map.of(
                "type", "STRING",
                "nullable", true
        );

        Map<String, Object> booleanField = Map.of(
                "type", "BOOLEAN",
                "nullable", true
        );

        // 케이크 맛은 DB 목록 중에서만 고르도록 제한
        Map<String, Object> cakeFlavorField = Map.of(
                "type", "STRING",
                "nullable", true,
                "format", "enum",
                "enum", flavors
        );

        // 사진 속 위치 [ymin, xmin, ymax, xmax]
        Map<String, Object> boxField = Map.of(
                "type", "ARRAY",
                "nullable", true,
                "items", Map.of("type", "INTEGER")
        );

        // 2. 예약 한 건의 필드 정의
        // {month: {type: INTEGER, nullable: true}, day:  {type: INTEGER, nullable: true} ...}
        Map<String, Object> properties = Map.of(
                "month", integerField,
                "day", integerField,
                "resTime", stringField,
                "cakeFlavor", cakeFlavorField,
                "cakeSize", integerField,
                "contact", stringField,
                "note", stringField,
                "isPaid", booleanField,
                "box_2d", boxField
        );

        // 3. 필수 필드 목록
        List<String> requiredFields = List.of(
                "month", "day", "resTime", "cakeFlavor",
                "cakeSize", "contact", "note", "isPaid", "box_2d"
        );

        // 4. 예약 한 건의 구조
        // {type: OBJECT, properties: {month: {type: INTEGER, nullable: true}, day:  {type: INTEGER, nullable: true} ...},
        //  required: [month, day ...]}
        Map<String, Object> reservationSchema = Map.of(
                "type", "OBJECT",
                "properties", properties,
                "required", requiredFields
        );

        // 5. 예약 여러 건을 담는 배열 구조
        // {type: ARRAY, items: {type: OBJECT, properties: {month: {type: INTEGER, nullable: true}, day:  {type: INTEGER, nullable: true} ...}, required: [month, day ...]}}
        Map<String, Object> responseArray = Map.of(
                "type", "ARRAY",
                "items", reservationSchema
        );

        // 6. 최상위 객체의 필드 정의
        // {response: {type: ARRAY, items: {type: OBJECT, properties: {month: {type: INTEGER, nullable: true}, day:  {type: INTEGER, nullable: true} ...}, required: [month, day ...]}}}
        Map<String, Object> responseProperties = Map.of(
                "reservations", responseArray
        );

        // 7. 최종 응답 구조
        // {type: OBJECT, propertis: {response: {type: ARRAY, items: {type: OBJECT, properties: {month: {type: INTEGER, nullable: true}, day:  {type: INTEGER, nullable: true} ...}, required: [month, day ...]}}},
        //  required: [response]}
        Map<String, Object> responseSchema = Map.of(
                "type", "OBJECT",
                "properties", responseProperties,
                "required", List.of("reservations")
        );

        // 8. Gemini 응답 설정
        // {responseMimeType: application/json, responseSchema: {type: OBJECT, propertis: {response: {type: ARRAY, items: {type: OBJECT, properties: {month: {type: INTEGER, nullable: true}, day:  {type: INTEGER, nullable: true} ...}, required: [month, day ...]}}}, required: [response]}}
        Map<String, Object> generationConfig = Map.of(
                "responseMimeType", "application/json",
                "responseSchema", responseSchema
        );



        return generationConfig;
    }

    private String callGeminiApi(Map<String, Object> content, Map<String, Object> generationConfig) {
        // 5. 최종 요청 객체, Gemini API에서 contents는 배열(List) 형태로 받도록 정해져 있기 때문에 객체가 아닌 list로 객체 생성
        // 요청과 응답에 대한 데이터 맵에 담기
        Map<String, Object> request = Map.of(
                "contents", List.of(content),
                "generationConfig", generationConfig
        );

        // Gemini API에 사진과 프롬프트를 함께 전송
        // 메서드 체이닝(Method Chaining): 앞 메서드가 반환한 객체에서 다음 메서드를 계속 호출하는 방식
        // TODO: Gemini 호출 실패 처리
        //  - 4xx/5xx 응답이면 retrieve()에서 RestClientResponseException 계열 예외 발생
        //    (401/403: API 키 오류, 429: 사용량 초과, 5xx: Gemini 서버 오류)
        //  - 지금은 처리 없이 그대로 500 에러가 남 → 잡아서 사용자에게 "다시 시도" 안내
        //  - 연결 실패·타임아웃은 ResourceAccessException으로 따로 발생 (타임아웃 설정도 확인)
        String result = restClient.post() // POST 요청 준비
                .uri("/v1beta/models/gemini-3.1-flash-lite:generateContent") // 요청할 API 경로 지정
                .header("x-goog-api-key", apiKey) // API Key를 HTTP 헤더에 추가
                .contentType(MediaType.APPLICATION_JSON) // 요청 본문이 JSON임을 표시
                .body(request) // 앞에서 만든 JSON 데이터를 요청 본문으로 설정
                .retrieve() // 요청을 실행하고 응답 처리 시작
                .body(String.class); // 응답 본문을 String으로 변환

        return result;
    }

    private GeminiReservationResponse parseReservations(String result) throws IOException {
        // Gemini의 전체 응답 JSON을 JsonNode로 변환
        JsonNode root = objectMapper.readTree(result);

        // candidates[0].content.parts[0].text에서 예약 JSON 문자열 추출
        // TODO: 빈 응답 처리
        //  - path()는 값이 없어도 예외 없이 빈 노드를 반환 → asText()가 ""이 됨
        //  - 그러면 다음 줄 readValue("")에서 MismatchedInputException 발생 (원인과 다른 위치에서 터짐)
        //  - 응답이 차단되거나 결과가 비면 text가 없을 수 있음
        //  → text가 비어 있으면 readValue 전에 명확한 예외로 먼저 막기
        String reservationJson = root.path("candidates")
                .path(0)
                .path("content")
                .path("parts")
                .path(0)
                .path("text")
                .asText();

        // Gemini가 실제로 답한 내용 확인용. 연락처·메모가 있어 DEBUG로만 출력 (운영 INFO에서는 안 찍힘)
        log.debug("Gemini 예약 추출 응답: {}", reservationJson);

        // 예약 JSON 문자열을 GeminiReservationResponse 객체로 변환
        return objectMapper.readValue(reservationJson, GeminiReservationResponse.class);
    }
}
