package com.atlas.shop.product;

import com.atlas.shop.common.ApiException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;

@Service
public class ProductService {

    private final ProductRepository productRepository;

    public ProductService(ProductRepository productRepository) {
        this.productRepository = productRepository;
    }

    @Transactional(readOnly = true)
    public List<ProductDtos.ProductResponse> list(String keyword) {
        List<Product> products = (keyword == null || keyword.isBlank())
                ? productRepository.findAllByOrderByIdAsc()
                : productRepository.findByNameContainingIgnoreCaseOrderByIdAsc(keyword.trim());
        return products.stream().map(ProductDtos.ProductResponse::from).toList();
    }

    @Transactional(readOnly = true)
    public Product getEntity(Long id) {
        return productRepository.findById(id)
                .orElseThrow(() -> ApiException.notFound("PRODUCT_NOT_FOUND", "상품을 찾을 수 없습니다. id=" + id));
    }

    @Transactional(readOnly = true)
    public ProductDtos.ProductResponse get(Long id) {
        return ProductDtos.ProductResponse.from(getEntity(id));
    }

    @Transactional
    public ProductDtos.ProductResponse create(ProductDtos.ProductRequest request) {
        Product product = new Product(
                request.name().trim(), request.price(), request.description(), request.category(),
                request.stock(), request.imageUrl());
        return ProductDtos.ProductResponse.from(productRepository.save(product));
    }

    @Transactional
    public ProductDtos.ProductResponse update(Long id, ProductDtos.ProductRequest request) {
        Product product = getEntity(id);
        product.update(request.name().trim(), request.price(), request.description(), request.category(),
                request.stock(), request.imageUrl());
        return ProductDtos.ProductResponse.from(product);
    }

    @Transactional
    public void delete(Long id) {
        Product product = getEntity(id);
        productRepository.delete(product);
    }
}
