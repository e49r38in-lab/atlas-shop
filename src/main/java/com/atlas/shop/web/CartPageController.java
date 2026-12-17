package com.atlas.shop.web;

import com.atlas.shop.cart.CartDtos;
import com.atlas.shop.cart.CartService;
import com.atlas.shop.common.SessionConst;
import jakarta.servlet.http.HttpSession;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.*;

/** MovieBox /store/CartAdd.do, /store/CartRemove.do, /store/Cart.do를 Thymeleaf로 옮긴 화면. */
@Controller
public class CartPageController {

    private final CartService cartService;

    public CartPageController(CartService cartService) {
        this.cartService = cartService;
    }

    @GetMapping("/cart")
    public String cart(HttpSession session, Model model) {
        Long memberId = memberId(session);
        if (memberId == null) {
            return "redirect:/login";
        }
        CartDtos.CartResponse cart = cartService.getCart(memberId);
        model.addAttribute("cart", cart);
        return "cart";
    }

    @PostMapping("/cart/add")
    public String add(@RequestParam Long productId,
                      @RequestParam(defaultValue = "1") int quantity,
                      HttpSession session) {
        Long memberId = memberId(session);
        if (memberId == null) {
            return "redirect:/login";
        }
        cartService.addItem(memberId, productId, quantity);
        return "redirect:/cart";
    }

    @PostMapping("/cart/items/{cartItemId}/update")
    public String update(@PathVariable Long cartItemId, @RequestParam int quantity, HttpSession session) {
        Long memberId = memberId(session);
        if (memberId == null) {
            return "redirect:/login";
        }
        cartService.updateQuantity(memberId, cartItemId, quantity);
        return "redirect:/cart";
    }

    @PostMapping("/cart/items/{cartItemId}/delete")
    public String remove(@PathVariable Long cartItemId, HttpSession session) {
        Long memberId = memberId(session);
        if (memberId == null) {
            return "redirect:/login";
        }
        cartService.removeItem(memberId, cartItemId);
        return "redirect:/cart";
    }

    private Long memberId(HttpSession session) {
        return (Long) session.getAttribute(SessionConst.LOGIN_MEMBER_ID);
    }
}
