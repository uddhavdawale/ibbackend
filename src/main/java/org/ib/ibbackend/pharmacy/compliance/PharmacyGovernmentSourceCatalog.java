package org.ib.ibbackend.pharmacy.compliance;

import java.net.URI;
import java.util.List;

public final class PharmacyGovernmentSourceCatalog {
    public static final List<Source> SOURCES = List.of(
            new Source("CDSCO_ACTS_RULES", "CDSCO Acts and Rules", "CENTRAL_DRUG_RULES",
                    "https://cdsco.gov.in/opencms/opencms/en/Acts-Rules/",
                    "Ask the pharmacist or compliance reviewer whether medicine handling, records, or prescription procedures are affected."),
            new Source("MAHARASHTRA_FDA", "Maharashtra FDA", "STATE_DRUG_NOTICES",
                    "https://fda.maharashtra.gov.in/",
                    "Check the official Maharashtra FDA notice and ask whether a store process or affected stock needs review."),
            new Source("MAHARASHTRA_FDA_NSQ", "Maharashtra FDA NSQ alerts", "QUALITY_ALERTS",
                    "https://fda.maharashtra.gov.in/nsq-alerts/",
                    "Compare any official product and batch details with store stock. Ask the pharmacist before taking action."),
            new Source("INDIA_GAZETTE", "Gazette of India", "OFFICIAL_NOTIFICATIONS",
                    "https://egazette.gov.in/",
                    "Open the official notification and confirm whether it applies to this store, product, and effective date."),
            new Source("NPPA", "National Pharmaceutical Pricing Authority", "MEDICINE_PRICING",
                    "https://nppa.gov.in/en",
                    "Ask the pricing owner to check whether an official medicine price order affects product prices."),
            new Source("CBIC_GST", "CBIC GST", "TAX_NOTICES",
                    "https://cbic-gst.gov.in/",
                    "Ask the accounts or tax reviewer whether an official GST notice affects invoice or tax configuration.")
    );

    private PharmacyGovernmentSourceCatalog() {
    }

    public static Source require(String sourceKey) {
        return SOURCES.stream()
                .filter(source -> source.key().equals(sourceKey))
                .findFirst()
                .orElseThrow(() -> new IllegalArgumentException("Unknown government source key"));
    }

    public record Source(String key, String name, String category, String url, String reviewGuidance) {
        public Source {
            URI uri = URI.create(url);
            if (!"https".equalsIgnoreCase(uri.getScheme()) || uri.getHost() == null) {
                throw new IllegalArgumentException("Government source URLs must use HTTPS");
            }
        }
    }
}
