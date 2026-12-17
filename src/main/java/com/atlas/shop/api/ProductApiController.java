package com.atlas.shop.api;

import com.atlas.shop.common.SessionMemberResolver;
import com.atlas.shop.product.ProductDtos;
import com.atlas.shop.product.ProductService;
import jakarta.servlet.http.HttpSession;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.List;

/** Drive의 ShoppingMall ProductController(REST CRUD 5개)를 계승 + 관리자 권한 검사 추가. */
@RestController
@RequestMapping("/api/products")
public class ProductApiController {

    private final ProductService productService;
    private final SessionMemberResolver sessionMemberResolver;

    public ProductApiController(ProductService productService, SessionMemberResolver sessionMemberResolver) {
        this.productService = productService;
        this.sessionMemberResolver = sessionMemberResolver;
    }

    @GetMapping
    public List<ProductDtos.ProductResponse> list(@RequestParam(required = false) String keyword) {
        return productService.list(keyword);
    }

    @GetMapping("/{id}")
    public ProductDtos.ProductResponse get(@PathVariable Long id) {
        return productService.get(id);
    }

    @PostMapping
    public ResponseEntity<ProductDtos.ProductResponse> create(@Valid @RequestBody ProductDtos.ProductRequest request,
                                                              HttpSession session) {
        sessionMemberResolver.requireAdmin(session);
        return ResponseEntity.status(HttpStatus.CREATED).body(productService.create(request));
    }

    @PutMapping("/{id}")
    public ProductDtos.ProductResponse update(@PathVariable Long id,
                                              @Valid @RequestBody ProductDtos.ProductRequest request,
                                              HttpSession session) {
        sessionMemberResolver.requireAdmin(session);
        return productService.update(id, request);
    }

    @DeleteMapping("/{id}")
    public ResponseEntity<Void> delete(@PathVariable Long id, HttpSession session) {
        sessionMemberResolver.requireAdmin(session);
        productService.delete(id);
        return ResponseEntity.noContent().build();
    }
}
