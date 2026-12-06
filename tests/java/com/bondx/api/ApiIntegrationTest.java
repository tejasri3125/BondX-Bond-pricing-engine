package com.bondx.api;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

import java.io.InputStream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** Full HTTP round trips through the real Spring context and the real engine (no mocks). */
@SpringBootTest(properties = "bondx.mode=test-context")
@AutoConfigureMockMvc
class ApiIntegrationTest {

    @Autowired
    MockMvc mvc;
    @Autowired
    ObjectMapper mapper;

    private static final String TREASURY_10Y = """
            {"termSheet": {"id": "91282CRX1", "couponRate": 0.05, "datedDate": "2026-11-15",
                           "maturityDate": "2036-11-15", "faceValue": 1000000, "yieldConvention": "TREASURY"},
             "settlementDate": "2026-11-16", "mode": "%s" %s}""";

    private JsonNode postJson(String path, String body, int expectedStatus) throws Exception {
        MvcResult r = mvc.perform(post(path).contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().is(expectedStatus)).andReturn();
        return mapper.readTree(r.getResponse().getContentAsString());
    }

    @Test
    void pricesAtTheAuctionYieldAndReproducesThePublishedPrice() throws Exception {
        // TreasuryDirect: 91282CRX1 auction high yield 5.020% -> price 99.843952
        JsonNode r = postJson("/api/v1/pricing/price", TREASURY_10Y.formatted("YIELD", ", \"yield\": 0.0502"), 200);
        assertEquals("99.843952", r.at("/pricing/cleanPrice").asText());
        assertTrue(r.at("/pricing/cleanPrice").isTextual(), "BigDecimal must be serialized as a string");
        assertEquals(21, r.at("/cashFlows").size());
        assertEquals("PRINCIPAL", r.at("/cashFlows/20/type").asText());
        assertTrue(r.at("/risk/modifiedDuration").asDouble() > 7);
        assertEquals(13, r.at("/scenarios").size());
        // displayed identity: dirty = clean + accrued, exactly
        assertEquals(0, r.at("/pricing/dirtyPrice").decimalValue().compareTo(
                r.at("/pricing/cleanPrice").decimalValue().add(r.at("/pricing/accruedInterest").decimalValue())));
    }

    @Test
    void priceModeSolvesTheYield() throws Exception {
        JsonNode r = postJson("/api/v1/pricing/price", TREASURY_10Y.formatted("PRICE", ", \"cleanPrice\": 99.843952"), 200);
        assertEquals(0.0502, r.at("/pricing/yield").asDouble(), 1e-8);
        assertEquals("NEWTON", r.at("/diagnostics/solverMethod").asText());
    }

    @Test
    void curveModeUsesRealTreasuryCurveAndReportsKeyRates() throws Exception {
        String body = """
                {"termSheet": {"couponRate": 0.05, "datedDate": "2026-11-15", "maturityDate": "2036-11-15"},
                 "settlementDate": "2026-12-04", "mode": "CURVE", "curve": {"source": "TREASURY"}, "zSpread": 0.001}""";
        JsonNode r = postJson("/api/v1/pricing/price", body, 200);
        assertEquals("2026-12-03", r.at("/keyRates/curveDate").asText());
        assertTrue(r.at("/keyRates/rates").size() >= 13);
        assertEquals("0.0010000000", r.at("/pricing/zSpread").asText());
    }

    @Test
    void validationErrorsAreStructured() throws Exception {
        JsonNode bad = postJson("/api/v1/pricing/price", """
                {"termSheet": {"couponRate": 2, "datedDate": "2030-01-01", "maturityDate": "2020-01-01"},
                 "settlementDate": "2026-12-04", "mode": "YIELD", "yield": 0.05}""", 400);
        assertEquals("INVALID_INPUT", bad.at("/error").asText());
        assertTrue(bad.at("/violations").size() >= 2);

        JsonNode badEnum = postJson("/api/v1/pricing/price", """
                {"termSheet": {"dayCount": "ACT/999"}, "mode": "YIELD"}""", 400);
        assertTrue(badEnum.at("/message").asText().contains("ACT_ACT_ICMA"));

        JsonNode unknown = postJson("/api/v1/pricing/price", """
                {"termSheet": {"cupon": 0.05}, "mode": "YIELD"}""", 400);
        assertTrue(unknown.at("/message").asText().contains("cupon"));

        JsonNode unattainable = postJson("/api/v1/pricing/price",
                TREASURY_10Y.formatted("PRICE", ", \"cleanPrice\": 0.0001"), 422);
        assertEquals("NO_SOLUTION", unattainable.at("/error").asText());

        postJson("/api/v1/pricing/price", "{not json", 400);
    }

