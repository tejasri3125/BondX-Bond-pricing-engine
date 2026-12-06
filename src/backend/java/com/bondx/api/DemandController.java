package com.bondx.api;

import com.bondx.api.dto.PriceRequest;
import com.bondx.engine.demand.DemandElasticityAnalyzer;
import com.bondx.engine.error.InvalidInputException;
import com.bondx.engine.math.Precision;
import com.bondx.engine.pricing.PricingResult;
import com.bondx.io.Csv;
import com.bondx.service.PricingService;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.io.IOException;
import java.io.InputStream;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;

/** Price elasticity of demand from a bid book, optionally linked to a priced bond's duration. */
@RestController
@RequestMapping("/api/v1/demand")
public class DemandController {

    /**
     * @param bids              bid book: limit price per 100 and quantity
     * @param issueSize         optional issue size, same units as quantity, for clearing analysis
     * @param bond              optional pricing request; its modified duration and yield link demand to yield
     */
    public record ElasticityRequest(List<DemandElasticityAnalyzer.Bid> bids, BigDecimal issueSize, PriceRequest bond) {
    }

    private final PricingService pricing;

    public DemandController(PricingService pricing) {
        this.pricing = pricing;
    }

    @PostMapping("/elasticity")
    public DemandElasticityAnalyzer.Result elasticity(@RequestBody ElasticityRequest req) {
        if (req == null) {
            throw new InvalidInputException("body", "is required");
        }
        BigDecimal modDur = null;
        BigDecimal yield = null;
        if (req.bond() != null) {
            PricingResult r = pricing.priceRaw(req.bond()).result();
            modDur = Precision.risk(r.evaluation().modifiedDuration());
            yield = Precision.yield(r.yield());
        }
        DemandElasticityAnalyzer.Result r = DemandElasticityAnalyzer.analyze(req.bids(), req.issueSize(), modDur, yield);
        return round(r);
    }

    /** The bundled illustrative bid book. It is synthetic (documented in data/samples/README.md), not market data. */
    @GetMapping("/sample-bids")
    public List<DemandElasticityAnalyzer.Bid> sampleBids() throws IOException {
        try (InputStream in = DemandController.class.getResourceAsStream("/data/samples/sample_bid_book.csv")) {
            if (in == null) {
                return List.of();
            }
            List<DemandElasticityAnalyzer.Bid> out = new ArrayList<>();
            for (Csv.Row r : Csv.parse(in, 10_000).rows()) {
                out.add(new DemandElasticityAnalyzer.Bid(new BigDecimal(r.get("price")), new BigDecimal(r.get("quantity"))));
            }
            return out;
        }
    }

    private static DemandElasticityAnalyzer.Result round(DemandElasticityAnalyzer.Result r) {
        List<DemandElasticityAnalyzer.DemandPoint> curve = r.curve().stream().map(DemandController::round).toList();
        DemandElasticityAnalyzer.Clearing c = r.clearing() == null ? null : new DemandElasticityAnalyzer.Clearing(
                r.clearing().issueSize(), r.clearing().totalDemand(), Precision.risk(r.clearing().bidToCover()),
                r.clearing().clearingPrice(), Precision.risk(r.clearing().marginalFillRatio()),
                r.clearing().fullySubscribed(), Precision.amount(r.clearing().proceeds()));
        DemandElasticityAnalyzer.YieldLink l = r.yieldLink() == null ? null : new DemandElasticityAnalyzer.YieldLink(
                r.yieldLink().modifiedDuration(), r.yieldLink().yield(),
                Precision.risk(r.yieldLink().demandChangePctPerBp()),
                r.yieldLink().yieldElasticityOfDemand() == null ? null
                        : Precision.risk(r.yieldLink().yieldElasticityOfDemand()));
        return new DemandElasticityAnalyzer.Result(curve, r.regression(), c, l, round(r.revenueMaximizingPoint()));
    }

    private static DemandElasticityAnalyzer.DemandPoint round(DemandElasticityAnalyzer.DemandPoint p) {
        return new DemandElasticityAnalyzer.DemandPoint(p.price(), p.bidQuantity(), p.cumulativeQuantity(),
                Precision.amount(p.revenue()), p.arcElasticityToNext() == null ? null
                : Precision.risk(p.arcElasticityToNext()));
    }
}
