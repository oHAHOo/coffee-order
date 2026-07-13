package org.zerock.coffeeorder.menu.repository;

import java.time.Duration;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ZSetOperations.TypedTuple;
import org.springframework.stereotype.Repository;

import lombok.RequiredArgsConstructor;

/**
 * 인기 메뉴 랭킹용 Redis Sorted Set(popular:menu:{yyyyMMdd}) 접근 전용 리포지토리(docs/ERD.md 3.8절).
 */
@Repository
@RequiredArgsConstructor
public class PopularMenuRedisRepository {

    private static final String KEY_PREFIX = "popular:menu:";
    private static final DateTimeFormatter KEY_DATE_FORMAT = DateTimeFormatter.ofPattern("yyyyMMdd");
    private static final Duration DAILY_KEY_TTL = Duration.ofDays(8);
    private static final Duration UNION_KEY_TTL = Duration.ofSeconds(10);

    private final StringRedisTemplate redisTemplate;

    public void incrementScore(LocalDate date, Long menuId, int quantity) {
        String key = dailyKey(date);
        redisTemplate.opsForZSet().incrementScore(key, String.valueOf(menuId), quantity);
        redisTemplate.expire(key, DAILY_KEY_TTL);
    }

    public List<TypedTuple<String>> findTopMenus(int periodDays, int limit) {
        LocalDate today = LocalDate.now();

        List<String> keys = new ArrayList<>();
        for (int i = 0; i < periodDays; i++) {
            keys.add(dailyKey(today.minusDays(i)));
        }

        String destKey = KEY_PREFIX + "union:" + UUID.randomUUID();
        redisTemplate.opsForZSet().unionAndStore(keys.get(0), keys.subList(1, keys.size()), destKey);
        redisTemplate.expire(destKey, UNION_KEY_TTL);

        Set<TypedTuple<String>> result = redisTemplate.opsForZSet()
                .reverseRangeWithScores(destKey, 0, limit - 1);

        return result == null ? List.of() : List.copyOf(result);
    }

    private String dailyKey(LocalDate date) {
        return KEY_PREFIX + date.format(KEY_DATE_FORMAT);
    }
}
