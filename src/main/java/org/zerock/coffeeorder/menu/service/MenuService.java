package org.zerock.coffeeorder.menu.service;

import java.util.List;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import org.zerock.coffeeorder.menu.dto.MenuResponse;
import org.zerock.coffeeorder.menu.entity.MenuStatus;
import org.zerock.coffeeorder.menu.repository.MenuRepository;

import lombok.RequiredArgsConstructor;

@Service
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class MenuService {

    private final MenuRepository menuRepository;

    public List<MenuResponse> getOnSaleMenus() {
        return menuRepository.findAllByStatus(MenuStatus.ON_SALE).stream()
                .map(menu -> new MenuResponse(menu.getId(), menu.getName(), menu.getPrice()))
                .toList();
    }
}
