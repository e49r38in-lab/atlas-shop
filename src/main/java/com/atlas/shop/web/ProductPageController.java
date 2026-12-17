package com.atlas.shop.web;

import com.atlas.shop.common.SessionConst;
import com.atlas.shop.review.ReviewDtos;
import com.atlas.shop.review.ReviewService;
import com.atlas.shop.product.ProductDtos;
import com.atlas.shop.product.ProductService;
import jakarta.servlet.http.HttpSession;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;

@Controller
public class ProductPageController {

    private final ProductService productService;
    private final ReviewService reviewService;

    public ProductPageController(ProductService productService, ReviewService reviewService) {
        this.productService = productService;
        this.reviewService = reviewService;
    }

    @GetMapping("/")
    public String home() {
        return "redirect:/products";
    }

    @GetMapping("/products")
    public String products(Model model) {
        model.addAttribute("products", productService.list(null));
        return "products";
    }

    @GetMapping("/products/{id}")
    public String productDetail(@PathVariable Long id, HttpSession session, Model model) {
        ProductDtos.ProductResponse product = productService.get(id);
        ReviewDtos.ReviewListResponse reviews = reviewService.list(id, 1, null, "recent");
        Long memberId = (Long) session.getAttribute(SessionConst.LOGIN_MEMBER_ID);
        model.addAttribute("product", product);
        model.addAttribute("averageRating", reviews.averageRating());
        model.addAttribute("visibleReviewCount", reviews.visibleReviewCount());
        model.addAttribute("recentReviews", reviewService.recentVisible(id, 3));
        model.addAttribute("canWrite", reviewService.canWrite(memberId, id));
        return "product/detail";
    }
}
