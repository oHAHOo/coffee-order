package org.zerock.coffeeorder.point.controller;

import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import org.zerock.coffeeorder.common.response.ApiResponse;
import org.zerock.coffeeorder.point.dto.PointChargeRequest;
import org.zerock.coffeeorder.point.dto.PointChargeResponse;
import org.zerock.coffeeorder.point.service.PointService;

import lombok.RequiredArgsConstructor;

@RestController
@RequestMapping("/api/points")
@RequiredArgsConstructor
public class PointController {

    private final PointService pointService;

    @PostMapping("/charge")
    public ApiResponse<PointChargeResponse> charge(@RequestBody PointChargeRequest request) {
        return ApiResponse.success(pointService.charge(request.memberId(), request.amount()));
    }
}
