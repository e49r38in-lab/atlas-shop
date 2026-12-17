package com.atlas.shop.web;

import org.springframework.stereotype.Component;

import java.text.NumberFormat;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.Locale;

/** Thymeleaf 화면에서 ${@fmt.dt(...)}, ${@fmt.won(...)} 형태로 쓰는 포매터. */
@Component("fmt")
public class TemplateFormat {

    private static final DateTimeFormatter DATE_TIME = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm");

    public String dt(LocalDateTime value) {
        return value == null ? "-" : DATE_TIME.format(value);
    }

    public String won(long amount) {
        return NumberFormat.getNumberInstance(Locale.KOREA).format(amount) + "원";
    }

    public String score(double average) {
        return String.format(Locale.KOREA, "%.1f", average);
    }
}
