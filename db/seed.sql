-- LOIS Management: initial seed data (MySQL 8.0)
-- Run once after schema.sql on an empty database.

SET NAMES utf8mb4;

START TRANSACTION;

-- 기본 케이크 종류
INSERT INTO cakes (id, flavor, flavor_code) VALUES
  (1, '가나슈', 'GANACHE'),
  (2, '모카', 'MOCHA'),
  (3, '바닐라', 'VANILLA'),
  (4, '레몬', 'LEMON'),
  (5, '딸기', 'STRAWBERRY'),
  (6, '초코딸기', 'CHOCOSTRAWBERRY'),
  (7, '티라미슈', 'TIRAMISU'),
  (8, '바치케', 'BASQUE'),
  (9, '커스텀', 'CUSTOM'),
  (10, '샤를로트', 'CHARLOTTE');

-- 맛·호수별 초기 재고
INSERT INTO cake_stocks (id, cake_id, cake_size, quantity) VALUES
  (1, 1, 1, 0),
  (2, 1, 2, 0),
  (3, 2, 1, 0),
  (4, 2, 2, 0),
  (5, 3, 1, 0),
  (6, 3, 2, 0),
  (7, 4, 1, 0),
  (8, 4, 2, 0),
  (9, 5, 1, 0),
  (10, 5, 2, 0),
  (11, 6, 1, 0),
  (12, 6, 2, 0),
  (13, 7, 1, 0),
  (14, 7, 2, 0),
  (15, 8, 1, 0),
  (16, 8, 2, 0),
  (17, 9, 1, 0),
  (18, 9, 2, 0),
  (19, 10, 1, 0),
  (20, 10, 2, 0);

-- 기본 예약 제한 정책
INSERT INTO reservation_policies (id, daily_max_limit, hourly_max_limit) VALUES
  (1, 100, 10);

COMMIT;
