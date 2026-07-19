package org.zerock.coffeeorder.menu.service;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.redis.core.ZSetOperations.TypedTuple;
import org.springframework.test.context.ActiveProfiles;

import org.zerock.coffeeorder.member.entity.Member;
import org.zerock.coffeeorder.member.repository.MemberRepository;
import org.zerock.coffeeorder.menu.entity.Menu;
import org.zerock.coffeeorder.menu.entity.MenuStatus;
import org.zerock.coffeeorder.menu.repository.MenuRepository;
import org.zerock.coffeeorder.menu.repository.PopularMenuRedisRepository;
import org.zerock.coffeeorder.order.dto.OrderItemRequest;
import org.zerock.coffeeorder.order.dto.OrderRequest;
import org.zerock.coffeeorder.order.repository.OrderItemRepository;
import org.zerock.coffeeorder.order.service.OrderService;
import org.zerock.coffeeorder.point.service.PointService;

/**
 * 인기 메뉴 Redis ZSET(popular:menu:{yyyyMMdd}) 카운트가 order_items 원본 데이터와
 * 일치하는지 검증한다.
 * order.paid 컨슈머가 비동기로 ZINCRBY를 호출하므로, Redis 값이 반영될 때까지 짧게
 * 폴링한다. 실제 로컬 MySQL/Redis/Kafka(local 프로필)가 떠 있는 상태에서만 통과한다.
 * "오늘" 버킷은 다른 테스트·다른 실행이 이미 건드렸을 수 있으므로, 이 테스트가 직접
 * 발생시킨 증가분(before/after 차이)만 비교해 다른 데이터의 영향을 받지 않게 한다.
 */
@SpringBootTest
@ActiveProfiles("local")
class PopularMenuConsistencyTest {

    private static final long CHARGE_AMOUNT = 1_000_000L;
    private static final int ORDER_COUNT = 5;
    private static final int QUANTITY_PER_ORDER = 2;
    private static final long POLL_TIMEOUT_MILLIS = 5_000;
    private static final long POLL_INTERVAL_MILLIS = 200;

    @Autowired
    private OrderService orderService;

    @Autowired
    private PointService pointService;

    @Autowired
    private MemberRepository memberRepository;

    @Autowired
    private MenuRepository menuRepository;

    @Autowired
    private OrderItemRepository orderItemRepository;

    @Autowired
    private PopularMenuRedisRepository popularMenuRedisRepository;

    @Test
    void 인기_메뉴_Redis_카운트_증가분은_order_items_증가분과_일치한다() throws InterruptedException {
        Member member = memberRepository.findAll().stream().findFirst()
                .orElseThrow(() -> new IllegalStateException("테스트용 회원이 없습니다. data.sql 시드를 확인하세요."));
        Menu menu = menuRepository.findAllByStatus(MenuStatus.ON_SALE, PageRequest.of(0, 1)).stream().findFirst()
                .orElseThrow(() -> new IllegalStateException("판매 중인 메뉴가 없습니다. data.sql 시드를 확인하세요."));

        LocalDate today = LocalDate.now();
        LocalDateTime startOfDay = today.atStartOfDay();
        LocalDateTime startOfNextDay = today.plusDays(1).atStartOfDay();

        long dbSumBefore = orderItemRepository.sumQuantityByMenuIdAndOrderedAtBetween(menu.getId(), startOfDay,
                startOfNextDay);
        long redisScoreBefore = todayScore(menu.getId());

        pointService.charge(member.getId(), CHARGE_AMOUNT);
        for (int i = 0; i < ORDER_COUNT; i++) {
            orderService.placeOrder(
                    new OrderRequest(member.getId(), List.of(new OrderItemRequest(menu.getId(), QUANTITY_PER_ORDER))));
        }
        long expectedIncrement = (long) ORDER_COUNT * QUANTITY_PER_ORDER;

        long dbSumAfter = orderItemRepository.sumQuantityByMenuIdAndOrderedAtBetween(menu.getId(), startOfDay,
                startOfNextDay);
        assertEquals(dbSumBefore + expectedIncrement, dbSumAfter,
                "order_items에 주문 수량만큼 정확히 반영되어야 한다");

        long redisScoreAfter = waitForRedisIncrement(menu.getId(), redisScoreBefore, expectedIncrement);
        assertEquals(dbSumAfter - dbSumBefore, redisScoreAfter - redisScoreBefore,
                "Redis ZSET 증가분은 order_items 증가분과 정확히 일치해야 한다");
    }

    private long waitForRedisIncrement(Long menuId, long before, long expectedIncrement) throws InterruptedException {
        long deadline = System.currentTimeMillis() + POLL_TIMEOUT_MILLIS;
        long current = before;
        while (System.currentTimeMillis() < deadline) {
            current = todayScore(menuId);
            if (current - before >= expectedIncrement) {
                return current;
            }
            Thread.sleep(POLL_INTERVAL_MILLIS);
        }
        return current;
    }

    private long todayScore(Long menuId) {
        String menuIdText = String.valueOf(menuId);
        return popularMenuRedisRepository.findTopMenus(1, 1000).stream()
                .filter(tuple -> menuIdText.equals(tuple.getValue()))
                .findFirst()
                .map(TypedTuple::getScore)
                .map(Double::longValue)
                .orElse(0L);
    }
}
