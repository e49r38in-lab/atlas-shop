package com.atlas.shop.web;

import com.atlas.shop.common.ApiException;
import com.atlas.shop.common.SessionConst;
import com.atlas.shop.member.AuthDtos;
import com.atlas.shop.member.AuthService;
import com.atlas.shop.member.Member;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpSession;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;

@Controller
public class AuthPageController {

    private final AuthService authService;

    public AuthPageController(AuthService authService) {
        this.authService = authService;
    }

    @GetMapping("/login")
    public String loginForm(@RequestParam(required = false) String signup, Model model) {
        if ("1".equals(signup)) {
            model.addAttribute("notice", "회원가입이 완료되었습니다. 로그인해 주세요.");
        }
        return "login";
    }

    @PostMapping("/login")
    public String login(@RequestParam String email, @RequestParam String password,
                        HttpServletRequest httpRequest, Model model) {
        try {
            Member member = authService.login(new AuthDtos.LoginRequest(email, password));
            HttpSession session = httpRequest.getSession(true);
            session.setAttribute(SessionConst.LOGIN_MEMBER_ID, member.getId());
            return "redirect:/products";
        } catch (ApiException e) {
            model.addAttribute("error", e.getMessage());
            model.addAttribute("email", email);
            return "login";
        }
    }

    @GetMapping("/signup")
    public String signupForm() {
        return "signup";
    }

    @PostMapping("/signup")
    public String signup(@RequestParam String email, @RequestParam String password,
                         @RequestParam String name, Model model) {
        try {
            authService.signup(new AuthDtos.SignupRequest(email, password, name));
            return "redirect:/login?signup=1";
        } catch (ApiException e) {
            model.addAttribute("error", e.getMessage());
            model.addAttribute("email", email);
            model.addAttribute("name", name);
            return "signup";
        }
    }

    @PostMapping("/logout")
    public String logout(HttpServletRequest httpRequest) {
        HttpSession session = httpRequest.getSession(false);
        if (session != null) {
            session.invalidate();
        }
        return "redirect:/products";
    }
}
