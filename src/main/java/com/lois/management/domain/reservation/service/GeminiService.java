package com.lois.management.domain.reservation.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.lois.management.domain.reservation.dto.GeminiReservationResponse;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Service;
import org.springframework.web.client.RestClient;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.util.Base64;
import java.util.List;
import java.util.Map;

@Service
public class GeminiService {
    //RestClient : Spring에서 Gemini 서버로 HTTP 요청을 보내는 객체
    private final RestClient restClient;
    private final String apiKey;
    private final ObjectMapper objectMapper;

    public GeminiService(RestClient.Builder builder, ObjectMapper objectMapper, @Value("${gemini.api-key}") String apiKey) {
        // RestClient.Builder: 중첩 타입(nested type), RestClient라는 타입 안에 Builder라는 인터페이스가 선언
        // Map.Entry<String, Integer> entry; 이것도 중첩 타입이었음.
        // @Value: application.yml에 설정한 API Key를 가져오는 어노테이션

        this.restClient = builder.baseUrl("https://generativelanguage.googleapis.com").build();
        this.objectMapper = objectMapper;
        this.apiKey = apiKey;
    }

    // extract = 추출하다, 뽑아내다
    public GeminiReservationResponse extractReservations(MultipartFile image) throws IOException {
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
                    반드시 response 배열을 가진 JSON 객체로 반환해.
            
                    추출 규칙:
                    1. 사진에 명시되지 않은 정보는 추측하지 말고 null로 반환해.
                    2. 날짜에 일(day)만 적혀 있다면 month는 null로 반환해.
                    3. 케이크 사이즈가 명시되지 않았다면 cakeSize는 null로 반환해.
                    4. 날짜, 시간, 케이크 종류, 전화번호를 서로 혼동하지 마.
                    5. '결X'는 미결제를 의미하므로 isPaid는 false로 반환해.
                    6. note에는 결제 여부를 제외한 추가 요청사항만 기록해.
                    7. 취소선 등으로 취소가 명확하게 표시된 예약은 제외해.
            
                    각 예약에는 month, day, resTime, cakeFlavor, cakeSize,
                    contact, note, isPaid 필드를 포함해.
                    """
        );

        // 4. 프롬프트 + 이미지(사진 데이터)를 하나의 메시지로 구성
        Map<String, Object> content = Map.of(
                "parts", List.of(textPart, imagePart)
        );

        ///////////////////////////////

        // 1. 각 필드의 자료형 정의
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

        // 2. 예약 한 건의 필드 정의
        Map<String, Object> properties = Map.of(
                "month", integerField,
                "day", integerField,
                "resTime", stringField,
                "cakeFlavor", stringField,
                "cakeSize", integerField,
                "contact", stringField,
                "note", stringField,
                "isPaid", booleanField
        );

        // 3. 필수 필드 목록
        List<String> requiredFields = List.of(
                "month", "day", "resTime", "cakeFlavor",
                "cakeSize", "contact", "note", "isPaid"
        );

        // 4. 예약 한 건의 구조
        Map<String, Object> reservationSchema = Map.of(
                "type", "OBJECT",
                "properties", properties,
                "required", requiredFields
        );

        // 5. 예약 여러 건을 담는 배열 구조
        Map<String, Object> responseArray = Map.of(
                "type", "ARRAY",
                "items", reservationSchema
        );

        // 6. 최상위 객체의 필드 정의
        Map<String, Object> responseProperties = Map.of(
                "response", responseArray
        );

        // 7. 최종 응답 구조
        Map<String, Object> responseSchema = Map.of(
                "type", "OBJECT",
                "properties", responseProperties,
                "required", List.of("response")
        );

        // 8. Gemini 응답 설정
        Map<String, Object> generationConfig = Map.of(
                "responseMimeType", "application/json",
                "responseSchema", responseSchema
        );

        //////////////////////////

        // 5. 최종 요청 객체, Gemini API에서 contents는 배열(List) 형태로 받도록 정해져 있기 때문에 객체가 아닌 list로 객체 생성
        Map<String, Object> request = Map.of(
                "contents", List.of(content),
                "generationConfig", generationConfig
        );


        // Gemini API에 사진과 프롬프트를 함께 전송
        // 메서드 체이닝(Method Chaining): 앞 메서드가 반환한 객체에서 다음 메서드를 계속 호출하는 방식
        String result = restClient.post() // POST 요청 준비
                .uri("/v1beta/models/gemini-3.1-flash-lite-preview:generateContent") // 요청할 API 경로 지정
                .header("x-goog-api-key", apiKey) // API Key를 HTTP 헤더에 추가
                .contentType(MediaType.APPLICATION_JSON) // 요청 본문이 JSON임을 표시
                .body(request) // 앞에서 만든 JSON 데이터를 요청 본문으로 설정
                .retrieve() // 요청을 실행하고 응답 처리 시작
                .body(String.class); // 응답 본문을 String으로 변환

        // Gemini의 전체 응답 JSON을 JsonNode로 변환
        JsonNode root = objectMapper.readTree(result);

        // candidates[0].content.parts[0].text에서 예약 JSON 문자열 추출
        String reservationJson = root.path("candidates")
                .path(0)
                .path("content")
                .path("parts")
                .path(0)
                .path("text")
                .asText();

        // 예약 JSON 문자열을 GeminiReservationResponse 객체로 변환
        return objectMapper.readValue(reservationJson, GeminiReservationResponse.class);
    }

}
