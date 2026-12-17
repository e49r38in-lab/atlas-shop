package com.atlas.shop.api;

import com.atlas.shop.cart.CartDtos;
import com.atlas.shop.cart.CartService;
import com.atlas.shop.common.SessionMemberResolver;
import com.atlas.shop.member.Member;
import jakarta.servlet.http.HttpSession;
import jakarta.validation.Valid;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/cart")
public class CartApiController {

    private final CartService cartService;
    private final SessionMemberResolver sessionMemberResolver;

    public CartApiController(CartService cartService, SessionMemberResolver sessionMemberResolver) {
        this.cartService = cartService;
        this.sessionMemberResolver = sessionMemberResolver;
    }

    @GetMapping
    public CartDtos.CartResponse getCart(HttpSession session) {
        Member member = sessionMemberResolver.requireLogin(session);
        return cartService.getCart(member.getId());
    }

    @PostMapping("/items")
    public CartDtos.CartResponse addItem(@Valid @RequestBody CartDtos.AddCartItemRequest request, HttpSession session) {
        Member member = sessionMemberResolver.requireLogin(session);
        return cartService.addItem(member.getId(), request.productId(), request.quantity());
    }

    @PatchMapping("/items/{cartItemId}")
    public CartDtos.CartResponse updateItem(@PathVariable Long cartItemId,
                                            @Valid @RequestBody CartDtos.UpdateCartItemRequest request,
                                            HttpSession session) {
        Member member = sessionMemberResolver.requireLogin(session);
        return cartService.updateQuantity(member.getId(), cartItemId, request.quantity());
    }

    @DeleteMapping("/items/{cartItemId}")
    public CartDtos.CartResponse removeItem(@PathVariable Long cartItemId, HttpSession session) {
        Member member = sessionMemberResolver.requireLogin(session);
        return cartService.removeItem(member.getId(), cartItemId);
    }
}
