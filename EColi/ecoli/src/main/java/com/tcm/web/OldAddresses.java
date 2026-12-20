package com.tcm.web;

import jakarta.servlet.http.HttpServletRequest;
import org.springframework.stereotype.Controller;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.servlet.view.RedirectView;

/** While the React front end was being built it lived under /app. Links and bookmarks to /app/… still work. */
@Controller
public class OldAddresses {

    @GetMapping({"/app", "/app/**"})
    public RedirectView moved(HttpServletRequest req) {
        // exactly one slash in front, so the address can never lead to another site
        String path = "/" + req.getRequestURI().substring(req.getContextPath().length() + "/app".length()).replaceAll("^[/\\\\]+", "");
        RedirectView to = new RedirectView(path + (req.getQueryString() == null ? "" : "?" + req.getQueryString()));
        to.setExpandUriTemplateVariables(false);
        return to;
    }
}
