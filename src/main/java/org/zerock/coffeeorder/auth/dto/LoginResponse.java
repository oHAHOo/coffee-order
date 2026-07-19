package org.zerock.coffeeorder.auth.dto;

public record LoginResponse(String accessToken, String tokenType, long expiresIn) {
}
