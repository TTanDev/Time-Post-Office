package com.unseenletter.controller;

import org.springframework.stereotype.Controller;
import org.springframework.web.bind.annotation.GetMapping;

/**
 * 二次验证页入口。独立轻量页，不加载后台 SPA。
 * 访问前由 AdminPageFilter 校验 admin_mfa 临时凭证，无效直接 404。
 */
@Controller
public class AdminVerifyPageController {

    @GetMapping({"/admin/verify", "/admin/verify/"})
    public String verify() {
        return "forward:/verify.html";
    }
}
