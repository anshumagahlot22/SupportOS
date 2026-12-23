package com.supportos.ticket.analytics;

import com.supportos.common.security.AuthenticatedUser;
import com.supportos.common.security.Role;
import com.supportos.common.web.ApiException;
import com.supportos.ticket.analytics.AnalyticsService.AnalyticsSummary;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/analytics")
@Validated
public class AnalyticsController {

    private final AnalyticsService analytics;

    public AnalyticsController(AnalyticsService analytics) {
        this.analytics = analytics;
    }

    @GetMapping("/summary")
    public AnalyticsSummary summary(@AuthenticationPrincipal AuthenticatedUser user,
                                    @RequestParam(defaultValue = "30") @Min(1) @Max(365) int days) {
        if (user.role() != Role.ADMIN) {
            throw ApiException.forbidden("Only admins see analytics");
        }
        return analytics.summary(days);
    }
}
