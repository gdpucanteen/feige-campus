package com.feige.v2.web.rest.trade;

import com.feige.v2.commerce.application.SecondhandCampusService.Directory;
import com.feige.v2.commerce.application.SecondhandListingApplicationService;
import com.feige.v2.web.security.V2Requests;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
public class V2SecondhandCampusController {
    private final SecondhandListingApplicationService listings;

    public V2SecondhandCampusController(SecondhandListingApplicationService listings) {
        this.listings = listings;
    }

    @GetMapping("/api/v2/secondhand/campuses")
    public Directory directory(HttpServletRequest request, HttpServletResponse response) {
        response.setHeader("Cache-Control", "private, no-store");
        return listings.campusDirectory(V2Requests.tenant(request));
    }
}
