package org.zerock.coffeeorder.order.controller;

import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import org.zerock.coffeeorder.common.response.ApiResponse;
import org.zerock.coffeeorder.common.security.CustomUserDetails;
import org.zerock.coffeeorder.order.dto.OrderRequest;
import org.zerock.coffeeorder.order.dto.OrderResponse;
import org.zerock.coffeeorder.order.service.OrderService;

import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;

@RestController
@RequestMapping("/api/orders")
@RequiredArgsConstructor
public class OrderController {

    private final OrderService orderService;

    @ResponseStatus(HttpStatus.CREATED)
    @PostMapping
    public ApiResponse<OrderResponse> placeOrder(
            @AuthenticationPrincipal CustomUserDetails principal,
            @Valid @RequestBody OrderRequest request) {
        return ApiResponse.success(orderService.placeOrder(principal.getMemberId(), request));
    }
}
