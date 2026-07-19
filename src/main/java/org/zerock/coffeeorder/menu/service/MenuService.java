package org.zerock.coffeeorder.menu.service;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;

import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.data.redis.core.ZSetOperations.TypedTuple;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import org.zerock.coffeeorder.menu.dto.MenuResponse;
import org.zerock.coffeeorder.menu.dto.PopularMenuResponse;
import org.zerock.coffeeorder.menu.entity.Menu;
import org.zerock.coffeeorder.menu.entity.MenuStatus;
import org.zerock.coffeeorder.menu.repository.MenuRepository;
import org.zerock.coffeeorder.menu.repository.PopularMenuRedisRepository;

import lombok.RequiredArgsConstructor;

@Service
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class MenuService {

    private static final int PERIOD_DAYS = 7;
    private static final int LIMIT = 3;
    private static final int DEFAULT_MENU_PAGE_SIZE = 20;
    private static final int MAX_MENU_PAGE_SIZE = 100;

    private final MenuRepository menuRepository;
    private final PopularMenuRedisRepository popularMenuRedisRepository;

    public List<MenuResponse> getOnSaleMenus(Integer page, Integer size) {
        int safePage = (page == null || page < 0) ? 0 : page;
        int safeSize = (size == null || size < 1) ? DEFAULT_MENU_PAGE_SIZE : Math.min(size, MAX_MENU_PAGE_SIZE);

        PageRequest pageRequest = PageRequest.of(safePage, safeSize, Sort.by("id").ascending());
        return menuRepository.findAllByStatus(MenuStatus.ON_SALE, pageRequest).stream()
                .map(menu -> new MenuResponse(menu.getId(), menu.getName(), menu.getPrice()))
                .toList();
    }

    public List<PopularMenuResponse> getPopularMenus() {
        List<TypedTuple<String>> topMenus = popularMenuRedisRepository.findTopMenus(PERIOD_DAYS, LIMIT);
        if (topMenus.isEmpty()) {
            return List.of();
        }

        List<Long> menuIds = topMenus.stream()
                .map(tuple -> Long.valueOf(tuple.getValue()))
                .toList();
        Map<Long, Menu> menuById = menuRepository.findAllByIdIn(menuIds).stream()
                .collect(Collectors.toMap(Menu::getId, Function.identity()));

        List<PopularMenuResponse> result = new ArrayList<>();
        int rank = 1;
        for (TypedTuple<String> tuple : topMenus) {
            Long menuId = Long.valueOf(tuple.getValue());
            Menu menu = menuById.get(menuId);
            if (menu == null) {
                continue;
            }
            long orderCount = tuple.getScore() == null ? 0L : tuple.getScore().longValue();
            result.add(new PopularMenuResponse(rank++, menuId, menu.getName(), orderCount));
        }
        return result;
    }
}
