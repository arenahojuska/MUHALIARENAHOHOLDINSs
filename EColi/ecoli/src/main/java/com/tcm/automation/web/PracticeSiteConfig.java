package com.tcm.automation.web;

import org.springframework.context.annotation.Configuration;
import org.springframework.web.servlet.config.annotation.ViewControllerRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

/** /practice opens the practice site's home page. The site itself is plain files, with no sign-in. */
@Configuration
public class PracticeSiteConfig implements WebMvcConfigurer {

    @Override
    public void addViewControllers(ViewControllerRegistry registry) {
        registry.addRedirectViewController("/practice", "/practice/index.html");
        registry.addRedirectViewController("/practice/", "/practice/index.html");
    }
}
