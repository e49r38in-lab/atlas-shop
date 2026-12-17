package com.atlas.shop.product;

import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import java.time.LocalDateTime;

public final class ProductDtos {

    private ProductDtos() {
    }

    public record ProductRequest(
            @NotBlank @Size(max = 120) String name,
            @NotNull @Min(0) Long price,
            @Size(max = 2000) String description,
            @Size(max = 50) String category,
            @NotNull @Min(0) Integer stock,
            @Size(max = 500) String imageUrl) {
    }

    public record ProductResponse(
            Long productId,
            String name,
            long price,
            String description,
            String category,
            int stock,
            String imageUrl,
            LocalDateTime createdAt,
            LocalDateTime updatedAt) {
        public static ProductResponse from(Product product) {
            return new ProductResponse(
                    product.getId(), product.getName(), product.getPrice(), product.getDescription(),
                    product.getCategory(), product.getStock(), product.getImageUrl(),
                    product.getCreatedAt(), product.getUpdatedAt());
        }
    }
}
