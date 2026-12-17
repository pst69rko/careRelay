package com.carerelay.common.web;

import org.springframework.stereotype.Controller;
import org.springframework.web.bind.annotation.GetMapping;

/**
 * Serves the React entry page for browser routes when the SPA is bundled into the jar.
 * Paths with a dot (assets) and /api/** are not matched, so unknown API routes stay JSON 404s.
 */
@Controller
public class SpaForwardController {
    @GetMapping({"/", "/{p:^(?!api|actuator|swagger-ui|v3)[^.]*}", "/{p:^(?!api|actuator|swagger-ui|v3)[^.]*}/**"})
    public String index() {
        return "forward:/index.html";
    }
}
