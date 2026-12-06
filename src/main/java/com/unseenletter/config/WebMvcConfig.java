package com.unseenletter.config;

import com.unseenletter.interceptor.AdminInterceptor;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.config.annotation.ResourceHandlerRegistry;
import org.springframework.web.servlet.config.annotation.ViewControllerRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

@Configuration
public class WebMvcConfig implements WebMvcConfigurer {

    private final AdminInterceptor adminInterceptor;

    /** 前端页面目录，由 application.yml 的 app.pages-dir 提供（start.sh 按部署目录传入） */
    @Value("${app.pages-dir}")
    private String pagesDir;

    public WebMvcConfig(AdminInterceptor adminInterceptor) {
        this.adminInterceptor = adminInterceptor;
    }

    @Override
    public void addResourceHandlers(ResourceHandlerRegistry registry) {
        // 前端页面从服务器目录读取（不打包进 JAR）
        String location = pagesDir.endsWith("/") ? pagesDir : pagesDir + "/";
        registry.addResourceHandler("/*.html", "/*.js", "/*.png", "/*.ico", "/*.xml")
                .addResourceLocations("file:" + location);
    }

    @Override
    public void addViewControllers(ViewControllerRegistry registry) {
        // 用户页面（SPA 入口）
        registry.addViewController("/").setViewName("forward:/index.html");
        registry.addViewController("/submit").setViewName("forward:/index.html");
        registry.addViewController("/query").setViewName("forward:/index.html");

        // 管理员页面（SPA 入口）
        registry.addViewController("/admin").setViewName("forward:/admin.html");
        registry.addViewController("/admin/**").setViewName("forward:/admin.html");
    }

    @Override
    public void addInterceptors(InterceptorRegistry registry) {
        registry.addInterceptor(adminInterceptor)
                .addPathPatterns("/api/admin/**")
                .excludePathPatterns("/api/admin/login", "/api/admin/refresh");
    }
}
