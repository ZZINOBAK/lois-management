# 🥐 Lois Management
 
아르바이트 중인 카페의 케이크 예약·제작·픽업과 비품 발주 요청을 관리하는 웹 서비스입니다.<br>
기획부터 개발, 배포까지 혼자 진행했고, 2025년 12월부터 근무 시 사용하며 개선하고 있습니다.
 
- **운영 서비스**: https://lois-management.com
- **체험용 데모**: https://demo.lois-management.com
- **기간**: 2025.11 ~ 2026.01 (초기 개발), 2026.05 ~ 현재 (기능 및 성능 개선)
- **인원**: 1인 개발
 
<img width="700" alt="제작 관리 화면" src="https://github.com/user-attachments/assets/e464c924-40bd-4788-beb0-75b650b26c98" /><br>
*제작 관리 화면: 맛별 보유 수량과 예약을 비교해 제작이 필요한 수량을 보여줍니다.*

## 주요 기능
 
- **케이크 예약**: 예약 등록·수정, 픽업 시간순 목록 출력, 전화번호 뒷자리 검색
- **제작 관리**: 맛·호수별 제작 필요 수량 계산, 카드형 제작 화면
- **수기 예약 등록**: Gemini API로 예약지 사진에서 정보를 추출하고, 사람이 확인·수정한 뒤 등록
- **비품 관리**: 재고 부족 비품 목록을 문자로 발송 (Solapi)
- **실시간 동기화**: SSE로 여러 기기의 화면 갱신
- **인증·인가**: Spring Security, JWT, Google·Kakao 소셜 로그인
 
## 문제 해결
 
### 1. 제작 필요 수량이 실제와 맞지 않던 문제 (운영 문제)
 
- **문제**: A 예약용 케이크를 B 고객이 먼저 가져가면, B를 픽업 처리하기 위해 '제작 완료'로 바꿔야 했습니다. 이때 만들지 않은 케이크까지 보유 수량에 집계되어, 제작 필요 수량이 실제보다 적게 표시됐습니다.
- **원인**: 같은 종류의 케이크는 어느 고객에게나 판매할 수 있는데, 제작 상태를 예약 건마다 저장하고 있었습니다.
- **해결**: 예약에는 예약·픽업 상태만 남기고, 보유 수량은 `cake_stocks`에서 종류별로 관리했습니다.
- **결과**: `제작 필요 수량 = max(미픽업 예약 수량 - 보유 수량, 0)`으로 계산해 픽업 순서가 바뀌어도 제작 필요 수량의 정합성을 유지했습니다.
  
### 2. 전화번호 뒷자리 검색 성능 개선 (사전 검증)
 
- `LIKE '%뒷자리'` 조건은 인덱스를 효율적으로 활용하기 어려워, `contact_suffix` 컬럼과 인덱스를 추가했습니다.
- 예약 약 150만 건 기준 평균 응답 시간: **2,165ms → 45ms**
 
### 3. 동시 예약 시 초과 예약 방지 (사전 검증)
 
- `SELECT ... FOR UPDATE` 비관적 락을 적용하고, 동시 요청 300건 테스트에서 초과 예약 0건을 확인했습니다.
- synchronized, Atomic CAS 방식도 구현해 비교했습니다. 300건 전체 처리 시간 평균: **108ms → 28ms**
- 인메모리 방식은 서버가 한 대일 때만 유효합니다.
 
## 기술 스택
 
| 구분 | 기술 |
|---|---|
| Backend | Java 21, Spring Boot 3.5, Spring Security, MyBatis |
| Database | MySQL 8.0 |
| Frontend | Thymeleaf, HTMX, JavaScript |
| Infra | AWS EC2, Docker Compose, Nginx, GitHub Actions |
| External API | Gemini API, Solapi |
| Test | JUnit 5, k6 |
 
## 배포 구조
 
`main`에 push하면 GitHub Actions가 Docker 이미지를 빌드해 GHCR에 올리고,<br>
EC2에서 Docker Compose로 앱·MySQL·Nginx를 실행합니다.<br>
운영·데모 환경은 동일한 Docker 이미지를 사용하며,<br>
애플리케이션 컨테이너와 데이터베이스를 분리하여 운영합니다.
 
## AI 도구 활용
 
Codex와 Claude Code를 개발에 활용합니다. 작업 범위와 규칙은 [AGENTS.md](AGENTS.md)에 정리했고, 변경 내용은 git diff로 확인한 뒤 커밋합니다.
 
