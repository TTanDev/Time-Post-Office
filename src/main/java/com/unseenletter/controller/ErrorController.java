package com.unseenletter.controller;

import com.unseenletter.util.NotFoundResponse;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.boot.web.servlet.error.ErrorAttributes;
import org.springframework.stereotype.Controller;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.servlet.ModelAndView;

@Controller
public class ErrorController implements org.springframework.boot.web.servlet.error.ErrorController {

    private final ErrorAttributes errorAttributes;

    public ErrorController(ErrorAttributes errorAttributes) {
        this.errorAttributes = errorAttributes;
    }

    /**
     * 所有错误统一返回 404 页面，并带上与管理页一致的缓存头，
     * 让受保护路径与"任意不存在的路径"在响应特征上不可区分。
     */
    @RequestMapping("/error")
    public ModelAndView handleError(HttpServletRequest request, HttpServletResponse response) {
        response.setStatus(HttpServletResponse.SC_NOT_FOUND);
        NotFoundResponse.applyCacheHeaders(response);

        ModelAndView modelAndView = new ModelAndView();
        modelAndView.setViewName("forward:/404.html");
        return modelAndView;
    }
}
