package org.zerock.coffeeorder.menu.controller;

import java.util.List;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import org.zerock.coffeeorder.common.response.ApiResponse;
import org.zerock.coffeeorder.menu.dto.MenuResponse;
import org.zerock.coffeeorder.menu.dto.PopularMenuResponse;
import org.zerock.coffeeorder.menu.service.MenuService;

import lombok.RequiredArgsConstructor;

@RestController
@RequestMapping("/api/menus")
@RequiredArgsConstructor
public class MenuController {

    private final MenuService menuService;

    @GetMapping
    public ApiResponse<List<MenuResponse>> getMenus(
            @RequestParam(required = false) Integer page,
            @RequestParam(required = false) Integer size) {
        return ApiResponse.success(menuService.getOnSaleMenus(page, size));
    }

	@GetMapping("/popular")
	public ApiResponse<List<PopularMenuResponse>> getPopularMenus() {
		return ApiResponse.success(menuService.getPopularMenus());
	}
}
