package org.zerock.coffeeorder.point.dto;

import jakarta.validation.constraints.NotNull;

public record PointChargeRequest(@NotNull Long amount) {
}
