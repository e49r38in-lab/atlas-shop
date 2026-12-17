package com.atlas.shop.cart;

import com.atlas.shop.common.ApiException;
import com.atlas.shop.member.Member;
import com.atlas.shop.member.MemberRepository;
import com.atlas.shop.product.Product;
import com.atlas.shop.product.ProductRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.List;

/**
 * 장바구니 서비스.
 * MovieBox StoreController의 세션 Map&lt;Integer,Integer&gt; cart 로직을
 * 회원별 DB 장바구니(cart_items)로 옮겨 기기 간 유지되게 했다.
 */
@Service
public class CartService {

    private final CartItemRepository cartItemRepository;
    private final ProductRepository productRepository;
    private final MemberRepository memberRepository;

    public CartService(CartItemRepository cartItemRepository, ProductRepository productRepository,
                       MemberRepository memberRepository) {
        this.cartItemRepository = cartItemRepository;
        this.productRepository = productRepository;
        this.memberRepository = memberRepository;
    }

    @Transactional(readOnly = true)
    public CartDtos.CartResponse getCart(Long memberId) {
        List<CartItem> items = cartItemRepository.findAllByMemberIdWithProduct(memberId);
        return toResponse(items);
    }

    /** MovieBox /store/CartAdd.do: 이미 담긴 상품이면 수량을 더한다. */
    @Transactional
    public CartDtos.CartResponse addItem(Long memberId, Long productId, int quantity) {
        if (quantity < 1 || quantity > 99) {
            throw ApiException.badRequest("INVALID_QUANTITY", "수량은 1~99 사이여야 합니다.");
        }
        Product product = productRepository.findById(productId)
                .orElseThrow(() -> ApiException.notFound("PRODUCT_NOT_FOUND", "상품을 찾을 수 없습니다. id=" + productId));

        CartItem item = cartItemRepository.findByMemberIdAndProductId(memberId, productId).orElse(null);
        int desired = (item == null ? 0 : item.getQuantity()) + quantity;
        ensureStock(product, desired);

        if (item == null) {
            Member member = memberRepository.getReferenceById(memberId);
            cartItemRepository.save(new CartItem(member, product, desired));
        } else {
            item.changeQuantity(desired);
        }
        return getCart(memberId);
    }

    @Transactional
    public CartDtos.CartResponse updateQuantity(Long memberId, Long cartItemId, int quantity) {
        if (quantity < 1 || quantity > 99) {
            throw ApiException.badRequest("INVALID_QUANTITY", "수량은 1~99 사이여야 합니다.");
        }
        CartItem item = findOwned(memberId, cartItemId);
        ensureStock(item.getProduct(), quantity);
        item.changeQuantity(quantity);
        return getCart(memberId);
    }

    @Transactional
    public CartDtos.CartResponse removeItem(Long memberId, Long cartItemId) {
        CartItem item = findOwned(memberId, cartItemId);
        cartItemRepository.delete(item);
        return getCart(memberId);
    }

    @Transactional
    public void clear(Long memberId) {
        cartItemRepository.deleteAllByMemberId(memberId);
    }

    @Transactional(readOnly = true)
    public List<CartItem> itemsForOrder(Long memberId) {
        return cartItemRepository.findAllByMemberIdWithProduct(memberId);
    }

    private CartItem findOwned(Long memberId, Long cartItemId) {
        CartItem item = cartItemRepository.findWithProductById(cartItemId)
                .orElseThrow(() -> ApiException.notFound("CART_ITEM_NOT_FOUND", "장바구니 상품을 찾을 수 없습니다."));
        if (!item.getMember().getId().equals(memberId)) {
            throw ApiException.forbidden("CART_ITEM_FORBIDDEN", "본인 장바구니 상품만 변경할 수 있습니다.");
        }
        return item;
    }

    private void ensureStock(Product product, int desiredQuantity) {
        if (desiredQuantity > product.getStock()) {
            throw ApiException.badRequest("OUT_OF_STOCK",
                    "재고가 부족합니다. '" + product.getName() + "' 남은 수량: " + product.getStock());
        }
    }

    private CartDtos.CartResponse toResponse(List<CartItem> items) {
        List<CartDtos.CartItemResponse> responses = new ArrayList<>();
        long total = 0;
        int itemCount = 0;
        for (CartItem item : items) {
            Product product = item.getProduct();
            long lineAmount = product.getPrice() * item.getQuantity();
            total += lineAmount;
            itemCount += item.getQuantity();
            responses.add(new CartDtos.CartItemResponse(
                    item.getId(), product.getId(), product.getName(), product.getPrice(),
                    item.getQuantity(), lineAmount, product.getStock()));
        }
        return new CartDtos.CartResponse(responses, total, itemCount);
    }
}
