package com.unseenletter.controller;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 站点地图：域名取自 site.domain，换域名不需要改静态文件。
 * 覆盖 pages 目录下的 sitemap.xml（控制器优先级高于静态资源映射）。
 */
@RestController
public class SitemapController {

    @Value("${site.domain}")
    private String siteDomain;

    @GetMapping(value = "/sitemap.xml", produces = MediaType.APPLICATION_XML_VALUE)
    public String sitemap() {
        String base = "https://" + siteDomain;
        StringBuilder sb = new StringBuilder();
        sb.append("<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n");
        sb.append("<urlset xmlns=\"http://www.sitemaps.org/schemas/sitemap/0.9\">\n");
        appendUrl(sb, base + "/", "weekly", "1.0");
        appendUrl(sb, base + "/submit", "monthly", "0.8");
        appendUrl(sb, base + "/query", "monthly", "0.6");
        sb.append("</urlset>\n");
        return sb.toString();
    }

    private void appendUrl(StringBuilder sb, String loc, String changefreq, String priority) {
        sb.append("  <url>\n")
                .append("    <loc>").append(loc).append("</loc>\n")
                .append("    <changefreq>").append(changefreq).append("</changefreq>\n")
                .append("    <priority>").append(priority).append("</priority>\n")
                .append("  </url>\n");
    }
}
