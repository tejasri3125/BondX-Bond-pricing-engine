package com.bondx.api;

import com.bondx.api.dto.PriceRequest;
import com.bondx.batch.BatchCsv;
import com.bondx.batch.BatchPricingService;
import com.bondx.engine.error.InvalidInputException;
import com.bondx.io.Csv;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestPart;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

/** Concurrent batch pricing from JSON or CSV upload, with CSV export. */
@RestController
@RequestMapping("/api/v1/batch")
public class BatchController {

    public record JsonBatch(List<PriceRequest> rows) {
    }

    private static final MediaType CSV = new MediaType("text", "csv", StandardCharsets.UTF_8);

    private final BatchPricingService batch;

    public BatchController(BatchPricingService batch) {
        this.batch = batch;
    }

    @PostMapping("/price")
    public BatchPricingService.Result priceJson(@RequestBody JsonBatch body) {
        if (body == null || body.rows() == null || body.rows().isEmpty()) {
            throw new InvalidInputException("rows", "at least one row is required");
        }
        if (body.rows().size() > BatchCsv.MAX_ROWS) {
            throw new InvalidInputException("rows", "at most " + BatchCsv.MAX_ROWS + " rows per batch");
        }
        List<BatchCsv.Item> items = new ArrayList<>();
        for (int i = 0; i < body.rows().size(); i++) {
            PriceRequest r = body.rows().get(i);
            String id = r != null && r.termSheet() != null && r.termSheet().id() != null ? r.termSheet().id() : "row-" + (i + 1);
            items.add(r == null ? new BatchCsv.Item(i + 1, id, null, "row is null")
                    : new BatchCsv.Item(i + 1, id, r, null));
        }
        return batch.price(items);
    }

    @PostMapping(value = "/price-csv", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public BatchPricingService.Result priceCsv(@RequestPart("file") MultipartFile file) throws IOException {
        return batch.price(parse(file));
    }

    @PostMapping(value = "/price-csv/export", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public ResponseEntity<String> exportCsv(@RequestPart("file") MultipartFile file) throws IOException {
        BatchPricingService.Result r = batch.price(parse(file));
        return ResponseEntity.ok()
                .header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=\"bondx_results.csv\"")
                .contentType(CSV)
                .body(BatchCsv.write(r.rows()));
    }

    @GetMapping("/template")
    public ResponseEntity<String> template() {
        return ResponseEntity.ok()
                .header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=\"bondx_batch_template.csv\"")
                .contentType(CSV).body(BatchCsv.template());
    }

    @GetMapping("/sample")
    public ResponseEntity<String> sample() throws IOException {
        try (InputStream in = BatchController.class.getResourceAsStream("/data/samples/sample_portfolio.csv")) {
            String body = in == null ? "" : new String(in.readAllBytes(), StandardCharsets.UTF_8);
            return ResponseEntity.ok()
                    .header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=\"sample_portfolio.csv\"")
                    .contentType(CSV).body(body);
        }
    }

    private static List<BatchCsv.Item> parse(MultipartFile file) throws IOException {
        if (file == null || file.isEmpty()) {
            throw new InvalidInputException("file", "an uploaded CSV file is required");
        }
        return BatchCsv.parse(Csv.parse(file.getInputStream(), BatchCsv.MAX_ROWS));
    }
}
