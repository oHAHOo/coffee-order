INSERT INTO members (id, name, email, created_at, updated_at)
VALUES (1, '홍길동', 'hong@test.com', NOW(), NOW()),
       (2, '김철수', 'kim@test.com', NOW(), NOW())
ON DUPLICATE KEY UPDATE name = VALUES(name);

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
