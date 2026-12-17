package com.atlas.shop.cart;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;

import java.util.List;

public final class CartDtos {

    private CartDtos() {
    }

    public record AddCartItemRequest(
            @NotNull Long productId,
            @NotNull @Min(1) @Max(99) Integer quantity) {
    }

    public record UpdateCartItemRequest(
            @NotNull @Min(1) @Max(99) Integer quantity) {
    }

    public record CartItemResponse(
            Long cartItemId,
            Long productId,
            String productName,
            long unitPrice,
            int quantity,
            long lineAmount,
            int stock) {
    }

    public record CartResponse(
            List<CartItemResponse> items,
            long totalAmount,
            int itemCount) {
    }
}
