package com.bondx.api;

import com.bondx.api.dto.PriceRequest;
import com.bondx.api.dto.PriceResponse;
import com.bondx.service.PricingService;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/pricing")
public class PricingController {

    private final PricingService pricing;

    public PricingController(PricingService pricing) {
        this.pricing = pricing;
    }

    /** Prices one bond: yield -> price, clean price -> yield, or curve + z-spread -> price; with risk and flows. */
    @PostMapping("/price")
    public PriceResponse price(@RequestBody PriceRequest request) {
        return pricing.price(request);
    }
}
