-- 시드 회원의 비밀번호는 모두 "password1!"의 BCrypt 해시다(로그인 테스트/k6/Postman 공용).
INSERT INTO members (id, name, email, password, created_at, updated_at)
VALUES (1, '홍길동', 'hong@test.com', '$2b$10$gG8RI5oSlg9GJhFiOC4qtO9lCC0TrtDoNUeSEN3jTL6QO8ObXTpz2', NOW(), NOW()),
       (2, '김철수', 'kim@test.com', '$2b$10$gG8RI5oSlg9GJhFiOC4qtO9lCC0TrtDoNUeSEN3jTL6QO8ObXTpz2', NOW(), NOW())
ON DUPLICATE KEY UPDATE name = VALUES(name), password = VALUES(password);

INSERT INTO points (id, member_id, balance, created_at, updated_at)
VALUES (1, 1, 50000, NOW(), NOW()),
       (2, 2, 50000, NOW(), NOW())
ON DUPLICATE KEY UPDATE balance = VALUES(balance);

INSERT INTO menus (id, name, price, status, created_at, updated_at)
VALUES (1, '아메리카노', 4500, 'ON_SALE', NOW(), NOW()),
       (2, '카페라떼', 5000, 'ON_SALE', NOW(), NOW()),
       (3, '카푸치노', 5000, 'ON_SALE', NOW(), NOW()),
       (4, '바닐라라떼', 5500, 'ON_SALE', NOW(), NOW()),
       (5, '단종메뉴', 4000, 'SOLD_OUT', NOW(), NOW())
ON DUPLICATE KEY UPDATE name = VALUES(name);
