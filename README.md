# 커피숍 주문 시스템 설계 문서 (SA)

> 이 문서는 ERD, API 명세, 설계 의도, 문제 해결 전략, 기술 선택 이유를 한 파일에 모두 담은 종합 설계 문서다. 스키마·API를 변경할 때 참고하는 원본 문서(`docs/ERD.md`, `docs/API_SPEC.md`)는 별도로 유지하되, 이 README만 읽어도 설계 전체를 파악할 수 있도록 관련 내용을 그대로 옮겨왔다.

## 목차

1. [ERD](#1-erd)
2. [API 명세](#2-api-명세)
3. [문제 해결 전략 — 동시성 관점](#3-문제-해결-전략--동시성-관점)
4. [데이터 일관성 관점](#4-데이터-일관성-관점)
5. [확장성 관점](#5-확장성-관점)
6. [기술 선택 이유](#6-기술-선택-이유)
7. [요구사항 반영 체크리스트](#7-요구사항-반영-체크리스트)
8. [트러블슈팅](#8-트러블슈팅)

---

## 1. ERD

```mermaid
erDiagram
    MEMBER ||--o| POINT : has
    MEMBER ||--o{ POINT_HISTORY : has
    MEMBER ||--o{ ORDERS : places
    ORDERS ||--o{ ORDER_ITEM : contains
    MENU ||--o{ ORDER_ITEM : referenced_by

    MEMBER {
        bigint id PK
        varchar name
        varchar email
        varchar password "BCrypt 해시"
        datetime created_at
        datetime updated_at
    }
    POINT {
        bigint id PK
        bigint member_id FK
        bigint balance
        datetime created_at
        datetime updated_at
    }
    POINT_HISTORY {
        bigint id PK
        bigint member_id FK
        varchar type "CHARGE, USE"
        bigint amount
        bigint balance_after
        datetime created_at
    }
    MENU {
        bigint id PK
        varchar name
        int price
        varchar status "ON_SALE, SOLD_OUT (내부용)"
        datetime created_at
        datetime updated_at
    }
    ORDERS {
        bigint id PK
        bigint member_id FK
        int total_price
        varchar status "PAID, CANCELLED"
        datetime ordered_at
    }
    ORDER_ITEM {
        bigint id PK
        bigint order_id FK
        bigint menu_id FK
        varchar menu_name_snapshot
        int price_snapshot
        int quantity
    }
```

### 1.1 전체 도메인 구성

| 도메인 | 주요 테이블 | 설명 |
|---|---|---|
| 회원 | `members` | 서비스 사용자 계정(회원가입/로그인 API, JWT 인증 포함) |
| 포인트 | `points`, `point_histories` | 회원 포인트 잔액(원장)과 충전/사용 이력 |
| 메뉴 | `menus` | 커피 메뉴 정보 |
| 주문 | `orders`, `order_items` | 주문과 주문에 담긴 메뉴 항목(가격 스냅샷 포함) |
| 데이터 전송 | 없음(Kafka 토픽) | 결제 커밋 직후 `order.paid` 토픽으로 이벤트 발행, 별도 컨슈머가 Mock API로 전송 |
| 인기 메뉴 | 없음(Redis ZSET) | RDB 테이블을 두지 않고, `popular:menu:{yyyyMMdd}` Redis Sorted Set에 결제 시점마다 실시간 누적 |

### 1.2 설계 의도

- **Point를 Member와 분리한 이유**: 포인트를 충전하거나 뺄 때 회원 정보 전체를 잠그지 않고, 포인트 정보만 따로 잠그기 위해서다.
- **PointHistory를 따로 둔 이유**: `Point.balance`는 "지금 얼마 있는지"만 보여주고, `PointHistory`는 "왜 그 금액이 됐는지" 기록을 남겨서 나중에 검증·복구할 수 있게 하기 위해서다.
- **OrderItem에 메뉴 이름·가격을 따로 저장한 이유**: 나중에 메뉴 가격이 바뀌어도 예전 주문 내역의 금액은 그대로 남아있어야 하기 때문이다.
- **Menu.status를 응답에는 안 보여주지만 DB에는 남겨둔 이유**: 메뉴 목록 API 응답에는 "메뉴ID, 이름, 가격" 3개만 필요하지만, 품절된 메뉴를 걸러내려면 DB 안에는 상태값이 있어야 하기 때문이다.
- **주문을 외부로 보내는 전용 테이블을 안 만든 이유**: 처음에는 만들려고 했는데, Kafka를 쓰기로 하면서 결제가 끝나자마자 Kafka로 바로 보내는 더 단순한 방식으로 바꿨다.
- **Member에 password를 추가한 이유**: 처음에는 회원가입/로그인이 범위 밖이라 memberId를 요청 파라미터로 그대로 신뢰했는데, 이게 "누구나 다른 사람 명의로 포인트를 차감/충전할 수 있는" 취약점이라는 걸 인지하고 JWT 인증을 도입했다.

### 1.3 공통 개발 원칙

**엔티티 기본 원칙**

- 모든 테이블의 PK는 `BIGINT` 기반 `id`를 사용한다.
- JPA 엔티티에서는 `@GeneratedValue(strategy = GenerationType.IDENTITY)`를 기본으로 사용한다.
- 생성일과 수정일을 모두 가진 엔티티(`members`, `points`, `menus`, `orders`)는 `BaseEntity`를 상속한다.
- `BaseEntity`는 현재 `created_at`, `updated_at`을 관리하며, 추후 소프트 삭제 정책이 확정되면 `deleted_at`을 추가할 수 있도록 확장 가능한 공통 엔티티로 둔다.
- 이력성 테이블(`point_histories`)은 `BaseEntity`를 상속하지 않고 필요한 시간 컬럼만 개별 매핑한다.
- 외래키 컬럼은 ERD 기준으로 유지하되, JPA 연관관계는 기본적으로 `@ManyToOne(fetch = FetchType.LAZY)`를 사용한다.
- 불필요한 양방향 연관관계는 만들지 않는다. 단, `Order -> OrderItem`은 아래 기준에 따라 예외적으로 양방향을 허용한다.
- 주문 항목의 메뉴명·가격은 주문 시점 값을 `order_items`에 스냅샷으로 저장하고, 이후 메뉴 가격 변경과 분리한다.

**Enum 관리 원칙**

DB에는 문자열로 저장한다(`@Enumerated(EnumType.STRING)`).

```java
public enum PointHistoryType { CHARGE, USE }
public enum MenuStatus { ON_SALE, SOLD_OUT }
public enum OrderStatus { PAID, CANCELLED }
```

### 1.4 테이블별 상세 설계

#### members

서비스 회원 정보를 저장한다. `POST /api/auth/signup`으로 회원을 생성하고 `POST /api/auth/login`으로 JWT Access Token을 발급받는다. 인증이 필요한 API(`POST /api/orders`, `POST /api/points/charge`)는 `memberId`를 요청 파라미터로 받지 않고, JWT 기반 `SecurityContext`(`@AuthenticationPrincipal`)에서 가져온다.

| 컬럼 | 타입 | 설명 |
|---|---|---|
| id | BIGINT | 회원 PK |
| name | VARCHAR(50) | 이름 |
| email | VARCHAR(100) | 이메일(식별용, 로그인 아이디로 사용) |
| password | VARCHAR(100) | BCrypt로 해시된 비밀번호(평문 저장 금지) |
| created_at | DATETIME | 생성일 |
| updated_at | DATETIME | 수정일 |

제약조건: `email`은 유니크해야 한다.

```sql
CREATE UNIQUE INDEX uk_members_email ON members(email);
```

#### points

회원의 현재 포인트 잔액을 저장하는 단일 원장(source of truth)이다. `members`와 분리해, 포인트 충전·차감 시 락 범위를 회원 전체 row가 아닌 `points` row 하나로 최소화한다.

| 컬럼 | 타입 | 설명 |
|---|---|---|
| id | BIGINT | 포인트 PK |
| member_id | BIGINT | 회원 ID |
| balance | BIGINT | 현재 잔액(1원 = 1P), 기본값 0 |
| created_at | DATETIME | 생성일 |
| updated_at | DATETIME | 수정일 |

비즈니스 규칙:
- 회원 1명당 `points` row는 1개만 존재한다(1:1).
- `balance`는 절대 음수가 될 수 없다. 차감 전 반드시 잔액을 검증한다.
- 잔액의 실제 값은 항상 `points.balance` 하나로만 판단한다. `point_histories`는 근거 기록용이며 잔액 계산에 관여하지 않는다.

```sql
CREATE UNIQUE INDEX uk_points_member ON points(member_id);
```

```sql
-- 충전(증가): 조건 없는 단순 가산이므로 UPDATE 한 줄로 처리
UPDATE points SET balance = balance + :amount WHERE member_id = :memberId;
```

```text
-- 차감(주문/결제 시 감소): Redis 분산락(1차) + DB 비관적 락(2차)
1. lock:point:{memberId} 키로 Redisson RLock.tryLock(waitTime, leaseTime) 시도
   - 실패 시 DB에 접근하지 않고 즉시 409 CONCURRENT_REQUEST 반환
2. 락 획득 성공 시 DB 트랜잭션 시작
3. points row에 SELECT ... FOR UPDATE (비관적 락, 2차 방어선)
4. 잔액 확인 (부족하면 롤백 후 402 INSUFFICIENT_POINT)
5. balance 차감, orders/order_items/point_histories 저장
6. 트랜잭션 커밋
7. finally 블록에서 Redisson 락 해제 (커밋 이후에 해제)
8. Kafka order.paid 토픽 발행 + Redis 인기메뉴 카운터 갱신 (트랜잭션 밖, best-effort)
```

#### point_histories

포인트 충전/사용 이력을 append-only로 기록한다. 감사, 디버깅, 잔액 검증용 로그이며 이 테이블에서 잔액을 계산하지 않는다.

| 컬럼 | 타입 | 설명 |
|---|---|---|
| id | BIGINT | 이력 PK |
| member_id | BIGINT | 회원 ID |
| type | ENUM(CHARGE, USE) | 충전/사용 구분 |
| amount | BIGINT | 변동 금액(양수) |
| balance_after | BIGINT | 변동 후 잔액 스냅샷 |
| created_at | DATETIME | 발생 시각 |

비즈니스 규칙: `points.balance`를 변경하는 모든 트랜잭션은 반드시 `point_histories`에 이력을 1건 남긴다. `balance_after`는 히스토리 합산과 실제 잔액이 어긋나는지 주기적으로 검증하는 배치의 기준값으로 사용할 수 있다.

#### menus

판매 중인 커피 메뉴 정보를 저장한다.

| 컬럼 | 타입 | 설명 |
|---|---|---|
| id | BIGINT | 메뉴 PK |
| name | VARCHAR(50) | 메뉴명 |
| price | INT | 가격 |
| status | ENUM(ON_SALE, SOLD_OUT) | 판매 상태(내부 필터링용) |
| created_at | DATETIME | 생성일 |
| updated_at | DATETIME | 수정일 |

비즈니스 규칙:
- 메뉴 목록 조회 API는 항상 `status = ON_SALE`인 메뉴만 반환하며, 응답에는 `id`, `name`, `price` 세 필드만 노출한다.
- 현재 요구사항에는 메뉴 등록/상태 변경 API가 없다. 값은 시드 데이터 또는 별도 관리 도구로만 바뀐다고 가정한다.
- 재고 개념은 두지 않는다(품절 여부만 존재). 재고 수량을 도입하면 `points`와 동일한 이중 락(Redis 분산락 + DB 비관적 락) 패턴을 `menus` row에 적용한다.

#### orders

결제가 완료된 주문을 저장한다.

| 컬럼 | 타입 | 설명 |
|---|---|---|
| id | BIGINT | 주문 PK |
| member_id | BIGINT | 주문한 회원 ID |
| total_price | INT | 총 결제 금액 |
| status | ENUM(PAID, CANCELLED) | 주문 상태 |
| ordered_at | DATETIME | 주문(결제) 시각 |

비즈니스 규칙:
- 주문은 결제(포인트 차감)까지 성공한 시점에만 생성된다. 결제 실패 시 주문 row 자체를 만들지 않는다(주문 생성과 결제를 하나의 트랜잭션으로 처리).
- `CANCELLED`는 현재 필수 API 범위에는 없으며, 향후 환불 기능 확장을 대비한 예약 상태다.

#### order_items

주문에 담긴 메뉴 항목을 저장한다. 메뉴명·가격은 주문 시점 스냅샷이다.

| 컬럼 | 타입 | 설명 |
|---|---|---|
| id | BIGINT | 주문 항목 PK |
| order_id | BIGINT | 주문 ID |
| menu_id | BIGINT | 메뉴 ID |
| menu_name_snapshot | VARCHAR(50) | 주문 시점 메뉴명 |
| price_snapshot | INT | 주문 시점 단가 |
| quantity | INT | 수량 |

비즈니스 규칙:
- 이후 `menus.price`가 바뀌어도 과거 주문의 `price_snapshot`은 변하지 않는다.
- 인기 메뉴 집계는 이 테이블의 `quantity` 값을 원본으로 하되, 실제 랭킹 조회는 아래 Redis ZSET에서 이루어진다. `order_items`는 필요 시 Redis 값을 검증·재계산할 수 있는 근거 데이터로 남아있다.

Redis 장애 복구, 데이터 정합성 점검 등에 쓸 수 있는 DB 기준 검증용 쿼리(평상시 API 응답 경로에서는 사용하지 않음):

```sql
SELECT oi.menu_id, SUM(oi.quantity) AS order_count
FROM order_items oi
JOIN orders o ON oi.order_id = o.id
WHERE o.status = 'PAID'
  AND o.ordered_at >= :from
GROUP BY oi.menu_id
ORDER BY order_count DESC
LIMIT 3;
```

### 1.5 메시징/캐시 설계 (Kafka 토픽 · Redis 키)

RDB 테이블은 아니지만, ERD의 데이터 흐름을 이해하려면 함께 봐야 하는 Kafka 토픽과 Redis 키 설계다.

#### order.paid (Kafka 토픽)

주문 내역을 데이터 수집 플랫폼(Mock API)으로 실시간 전송하기 위한 Kafka 토픽이다. RDB 테이블(아웃박스)을 두지 않는다.

| 항목 | 값 |
|---|---|
| 토픽명 | `order.paid` |
| 메시지 키 | `orderId` (문자열) — 프로듀서 재시도로 인한 중복 발행 시 컨슈머 멱등 처리용 |
| 메시지 값 | `{memberId, menuId, paidAmount}` (JSON) |
| 프로듀서 설정 | `acks=all`, `retries>0`, `enable.idempotence=true` |
| 실패 처리 | Spring Kafka 에러 핸들러로 재시도 → 최종 실패 시 `order.paid.DLT`(Dead Letter Topic)로 이동 |

비즈니스 규칙:
- 결제 트랜잭션이 커밋된 **직후**, 같은 요청 스레드에서 `KafkaTemplate.send("order.paid", orderId, payload)`를 호출한다. DB 트랜잭션에는 포함시키지 않는다.
- 발행이 실패해도 로그만 남기고 주문·결제 자체를 롤백하지 않는다. 결제 성공 여부와 전송 성공 여부를 완전히 분리한다.
- DB 커밋과 Kafka 발행이 원자적이지 않으므로(dual write), 극히 드물게 이벤트가 유실될 수 있다는 한계를 감수한다.
- Mock API 실제 호출은 이 토픽을 구독하는 별도 Consumer가 담당한다. Consumer는 stateless하게 설계해 인스턴스를 늘리는 것만으로 처리량을 확장한다.

#### popular:menu:{yyyyMMdd} (Redis ZSET)

인기 메뉴 랭킹을 위한 실시간 카운터다. RDB 테이블이 아니라 Redis Sorted Set으로 관리한다.

| 키 패턴 | 자료구조 | Member | Score |
|---|---|---|---|
| `popular:menu:{yyyyMMdd}` | ZSET | menuId | 해당 일자의 판매 수량 합계 |

- TTL: 생성 시 8일로 설정해 별도 삭제 배치 없이 자동 만료된다.
- 갱신: `order.paid` Kafka 토픽을 구독하는 별도 컨슈머(`PopluarMenuKafkaConsumer`)가 비동기로 `ZINCRBY popular:menu:{today} {quantity} {menuId}`를 호출한다. `ZINCRBY`는 Redis 단일 스레드 실행 모델 덕분에 원자적이라 별도 락이 필요 없다. (최초 설계는 결제 트랜잭션 커밋 직후 같은 요청 스레드에서 동기 호출하는 방식이었으나, 결제 흐름과 완전히 분리하고 Kafka 이벤트 기반 구조로 통일하기 위해 비동기 방식으로 변경했다.)
- 조회(`GET /api/menus/popular`): 최근 7일치 일별 키를 `ZUNIONSTORE`로 임시 키에 합산한 뒤 `ZREVRANGE`로 상위 3개를 추출한다. 임시 키는 TTL 10초로 짧게 두어 자동 정리한다.
- 상위 3개의 `menuId`로 `menus` 테이블을 `IN` 절 조회해 이름·가격을 채운다. 개수가 작아 이 조회는 항상 가볍다.
- 기간(7일)·개수(3개)는 API 쿼리 파라미터로 받지 않는다. `PopularMenuProperties` 같은 서비스 레이어 상수(`PERIOD_DAYS = 7`, `LIMIT = 3`)로 고정해, 클라이언트가 요구사항과 다른 값을 요청할 수 있는 여지를 애초에 없앤다.

정합성 정책:
- Redis 갱신 실패는 로그만 남기고 주문 자체를 롤백하지 않는다(결제 성공이 우선).
- 별도의 DB 재계산 배치는 두지 않고 Redis AOF(`appendfsync everysec`) 영속성에만 의존한다. 더 엄격한 정확성이 필요해지면 위의 검증용 쿼리로 주기적 재계산 배치를 추가할 수 있다.
- `order_items`가 최종 원본이고 Redis는 조회 성능을 위한 파생 데이터라는 점을 항상 유지한다.

### 1.6 ERD 기준 JPA 연관관계 방향

**기본 방향**

| 관계 | 권장 방향 | 이유 |
|---|---|---|
| Point -> Member | Point가 Member 참조 | 잔액 조회/락은 항상 회원 기준으로 시작 |
| PointHistory -> Member | PointHistory가 Member 참조 | 이력 조회는 회원 단위로 조회 |
| Order -> Member | Order가 Member 참조 | 주문 조회 시 주문자 식별 필요 |
| OrderItem -> Menu | OrderItem이 Menu 참조 | 집계 쿼리에서 menu_id 그룹핑 필요 |

**Order <-> OrderItem은 예외적으로 양방향 허용**

`Order`가 `List<OrderItem>`을 `@OneToMany(mappedBy = "order", cascade = CascadeType.ALL, orphanRemoval = true)`로 직접 들고 있는 양방향 구조를 허용한다.

이유:
- 채팅 메시지처럼 무한정 쌓이는 컬렉션이 아니라, 주문 1건당 항목 수가 적다(수십 개 이하).
- 주문 생성 시 항목들을 한 번에 저장/검증해야 해서 `cascade`가 유리하다.
- `Order`는 `OrderItem`의 애그리거트 루트이며, `OrderItem`은 `Order` 없이 단독으로 존재할 이유가 없다.

반대로 `point_histories`처럼 조회 패턴이 항상 자기 테이블에서 시작하고 부모 엔티티가 컬렉션을 들고 있을 이유가 없는 경우에는 단방향을 유지한다.

### 1.7 현재 ERD에서 보완하면 좋은 점

**반드시 반영 권장**

| 항목 | 이유 | 반영 여부 |
|---|---|---|
| `points.balance` NOT NULL, 기본값 0 | 신규 회원의 잔액 미존재 상태 방지 | 반영됨 (`Point.balance`에 `@Column(nullable = false)` + 기본값 `0L`) |
| `points(member_id)` unique | 회원당 포인트 row 1개 보장 | 반영됨 (`Point.member`의 `@JoinColumn(unique = true)`) |
| `orders(status, ordered_at)` index | Redis 장애 복구·검증용 DB 재계산 쿼리 성능 확보 | **미반영** — `Order` 엔티티에 해당 인덱스 애노테이션 없음 |

**선택 반영**

| 항목 | 판단 | 반영 여부 |
|---|---|---|
| `menus.stock_quantity` | 재고 개념을 도입할 때만 추가 | 미반영(의도된 상태 — 재고 개념 자체를 아직 안 씀) |
| `orders.cancelled_at` | 주문 취소/환불 기능을 구현할 때 추가 | 미반영(의도된 상태 — 취소/환불 기능 자체가 아직 없음) |
| `members.role` | 관리자 기능(메뉴 등록/상태 변경 API 등)이 필요해질 때 추가 | 미반영(의도된 상태 — 관리자 API 자체가 범위 밖) |

현재 단계에서는 과한 확장은 피한다. 핵심은 포인트 동시성, Kafka 기반 주문 이벤트 전송, 정확한 인기 메뉴 집계를 완성하는 것이다.

---

## 2. API 명세

### 2.0 공통 규칙

**공통 성공 응답**

```json
{
  "success": true,
  "message": "요청이 성공했습니다.",
  "data": {}
}
```

| 필드 | 타입 | 설명 |
|---|---|---|
| success | Boolean | `true` 고정 |
| message | String | 사람이 읽을 수 있는 성공 메시지 |
| data | Object \| Array | 실제 응답 데이터 |

**공통 에러 응답**

```json
{
  "success": false,
  "code": "ERROR_CODE",
  "message": "에러 메시지"
}
```

| 필드 | 타입 | 설명 |
|---|---|---|
| success | Boolean | `false` 고정 |
| code | String | 에러 코드. 각 API의 Error 표에 정의된 값 |
| message | String | 사람이 읽을 수 있는 에러 설명 |

모든 컨트롤러는 위 공통 응답 타입(`ApiResponse<T>`)으로 감싸서 반환한다. `@JsonInclude(NON_NULL)`로 사용하지 않는 필드(성공 시 `code`, 실패 시 `data`)는 자동 생략된다.

```java
@JsonInclude(JsonInclude.Include.NON_NULL)
public record ApiResponse<T>(boolean success, String message, T data, String code) {

    public static <T> ApiResponse<T> success(T data) {
        return new ApiResponse<>(true, "요청이 성공했습니다.", data, null);
    }

    public static <T> ApiResponse<T> error(String code, String message) {
        return new ApiResponse<>(false, message, null, code);
    }
}
```

`GlobalExceptionHandler`(`@RestControllerAdvice`)에서 비즈니스 예외를 잡아 `ApiResponse.error(code, message)`로 변환하고, 각 예외에 맞는 HTTP Status를 함께 매핑한다(예: `InsufficientPointException` → `402` + `INSUFFICIENT_POINT`).

**인증 헤더**

`POST /api/auth/signup`(회원가입), `POST /api/auth/login`(로그인), `GET /api/menus`, `GET /api/menus/popular`는 인증 없이 호출할 수 있다. 그 외 회원 식별이 필요한 API(`POST /api/points/charge`, `POST /api/orders`)는 로그인으로 발급받은 JWT Access Token을 아래 형식의 `Authorization` 헤더로 함께 보내야 한다.

```
Authorization: Bearer {accessToken}
```

이 헤더가 없거나 토큰이 유효하지 않으면(서명 불일치, 만료 등) `401 UNAUTHORIZED`를 응답한다. 이 API들의 요청 바디에는 `memberId` 필드를 두지 않는다 — 회원 식별은 토큰에서 추출한 값만 사용하고, 클라이언트가 보낸 값을 신뢰하지 않는다.

**주요 Enum**

```java
public enum PointHistoryType { CHARGE, USE }
public enum MenuStatus { ON_SALE, SOLD_OUT }
public enum OrderStatus { PAID, CANCELLED }
```

Enum은 모두 `@Enumerated(EnumType.STRING)`으로 DB에 문자열로 저장한다. API 응답에는 `MenuStatus`를 노출하지 않고(내부 필터링용), `OrderStatus`만 주문 응답의 `status` 필드로 노출한다.

**공통 에러 코드**

| Status | Code | 설명 | 해당 API |
|---|---|---|---|
| 500 | INTERNAL_SERVER_ERROR | 서버 내부 오류 | 전체 |
| 404 | MEMBER_NOT_FOUND | 존재하지 않는 회원 | 포인트 충전, 주문/결제 |

**API 목록**

| 기능 | Method | URL | 설명 |
|---|---|---|---|
| 회원가입 | POST | `/api/auth/signup` | `name`, `email`, `password`. 인증 불필요 |
| 로그인 | POST | `/api/auth/login` | `email`, `password` → JWT Access Token 발급. 인증 불필요 |
| 커피 메뉴 목록 조회 | GET | `/api/menus` | 파라미터 없이 항상 `ON_SALE` 메뉴만 반환, `page`/`size` 페이징. 인증 불필요 |
| 포인트 충전 | POST | `/api/points/charge` | `amount`(1원=1P). `Authorization: Bearer {accessToken}` 필요, 회원은 토큰에서 식별 |
| 커피 주문·결제 | POST | `/api/orders` | `items[{menuId, quantity}]`, 결제 성공 시 Kafka order.paid 토픽 발행. 인증 필요 |
| 인기 메뉴 목록 조회 | GET | `/api/menus/popular` | 최근 7일 TOP 3, Redis ZSET(`popular:menu:{yyyyMMdd}`) 집계. 인증 불필요 |

### 2.1 커피 메뉴 목록 조회

판매중(`ON_SALE`)인 커피 메뉴 목록을 조회한다. 상태(`status`)를 필터링하는 파라미터는 없고 항상 판매중 메뉴만 반환하며, `page`/`size`로 페이징할 수 있다.

- Method: `GET`
- Path: `/api/menus`
- Auth: 불필요

**Query Parameters**

| 필드 | 타입 | 필수 | 설명 |
|---|---|---|---|
| page | Integer | N | 0부터 시작하는 페이지 번호, 생략 시 0 |
| size | Integer | N | 페이지당 개수, 생략 시 20, 100 초과 시 100으로 고정 |

**Response**

```json
{
  "success": true,
  "message": "요청이 성공했습니다.",
  "data": [
    { "menuId": 1, "name": "아메리카노", "price": 4500 },
    { "menuId": 2, "name": "카페라떼", "price": 5000 }
  ]
}
```

| 필드 | 타입 | 설명 |
|---|---|---|
| menuId | Long | 메뉴 ID |
| name | String | 메뉴명 |
| price | Integer | 가격(원) |

**처리 정책**

- `menus.status = 'ON_SALE'`인 행만 조회한다. `SOLD_OUT` 메뉴는 목록에서 제외된다.
- 응답 필드는 `id`, `name`, `price` 세 개로 고정한다. `status`는 내부 필터링에만 쓰고 응답에 노출하지 않는다.
- 메뉴 등록/상태 변경 API는 현재 범위 밖이다. 값은 시드 데이터로만 채워진다고 가정한다.
- `page`가 음수이거나 없으면 0으로, `size`가 1 미만이거나 없으면 20으로, 100을 초과하면 100으로 보정한다. `id` 오름차순으로 정렬한다.

**Error**

| Status | Code | 설명 |
|---|---|---|
| 500 | INTERNAL_SERVER_ERROR | 서버 내부 오류 |

### 2.2 인기 메뉴 목록 조회

최근 7일 동안 가장 많이 팔린 메뉴 3개를 조회한다. 기간(7일)·개수(3개)는 요청으로 바꿀 수 없고 서비스 레이어 상수(`PERIOD_DAYS = 7`, `LIMIT = 3`)로 고정한다.

- Method: `GET`
- Path: `/api/menus/popular`
- Auth: 불필요

**Query Parameters**: 없음. 쿼리 파라미터로 기간·개수를 받지 않는다.

**Response**

```json
{
  "success": true,
  "message": "요청이 성공했습니다.",
  "data": [
    { "rank": 1, "menuId": 1, "name": "아메리카노", "orderCount": 152 },
    { "rank": 2, "menuId": 2, "name": "카페라떼", "orderCount": 98 },
    { "rank": 3, "menuId": 3, "name": "카푸치노", "orderCount": 61 }
  ]
}
```

| 필드 | 타입 | 설명 |
|---|---|---|
| rank | Integer | 순위(1~3) |
| menuId | Long | 메뉴 ID |
| name | String | 메뉴명 |
| orderCount | Long | 최근 7일간 판매 수량 합계(`order_items.quantity` SUM) |

**처리 정책**

- 최근 7일치 일별 Redis 키(`popular:menu:{yyyyMMdd}`)를 `ZUNIONSTORE`로 임시 키에 합산한 뒤 `ZREVRANGE`로 상위 3개를 추출한다. 임시 키는 TTL 10초로 자동 정리한다.
- 상위 3개의 `menuId`로 `menus` 테이블을 `IN` 절 조회해 이름을 채운다.
- Redis 갱신은 `order.paid` Kafka 토픽을 구독하는 별도 컨슈머(`PopluarMenuKafkaConsumer`)가 비동기로 `ZINCRBY`를 호출해 이루어진다. 원본 데이터는 `order_items`이며 Redis는 조회 성능을 위한 파생 데이터다.
- 결과가 3개 미만(주문 이력이 적은 경우)이면 있는 만큼만 반환한다. 빈 배열도 정상 응답이다.

**Error**

| Status | Code | 설명 |
|---|---|---|
| 500 | INTERNAL_SERVER_ERROR | 서버 내부 오류 |

### 2.3 포인트 충전

사용자 식별값과 충전 금액을 입력받아 포인트를 충전한다. 1원 = 1P 고정 환율로 적립된다.

- Method: `POST`
- Path: `/api/points/charge`
- Auth: 필요 (`Authorization: Bearer {accessToken}`)

**Request Body**

```json
{ "amount": 10000 }
```

| 필드 | 타입 | 필수 | 설명 |
|---|---|---|---|
| amount | Long | Y | 충전 금액(원, 1원=1P) |

충전할 회원은 요청 바디가 아니라 `Authorization` 헤더의 JWT에서 식별한다(`@AuthenticationPrincipal`).

**Validation**

| 필드 | 규칙 | 위반 시 |
|---|---|---|
| (인증) | 유효한 Access Token이어야 함 | `401 UNAUTHORIZED` |
| amount | null 불가, 0보다 커야 함 | `400 INVALID_AMOUNT` |

구현 참고: `amount`는 `PointChargeRequest`에 `@NotNull` Bean Validation을 걸어 두지만, null 여부만으로는 "0 이하"까지 잡을 수 없어 0 이하 여부는 여전히 `PointService.charge`가 수동으로 체크해 `400 INVALID_AMOUNT`로 응답한다.

**Response**

```json
{
  "success": true,
  "message": "요청이 성공했습니다.",
  "data": { "memberId": 1, "balance": 25000, "chargedAmount": 10000, "chargedAt": "2026-07-09T10:00:00" }
}
```

| 필드 | 타입 | 설명 |
|---|---|---|
| memberId | Long | 회원 ID |
| balance | Long | 충전 후 잔액 |
| chargedAmount | Long | 이번에 충전된 금액 |
| chargedAt | String(ISO-8601) | 충전 시각 |

**처리 정책**

- 별도 락 없이 `UPDATE points SET balance = balance + :amount WHERE member_id = :memberId` 원자적 UPDATE 한 줄로 처리한다. 조건 없는 단순 가산이라 DB가 자동으로 거는 row 락만으로 충분하다(Redisson·`SELECT ... FOR UPDATE` 불필요).
- 충전 성공 시 `point_histories`에 `type = CHARGE` 이력을 1건 반드시 남긴다.
- 잔액의 실제 값은 항상 `points.balance` 하나로만 판단한다. `point_histories`는 근거 기록용이며 잔액 계산에 관여하지 않는다.

**Error**

| Status | Code | 설명 |
|---|---|---|
| 400 | INVALID_AMOUNT | 충전 금액이 0 이하이거나 형식이 올바르지 않음 |
| 401 | UNAUTHORIZED | `Authorization` 헤더 누락 또는 토큰이 유효하지 않음 |
| 500 | INTERNAL_SERVER_ERROR | 서버 내부 오류 |

### 2.4 커피 주문·결제

사용자 식별값과 메뉴ID(+수량)를 입력받아 주문을 만들고 포인트로 결제한다. 결제가 끝나면 Kafka로 주문 정보를 발행해 외부 데이터 수집 시스템에 전달하고, 인기 메뉴 순위에 쓰이는 Redis Sorted Set도 함께 갱신한다.

- Method: `POST`
- Path: `/api/orders`
- Auth: 필요 (`Authorization: Bearer {accessToken}`)

**Request Body**

```json
{
  "items": [
    { "menuId": 1, "quantity": 2 }
  ]
}
```

| 필드 | 타입 | 필수 | 설명 |
|---|---|---|---|
| items | Array | Y | 주문 항목 목록(최소 1개) |
| items[].menuId | Long | Y | 메뉴 ID |
| items[].quantity | Integer | N | 수량, 생략 시 기본값 1 |

주문할 회원은 요청 바디가 아니라 `Authorization` 헤더의 JWT에서 식별한다(`@AuthenticationPrincipal`). 이 값이 Redis 락 키(`lock:point:{memberId}`)와 `MemberService.findByIdOrThrow` 조회에 그대로 쓰인다.

**Validation**

| 필드 | 규칙 | 위반 시 |
|---|---|---|
| (인증) | 유효한 Access Token이어야 함 | `401 UNAUTHORIZED` |
| items | null/빈 배열 불가 | `400 INVALID_REQUEST` |
| items[].menuId | null 불가 | `400 INVALID_REQUEST` |
| items[].menuId | 존재하는 메뉴여야 함 | `404 MENU_NOT_FOUND` |
| items[].menuId | `status = ON_SALE`이어야 함 | `409 MENU_SOLD_OUT` |
| items[].quantity | 1 이상 정수(생략 시 1) | `400 INVALID_REQUEST` |
| (잔액) | `points.balance` ≥ 주문 총액 | `402 INSUFFICIENT_POINT` |
| (락) | `lock:point:{memberId}` Redis 락 획득 성공 | `409 CONCURRENT_REQUEST` |

구현 참고: `items`(`@NotEmpty`), `items[].menuId`(`@NotNull`), `items[].quantity`(`@Min(1)`)는 `OrderItemRequest`/`OrderRequest`의 Bean Validation으로 컨트롤러 진입 시점에 걸러진다(`400 INVALID_REQUEST`). `MEMBER_NOT_FOUND`는 이론상 토큰의 memberId에 해당하는 회원이 조회 시점에 사라진 극히 드문 경우에만 발생하며(현재 회원 삭제 API는 없음), `MemberService.findByIdOrThrow`가 방어적으로 유지한다.

**Response**

```json
{
  "success": true,
  "message": "요청이 성공했습니다.",
  "data": {
    "orderId": 101,
    "status": "PAID",
    "totalPrice": 9000,
    "balanceAfter": 16000,
    "orderedAt": "2026-07-09T10:05:00",
    "items": [
      { "menuId": 1, "name": "아메리카노", "price": 4500, "quantity": 2 }
    ]
  }
}
```

| 필드 | 타입 | 설명 |
|---|---|---|
| orderId | Long | 주문 ID |
| status | String | 주문 상태(`PAID`) |
| totalPrice | Integer | 총 결제 금액 |
| balanceAfter | Long | 결제 후 잔여 포인트 |
| orderedAt | String(ISO-8601) | 주문(결제) 시각 |
| items | Array | 주문 항목 목록 |
| items[].menuId | Long | 메뉴 ID |
| items[].name | String | 메뉴명(주문 시점 스냅샷) |
| items[].price | Integer | 단가(주문 시점 스냅샷) |
| items[].quantity | Integer | 수량 |

**처리 흐름**

0. `JwtAuthenticationFilter`가 `Authorization` 헤더의 토큰을 검증해 memberId를 확정한다. 토큰이 없거나 유효하지 않으면 컨트롤러에 도달하기 전에 `401 UNAUTHORIZED`로 응답한다.
1. `lock:point:{memberId}` 키로 Redisson `RLock.tryLock(waitTime, leaseTime)` 시도. 실패 시 DB에 접근하지 않고 즉시 `409 CONCURRENT_REQUEST` 반환(1차 방어선).
2. 락 획득 성공 시 DB 트랜잭션 시작.
3. 메뉴 존재·`ON_SALE` 여부 확인, 총 결제 금액 계산.
4. `points` row에 `SELECT ... FOR UPDATE` 비관적 락(2차 방어선).
5. 잔액 확인. 부족하면 롤백 후 `402 INSUFFICIENT_POINT`.
6. 충분하면 `balance` 차감, `orders`/`order_items`(메뉴명·가격 스냅샷 포함)/`point_histories`(`type = USE`) 저장 후 커밋.
7. 커밋 완료 후(`finally`) Redisson 락 해제. 락은 반드시 커밋 이후에 해제한다.
8. 트랜잭션 밖에서 best-effort로 Kafka `order.paid` 토픽 발행(`{memberId, menuId, paidAmount}`, 키=`orderId`) + Redis `ZINCRBY popular:menu:{today} {quantity} {menuId}` 갱신. 두 작업 모두 실패해도 로그만 남기고 주문은 롤백하지 않는다.

**처리 정책**

- 주문 생성과 결제(포인트 차감)는 하나의 트랜잭션으로 묶는다. 결제 실패 시 주문 row 자체를 만들지 않는다.
- `order_items`에는 메뉴명·가격을 항상 스냅샷으로 저장한다. 이후 메뉴 가격이 바뀌어도 과거 주문 금액은 변하지 않는다.
- Kafka 발행과 Redis 갱신은 결제 성공 여부와 완전히 분리된 best-effort 작업이다. 실패해도 주문·결제 응답에는 영향을 주지 않는다.
- 재고 개념은 없다(품절 여부만 존재). `SOLD_OUT` 메뉴만 주문을 막는다.

**Error**

| Status | Code | 설명 |
|---|---|---|
| 400 | INVALID_REQUEST | `items`가 비어있거나 형식이 올바르지 않음 |
| 401 | UNAUTHORIZED | `Authorization` 헤더 누락 또는 토큰이 유효하지 않음 |
| 402 | INSUFFICIENT_POINT | 포인트 잔액 부족 |
| 404 | MEMBER_NOT_FOUND | 토큰의 회원이 조회 시점에 존재하지 않음(극히 드문 방어적 케이스) |
| 404 | MENU_NOT_FOUND | 존재하지 않는 메뉴 |
| 409 | MENU_SOLD_OUT | 품절된 메뉴 주문 시도 |
| 409 | CONCURRENT_REQUEST | Redis 분산락 획득 실패(동시 요청, 재시도 필요) |
| 500 | INTERNAL_SERVER_ERROR | 서버 내부 오류 |

### 2.5 회원가입

이름·이메일·비밀번호를 입력받아 회원을 생성한다. 비밀번호는 BCrypt로 해시해서 저장하고, 응답에는 절대 포함하지 않는다. 가입과 동시에 잔액 0P인 포인트 원장(`points`)도 함께 만든다.

- Method: `POST`
- Path: `/api/auth/signup`
- Auth: 불필요

**Request Body**

```json
{ "name": "홍길동", "email": "hong@test.com", "password": "password1!" }
```

| 필드 | 타입 | 필수 | 설명 |
|---|---|---|---|
| name | String | Y | 이름(최대 50자) |
| email | String | Y | 이메일(형식 검증, 최대 100자, 로그인 아이디로 사용) |
| password | String | Y | 비밀번호(8~100자, 평문으로 전송하되 저장은 BCrypt 해시로만) |

**Validation**

| 필드 | 규칙 | 위반 시 |
|---|---|---|
| name | 공백 불가, 50자 이하 | `400 INVALID_REQUEST` |
| email | 공백 불가, 이메일 형식, 100자 이하 | `400 INVALID_REQUEST` |
| password | 공백 불가, 8~100자 | `400 INVALID_REQUEST` |
| email | 이미 가입된 이메일이면 안 됨 | `409 DUPLICATE_EMAIL` |

**Response**

```json
{
  "success": true,
  "message": "요청이 성공했습니다.",
  "data": { "memberId": 3, "name": "홍길동", "email": "hong@test.com" }
}
```

| 필드 | 타입 | 설명 |
|---|---|---|
| memberId | Long | 생성된 회원 ID |
| name | String | 이름 |
| email | String | 이메일 |

**Error**

| Status | Code | 설명 |
|---|---|---|
| 400 | INVALID_REQUEST | 요청 필드 형식이 올바르지 않음 |
| 409 | DUPLICATE_EMAIL | 이미 사용 중인 이메일 |
| 500 | INTERNAL_SERVER_ERROR | 서버 내부 오류 |

### 2.6 로그인

이메일·비밀번호로 인증하고 JWT Access Token을 발급한다. Refresh Token은 발급하지 않으며(범위 밖), 토큰이 만료되면 다시 로그인해야 한다. 로그아웃 API도 없다 — 클라이언트가 토큰을 폐기하는 것으로 충분하다고 보고 서버 측 블랙리스트는 두지 않는다.

- Method: `POST`
- Path: `/api/auth/login`
- Auth: 불필요

**Request Body**

```json
{ "email": "hong@test.com", "password": "password1!" }
```

| 필드 | 타입 | 필수 | 설명 |
|---|---|---|---|
| email | String | Y | 이메일 |
| password | String | Y | 비밀번호 |

**Validation**

| 필드 | 규칙 | 위반 시 |
|---|---|---|
| email, password | 공백 불가 | `400 INVALID_REQUEST` |
| (자격증명) | 이메일이 존재하고 비밀번호가 일치해야 함 | `401 INVALID_CREDENTIALS` |

이메일이 존재하지 않는 경우와 비밀번호가 틀린 경우를 같은 코드/메시지로 응답한다. 어느 쪽이 틀렸는지 알려주면 이메일 존재 여부가 노출되기 때문이다.

**Response**

```json
{
  "success": true,
  "message": "요청이 성공했습니다.",
  "data": { "accessToken": "eyJhbGciOiJIUzI1NiJ9...", "tokenType": "Bearer", "expiresIn": 3600 }
}
```

| 필드 | 타입 | 설명 |
|---|---|---|
| accessToken | String | JWT Access Token |
| tokenType | String | 고정값 `Bearer` |
| expiresIn | Long | 만료까지 남은 시간(초) |

**처리 정책**

- HS256으로 서명하고, subject(`sub`)에 memberId를 담는다. 만료 시간은 `jwt.expiration` 설정값(기본 1시간)을 따른다.
- Access Token만 발급한다. Refresh Token, 토큰 재발급 API, 서버 측 로그아웃/블랙리스트는 이번 범위에 포함하지 않는다(과제 범위에 맞춘 단순화, 필요해지면 Redis 기반 블랙리스트로 확장 가능).

**Error**

| Status | Code | 설명 |
|---|---|---|
| 400 | INVALID_REQUEST | 요청 필드 형식이 올바르지 않음 |
| 401 | INVALID_CREDENTIALS | 이메일이 존재하지 않거나 비밀번호가 틀림 |
| 500 | INTERNAL_SERVER_ERROR | 서버 내부 오류 |

---

## 3. 문제 해결 전략 

### 3.1 "서버가 여러 대"라는 조건이 설계에 미치는 영향

서버가 한 대가 아니라 여러 대 동시에 떠 있다고 가정한다. 그래서 자바 코드 안에서만 통하는 락(`synchronized`, `ReentrantLock`)은 쓸 수 없다. 서버 A에서 락을 걸어도 서버 B는 그 사실을 모르기 때문이다. 그래서 모든 서버가 공통으로 볼 수 있는 곳(DB, Redis)을 기준으로 락을 걸어야 한다.

사실 DB 락 하나만으로도 여러 서버 문제는 풀 수 있다. 그런데도 이번 설계에서는 **Redis 락을 앞에 하나 더 두고, DB 락을 그 뒤에 두는 이중 구조**로 만들었다. 이유는 두 가지다.

1. **DB 커넥션을 아끼기 위해서**: DB 락은 기다리는 동안에도 커넥션(연결)을 계속 붙잡고 있는다. 같은 사람이 결제를 여러 번 누르면 대기 중인 요청들이 커넥션을 다 차지해서, 다른 정상적인 요청까지 느려질 수 있다. Redis 락을 앞에 두면 중복 요청 대부분이 DB 커넥션을 열기도 전에 걸러진다.
2. **Redis 락만 믿기는 불안해서**: Redis 서버에 문제가 생기거나, 락을 쥐고 있던 서버가 잠깐 멈추면, 락이 원래 있어야 할 시간보다 일찍 풀려버릴 수 있다. 이러면 두 요청이 동시에 통과해버릴 위험이 이론적으로 있다. 포인트처럼 돈과 관련된 부분은 이 위험을 그냥 넘어갈 수 없다.

그래서 Redis 락은 "대부분의 중복 요청을 빠르게 걸러내는 1차 방어선", DB 락은 "진짜 데이터를 바꾸는 순간 최종적으로 안전을 보장하는 2차 방어선"으로 역할을 나눴다. Redis 락이 어쩌다 실패해서 두 요청이 같이 통과해도, DB 락이 순서를 강제로 맞춰주기 때문에 포인트가 이중으로 깎이는 일은 없다.

### 3.2 락이 실제로 필요한 곳은 어디인가

**1) 포인트 충전 (잔액 증가) — 별도 락이 필요 없음**

단순히 더하기만 하는 연산이라 `UPDATE point SET balance = balance + :amount` 한 줄로 처리한다.

- DB가 이 한 줄을 실행하는 동안 자동으로 그 row에 락을 걸어주기 때문에, 우리가 따로 락 코드(Redisson, `SELECT ... FOR UPDATE`)를 짤 필요가 없다.
- 낙관적 락이든 비관적 락이든 "값을 읽고 판단하는" 단계가 있어야 의미가 있는데, 충전은 그런 단계가 없어서 둘 다 필요 없다.
- 여러 충전 요청이 동시에 와도 DB가 한 건씩 순서대로 처리해서 다 반영된다. 값이 사라지는 일은 없다.

**2) 포인트 차감 (주문·결제 시 잔액 감소) — Redis 락 + DB 락 이중 구조**

"잔액이 충분한지 확인한 다음에만 차감"하는 조건부 연산이라, 확인과 차감 사이에 다른 요청이 끼어들 수 있는 문제(TOCTOU)가 있다. 같은 회원이 중복 클릭을 하거나 여러 기기에서 동시에 주문하면 실제로 벌어질 수 있는 일이다.

처리 순서:
1. `lock:point:{회원ID}`라는 이름으로 Redis 락을 먼저 잡는다. 못 잡으면 DB까지 가지 않고 바로 `409 CONCURRENT_REQUEST` 에러를 돌려준다.
2. 락을 잡았으면 DB 트랜잭션을 시작하고, 그 회원의 포인트 row에 `SELECT ... FOR UPDATE`로 DB 락도 건다(2차 방어선).
3. 잔액이 충분한지 확인한다. 부족하면 되돌리고 `402 INSUFFICIENT_POINT` 에러를 돌려준다.
4. 충분하면 포인트를 깎고, 주문·주문항목·이력을 저장한 뒤 커밋한다.
5. 마지막으로 Redis 락을 푼다. **커밋이 끝난 다음에 풀어야** "락은 풀렸는데 아직 커밋 전"인 찰나에 다른 요청이 옛날 잔액을 보는 일을 막을 수 있다.

락을 얼마나 오래 쥐고 있을지(`leaseTime`)를 정해두지 않으면, 락을 쥔 서버가 살아있는 동안 Redisson이 알아서 시간을 계속 늘려준다(Watchdog). 그래서 트랜잭션이 예상보다 오래 걸려도 락이 중간에 풀리는 사고를 줄인다.

**3) 메뉴 재고 (지금은 없음, 나중에 추가한다면)**

지금 요구사항에는 재고 개념이 없어서 메뉴는 무제한으로 팔 수 있다고 가정했다(품절 여부만 존재). 나중에 재고 수량을 추가한다면, 포인트 차감과 똑같은 방식(Redis 락 → DB 락 → 확인·차감)을 메뉴에도 적용하면 된다. 인기 메뉴 하나에 여러 사람이 동시에 몰릴 수 있어서 포인트보다 경합이 더 심할 수 있는데, 이럴 때일수록 Redis 락으로 미리 걸러주는 게 유리하다.

**4) 인기 메뉴 집계 — Redis Sorted Set**

처음에는 "주문마다 메뉴별 판매량 카운터를 +1" 하는 방식을 생각했지만, 인기 메뉴 하나에 쓰기가 몰려서 그 데이터 하나가 병목이 되는 문제(hot row)가 있었다. 그다음엔 조회할 때마다 주문 데이터를 직접 계산하는 방식을 썼는데, 정확하긴 해도 트래픽이 많아지면 매번 계산하느라 느려질 수 있었다. 그래서 최종적으로는 Redis의 정렬된 자료구조(Sorted Set)를 쓴다.

- **왜 락 없이도 정확한가**: Redis는 명령을 한 번에 하나씩만 처리한다(단일 스레드). 그래서 숫자를 더하는 명령(`ZINCRBY`)을 여러 서버가 동시에 호출해도 항상 정확하게 더해진다.
- **언제 갱신하나**: 결제가 끝나자마자 곧바로 Redis에 판매 수량을 더한다. 이 작업이 실패해도 주문은 이미 끝난 뒤라서, 주문을 취소하지 않고 로그만 남긴다.
- **완벽하진 않다**: 결제 직후 바로 갱신하기 때문에 거의 실시간으로 정확하지만, DB 저장과 한 몸(트랜잭션)이 아니라서 아주 드물게 "주문은 성공했는데 Redis 반영만 실패"하는 경우가 이론적으로 있을 수 있다. 이걸 완벽히 막으려면 DB 원본과 Redis ZSET을 대조해서 카운트를 다시 맞추는 재계산 배치가 있어야 하는데, 그건 만들지 않았고 Redis 자체의 저장 기능(AOF)에 맡기기로 했다.
- **7일치 데이터 관리**: 하루 단위로 키를 나눠서 저장하고, 8일이 지나면 자동으로 사라지게 뒀다. 조회할 때는 최근 7일치를 합쳐서 상위 3개를 뽑는다.

### 3.3 정리

| 지점 | 연산 특성 | 선택 전략 | 이유 |
|---|---|---|---|
| 포인트 충전 | 단순 더하기, 조건 없음 | DB 원자적 UPDATE | DB가 자동으로 걸어주는 row 락만으로 충분 |
| 포인트 차감(결제) | 확인 후 차감(조건 있음) | Redis 락(1차) + DB 락(2차) | Redis 락으로 대부분 빠르게 거르고, DB 락이 최종 안전 보장 |
| 메뉴 재고(나중에 추가 시) | 확인 후 차감(조건 있음) | Redis 락(1차) + DB 락(2차) | 포인트 차감과 같은 이유, 경합이 더 클 수 있음 |
| 인기 메뉴 집계 | 실시간 집계, 정확해야 함 | Redis Sorted Set(`ZINCRBY`) | 락 없이도 정확 + 결제 직후 갱신이라 거의 실시간 |

### 3.4 주문 내역 실시간 전송 — Kafka로 처리한 이유

**요구사항**: 주문/결제가 끝나면 회원ID, 메뉴ID, 결제금액을 외부 데이터 수집 시스템으로 실시간 전송해야 한다.

**문제**: 결제하는 도중에 외부 API를 직접 호출하면, 그 외부 시스템이 느리거나 멈췄을 때 커피 주문 자체가 실패해버린다. 부가 기능 때문에 핵심 기능이 죽으면 안 된다.

**검토한 방법**:
1. **결제 중에 바로 호출**: 간단하지만 위 문제 그대로라 제외.
2. **아웃박스 패턴**: 주문 트랜잭션 안에서 "보낼 내용"을 아웃박스 테이블에 함께 저장해두고, 일정 주기(예: 수 초 간격)로 실행되는 스케줄러(배치 작업)가 아직 발송하지 않은 레코드를 조회해서 외부 API를 호출한 뒤 발송 완료로 표시하는 방식. DB 저장과 외부 전송이 분리되어 안전하지만, 이 스케줄러(폴링 배치)를 별도로 구현·배포하고 재시도·발송 상태 관리까지 직접 운영해야 하는 부담이 있다.
3. **Kafka로 바로 발행**: 결제가 끝나자마자 Kafka에 메시지를 보낸다. 같은 애플리케이션 안에서 동작하는 Kafka Consumer(리스너)가 그 메시지를 받아 실제로 외부 API를 호출한다.

**선택: 3) Kafka로 바로 발행.** 구조가 훨씬 단순해진다. 다만 DB 저장과 Kafka 전송이 한 덩어리(트랜잭션)가 아니기 때문에, 아주 드물게 "DB 저장은 끝났는데 Kafka로 보내기 직전에 우리 서버가 죽는" 경우 그 주문 1건의 정보가 안 보내질 수 있다.

이 위험을 감수한 이유는 두 가지다.
- 여기서 보내는 건 결제 자체가 아니라 통계용 데이터라서, 100% 안 놓치는 것보다 구조를 단순하게 유지하는 편이 낫다고 판단했다. (인기 메뉴 Redis 카운터도 완벽한 재계산 장치 없이 AOF에만 맡기기로 한 것과 같은 종류의 트레이드오프다.)
- Kafka 프로듀서 설정(`acks=all` + `retries` + `enable.idempotence=true`)으로 "보내다가 실패할 확률" 자체를 최대한 낮췄다. 재시도 때문에 같은 메시지가 중복으로 발행되더라도, `orderId`를 메시지 키로 사용해 받는 쪽에서 중복을 걸러낼 수 있다.

Kafka로 받은 메시지를 외부 API로 보내다가 실패하면, 1초 간격으로 2번 재시도하고 그래도 안 되면 별도 보관함(Dead Letter Topic)에 모아뒀다가 나중에 따로 확인한다. Producer와 Consumer 모두 상태를 갖지 않아서, 서버 인스턴스를 늘리는 것만으로 자연스럽게 처리량을 늘릴 수 있다.

### 3.5 CI — 자동 검증을 도입한 이유

이 프로젝트는 Redis 분산락 + DB 비관적 락 이중 구조, JWT 인증처럼 사람이 눈으로 리뷰하는 것만으로는 회귀를 잡기 어려운 로직이 많다. 동시성 버그는 로컬에서 우연히 안 재현되다가 나중에 실서비스에서 터지는 경우가 많고, 인증 관련 코드는 한 줄만 잘못 바꿔도 인가 우회로 이어질 수 있다. 그래서 커밋마다 사람이 수동으로 테스트를 돌리는 데 의존하지 않고, `push`/`PR` 시점에 항상 같은 조건으로 빌드·테스트가 돌아가게 만드는 것을 목표로 CI를 먼저 붙였다.

**왜 GitHub Actions인가**: 별도의 CI 서버(Jenkins 등)를 직접 구축·운영하려면 그 서버 자체의 유지보수 비용이 든다. 이미 GitHub에 저장소를 두고 있어서 추가 인프라 없이 바로 쓸 수 있고, 이 프로젝트 규모(개인 과제, 낮은 빈도의 push/PR)에서는 무료 러너 사용량 한도 안에서 충분히 돌아간다는 점에서 GitHub Actions를 택했다.

**실행 내용**: `push`/`PR`(dev, master) 시 `.github/workflows/ci.yml`이 GitHub Actions의 무료 러너에서 `gradle build`(테스트 포함, Testcontainers로 MySQL을 실제로 띄워서 검증)를 실행한다. H2 같은 인메모리 DB 대신 Testcontainers로 실제 MySQL을 띄우는 이유는, 락(`SELECT ... FOR UPDATE`)이나 유니크 제약 위반 같은 DB 벤더별 동작 차이를 로컬 개발 DB와 최대한 동일한 조건에서 검증하기 위해서다.

**CD를 하지 않은 이유**: 실제 서버로의 배포(CD)는 검토했으나, Kafka 3-broker + Redis + MySQL + 앱을 함께 띄우기엔 감당할 만한 비용의 서버 사양이 마땅치 않아 범위에서 제외했다. 배포가 필요해지면 `docker-compose.prod.yml`(mysql/app 서비스 오버레이) + SSH 기반 GitHub Actions CD를 다시 구성하는 방식을 후보로 남겨둔다.

### 3.6 인증/인가

**세션 대신 JWT를 택한 이유**: 여러 대의 서버가 동시에 떠 있다고 가정하는 설계다. 세션 기반 인증을 쓰면 로그인한 서버와 이후 요청을 받는 서버가 다를 때 세션을 공유할 방법(Redis 세션 클러스터링 등)이 따로 필요하다. JWT는 토큰 자체에 회원 식별 정보가 서명된 채로 들어있어서, 어느 서버가 요청을 받아도 토큰만 검증하면 되는 무상태(stateless) 구조를 만들 수 있다. 이미 Redis를 분산락 용도로 쓰고 있긴 하지만, 세션 저장까지 그 위에 얹기보다는 서버를 완전히 무상태로 유지하는 쪽을 택했다.

**JWT를 직접 파싱하는 필터만 두지 않고 Spring Security를 함께 쓴 이유**: 토큰 검증 자체는 필터 하나로도 구현할 수 있지만, 그것만으로는 "어떤 경로가 인증을 요구하는지", "인증 실패 시 401을 응답할지 403을 응답할지"를 코드 곳곳에 흩어서 직접 관리해야 한다. Spring Security를 쓰면 `SecurityConfig`의 `authorizeHttpRequests` 한곳에서 경로별 인증 요구 여부를 선언적으로 관리할 수 있고, `AuthenticationEntryPoint`/`AccessDeniedHandler`처럼 인증·인가 실패를 분리해서 처리하는 표준 확장점을 그대로 활용할 수 있다. `JwtAuthenticationFilter`는 "토큰에서 회원을 식별해 `SecurityContext`에 채워 넣는 것"까지만 담당하고, 그 뒤의 인가 판단은 프레임워크에 맡기는 구조를 택했다.

**memberId를 SecurityContext에서만 가져오는 구조**: `POST /api/orders`, `POST /api/points/charge`의 요청 DTO(`OrderRequest`, `PointChargeRequest`)에서 `memberId` 필드를 아예 제거했다. 컨트롤러는 `@AuthenticationPrincipal`로 인증된 회원 정보(`CustomUserDetails`)만 받고, 거기서 꺼낸 `memberId`를 서비스로 넘긴다. 클라이언트가 요청 바디에 `memberId`를 아무리 다르게 보내도 무시되고, 항상 토큰의 주인 기준으로만 처리된다.

**인증 실패를 GlobalExceptionHandler가 못 잡는 이유**: `GlobalExceptionHandler`(`@RestControllerAdvice`)는 Spring MVC의 `DispatcherServlet`이 컨트롤러를 호출한 다음 단계에서만 동작한다. 그런데 토큰 검증은 그보다 앞선 서블릿 필터(`JwtAuthenticationFilter`) 단계에서 일어나기 때문에, 여기서 인증이 실패해도 `@RestControllerAdvice`는 그 예외를 볼 기회가 없다. 그래서 `JwtAuthenticationEntryPoint`(401)와 `JwtAccessDeniedHandler`(403)를 필터 체인에 별도로 등록해서, `GlobalExceptionHandler`가 만드는 것과 같은 형태의 `ApiResponse` JSON을 필터 단계에서 직접 작성하도록 했다.

`JwtAuthenticationFilter` 자체는 토큰이 없거나 유효하지 않아도 예외를 던지지 않고 그냥 다음 필터로 넘긴다. 최종적으로 401을 내릴지 말지는 `SecurityConfig`의 `authorizeHttpRequests` 설정(어떤 경로가 인증을 요구하는지)이 결정하고, 인증이 안 된 상태로 보호된 경로에 닿으면 그때 `JwtAuthenticationEntryPoint`가 401을 응답한다.

### 3.7 부하/동시성 테스트에 k6를 선택한 이유

**JUnit 동시성 테스트만으로는 부족한 부분**: `OrderConcurrencyTest`는 같은 JVM 안에서 `ExecutorService`로 스레드를 띄워 `OrderService`를 직접 호출하는 방식이라, "포인트가 이중 차감되지 않는다"는 로직 자체의 정확성은 증명하지만 실제 HTTP 요청·커넥션 풀·톰캣 스레드까지 포함한 환경에서 락 경합이 어느 시점부터 시작되는지, VU(가상 사용자)를 얼마나 늘려야 `409 CONCURRENT_REQUEST` 비율이 눈에 띄게 늘어나는지는 알 수 없다. 그래서 실제로 HTTP를 통해 부하를 주는 별도 도구가 필요했다.

**402/409를 "실패"가 아니라 "정상"으로 다룰 수 있는 점**: `http.setResponseCallback(http.expectedStatuses(200, 201, 402, 409))`로 잔액 부족·락 경합 응답을 정상 범위로 지정하고, `check()`로 "201/402/409 중 하나인지"를 직접 검증한다. `ab`나 `wrk` 같은 단순 벤치마크 도구는 2xx 외의 응답을 전부 에러로 집계해서, 이 프로젝트처럼 409가 의도된 설계인 시나리오를 정상적으로 표현하기 어렵다.

---

## 4. 데이터 일관성 관점

- 주문 API는 "메뉴 확인 → 포인트 차감 → 주문 저장 → 이력 저장 → 커밋"까지를 하나의 트랜잭션으로 묶어서, 중간에 하나라도 실패하면 전체를 되돌린다.
- 포인트 잔액은 무조건 `Point.balance` 하나만 보고 판단하고, `PointHistory`는 그 변화가 왜 생겼는지 기록만 남긴다.
- 주문할 때의 메뉴 이름·가격을 따로 저장해서, 나중에 메뉴 가격이 바뀌어도 예전 주문 금액은 그대로 남는다.
- Kafka로 보내는 작업은 주문 성공 여부와 완전히 별개다. 실패해도 주문은 그대로 유지된다. 다만 아주 드물게 유실될 수 있다는 한계는 감수한다.
- Redis에 쌓는 인기 메뉴 숫자도 마찬가지다. Redis 갱신이 실패해도 주문 자체는 문제없다. 진짜 원본 데이터는 항상 DB(`order_items`)이고, Redis는 빠른 조회를 위한 복사본이라는 점을 분명히 한다.

## 5. 확장성 관점

- 메뉴 목록은 자주 안 바뀌니까 Redis 같은 저장소로 조회 캐시를 붙이기 좋다. 인기 메뉴는 Redis 덕분에 트래픽이 늘어도 DB에 부담을 안 주고 빠르게 조회할 수 있고, 서버를 늘려도 별다른 조정 없이 잘 버틴다.
- 포인트·주문 데이터는 회원ID로 딱 나뉘어 있어서, 나중에 트래픽이 많아지면 회원ID 기준으로 서버를 나누기(샤딩) 쉽다.
- 주문 정보를 Kafka로 보내는 부분은 Kafka의 파티션과 여러 대의 Consumer로 자연스럽게 늘릴 수 있다. 나중에 다른 시스템이 같은 정보가 필요하면, Consumer만 하나 더 추가하면 된다.

## 6. 기술 선택 이유

- **Java + Spring Boot**: 트랜잭션 관리, DB 락 적용 같은 기능을 코드 몇 줄로 쉽게 쓸 수 있어서 동시성 문제를 다루기에 잘 맞는다.
- **MySQL**: 주문·결제처럼 정확성이 중요한 부분은 트랜잭션과 락을 기본으로 지원하는 관계형 DB가 적합하다.
- **Apache Kafka**: 주문 정보를 외부로 실시간 전송하는 데 쓴다. 별도 저장 테이블 없이 결제 직후 바로 발행하는 단순한 구조를 택했고, 설정값(`acks=all`, 재시도, 멱등성)으로 신뢰성을 최대한 높였다. 완벽하진 않지만, 통계용 데이터라서 감수할 만한 트레이드오프라고 판단했다.
- **Redis + Redisson(분산락)**: 포인트 차감처럼 여러 서버가 동시에 접근하는 부분에 락을 건다. 락이 자동으로 연장되는 기능(Watchdog)이나, 락이 풀리는 순간 반복 폴링 없이 Redis Pub/Sub으로 대기 중인 스레드에 바로 알려주는 기능을 기본 제공해서 채택했다. 다만 Redis 락만으로는 100% 믿을 수 없다고 보고 DB 락을 뒤에 하나 더 뒀다.
- **Redis Sorted Set(인기 메뉴)**: 숫자를 더하고, 기간을 합치고, 순위를 뽑는 걸 전부 빠른 명령 하나로 처리할 수 있다. 매번 DB로 계산하는 것보다 훨씬 가볍다.
- **Spring Security + JWT(HS256)**: 세션을 서버에 저장하지 않는 무상태(stateless) REST API라 세션 기반 인증보다 서버 간 세션 공유 문제가 없는 JWT가 더 잘 맞는다. 필터 체인(`JwtAuthenticationFilter`)에 인증 로직을 태워 컨트롤러 코드에서 인증 처리를 반복하지 않아도 되고, `authorizeHttpRequests`로 경로별 인증 요구 여부를 한곳에서 선언적으로 관리할 수 있어 Spring Security를 택했다. Access Token만 발급하고 Refresh Token·로그아웃(블랙리스트)은 두지 않았다.
- **GitHub Actions(CI)**: 별도 서버나 러너를 직접 운영하지 않아도 되고, 이 프로젝트 규모(사설 저장소, 낮은 빈도의 push/PR)에서는 무료 러너 사용량 한도 안에서 충분히 돌아간다. `push`/`PR`마다 사람이 수동으로 테스트를 돌리는 대신, 동시성·인증처럼 회귀가 나면 치명적인 로직을 자동으로 검증하기 위해 도입했다.

---