    @Test
    void batchCsvUploadIsolatesBadRows() throws Exception {
        byte[] csv;
        try (InputStream in = getClass().getResourceAsStream("/data/samples/sample_portfolio.csv")) {
            csv = in.readAllBytes();
        }
        MvcResult r = mvc.perform(multipart("/api/v1/batch/price-csv")
                        .file(new MockMultipartFile("file", "p.csv", "text/csv", csv)))
                .andExpect(status().isOk()).andReturn();
        JsonNode body = mapper.readTree(r.getResponse().getContentAsString());
        assertEquals(26, body.at("/summary/rows").asInt());
        assertEquals(6, body.at("/summary/failed").asInt());
        for (JsonNode row : body.at("/rows")) {
            assertEquals(row.at("/id").asText().startsWith("BAD-"), "ERROR".equals(row.at("/status").asText()));
        }
        mvc.perform(multipart("/api/v1/batch/price-csv/export")
                        .file(new MockMultipartFile("file", "p.csv", "text/csv", csv)))
                .andExpect(status().isOk())
                .andExpect(content().contentTypeCompatibleWith("text/csv"));
    }

    @Test
    void marketDataEndpoints() throws Exception {
        mvc.perform(get("/api/v1/market/curves")).andExpect(status().isOk())
                .andExpect(jsonPath("$.latestDate").value("2026-12-03"));
        mvc.perform(get("/api/v1/market/curves/2026-12-03")).andExpect(status().isOk())
                .andExpect(jsonPath("$.quotes[0].label").value("1M"));
        mvc.perform(get("/api/v1/market/history?tenors=2Y,10Y")).andExpect(status().isOk());
        JsonNode boot = postJson("/api/v1/market/bootstrap", """
                {"quoteType": "PAR", "quotes": [{"tenorYears": 1, "rate": 0.04}, {"tenorYears": 10, "rate": 0.045}]}""", 200);
        assertEquals(20, boot.at("/curve").size());
    }

    @Test
    void demandElasticityEndpointLinksToBondDuration() throws Exception {
        JsonNode r = postJson("/api/v1/demand/elasticity", """
                {"bids": [{"price": 100.5, "quantity": 300}, {"price": 100.0, "quantity": 500},
                          {"price": 99.5, "quantity": 700}, {"price": 99.0, "quantity": 400}],
                 "issueSize": 1000,
                 "bond": {"termSheet": {"couponRate": 0.05, "datedDate": "2026-11-15", "maturityDate": "2036-11-15"},
                          "settlementDate": "2026-12-04", "mode": "PRICE", "cleanPrice": 100}}""", 200);
        assertTrue(r.at("/regression/elasticity").asDouble() < 0);
        // cumulative 300 -> 800 -> 1500: an issue of 1000 clears at the 99.5 level
        assertEquals("99.5", r.at("/clearing/clearingPrice").asText());
        assertTrue(r.at("/yieldLink/demandChangePctPerBp").isTextual());
    }

    @Test
    void verificationAndBenchmarkEndpoints() throws Exception {
        JsonNode inv = postJson("/api/v1/verification/invariants", "{\"seed\": 7, \"count\": 50}", 200);
        assertEquals(0, inv.at("/failures").size());
        JsonNode bench = postJson("/api/v1/benchmark/run",
                "{\"portfolioSize\": 60, \"trials\": 2, \"warmupPasses\": 0, \"threadCounts\": [1, 2]}", 200);
        assertTrue(bench.at("/deterministicAcrossThreadCounts").asBoolean());
        assertEquals(2, bench.at("/scaling").size());
        mvc.perform(get("/api/v1/reference/conventions")).andExpect(status().isOk())
                .andExpect(jsonPath("$.yieldConvention[2]").value("TREASURY"));
    }
}
